"""MCP tool handlers — read local SQLite only; never call Garmin."""

from __future__ import annotations

import json
import math
import statistics
import sqlite3
from datetime import date, datetime, timedelta
from typing import Any

from app.archive import Archive
from app.sql_guard import SqlGuardError, assert_readonly_select

METRICS = {
    "steps": ("daily_summary", "steps"),
    "resting_hr": ("daily_summary", "resting_hr"),
    "stress": ("daily_summary", "stress_avg"),
    "body_battery": ("daily_summary", "body_battery"),
    "calories": ("daily_summary", "calories"),
    "sleep_score": ("sleep", "sleep_score"),
    "sleep_seconds": ("sleep", "sleep_seconds"),
    "deep_s": ("sleep", "deep_s"),
    "light_s": ("sleep", "light_s"),
    "rem_s": ("sleep", "rem_s"),
    "awake_s": ("sleep", "awake_s"),
    "hrv": ("hrv", "last_night_avg"),
    "training_load": ("activities", "training_load"),
}

TOOL_DEFINITIONS = [
    {
        "name": "garmin_get_day",
        "description": "单日全景：睡眠、HRV、身体电量、压力与活动摘要（只读本地 SQLite）。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "date": {"type": "string", "description": "YYYY-MM-DD"},
                "include_samples": {"type": "boolean", "default": False},
            },
            "required": ["date"],
        },
    },
    {
        "name": "garmin_get_trend",
        "description": "单一指标时间趋势（day/week 粒度）。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "metric": {"type": "string", "enum": sorted(METRICS.keys())},
                "granularity": {"type": "string", "enum": ["day", "week"], "default": "day"},
                "start_date": {"type": "string"},
                "end_date": {"type": "string"},
                "include_samples": {"type": "boolean", "default": False},
            },
            "required": ["metric", "start_date", "end_date"],
        },
    },
    {
        "name": "garmin_compare_periods",
        "description": "两个日期区间同一指标的并排对比摘要。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "metric": {"type": "string", "enum": sorted(METRICS.keys())},
                "period_a": {
                    "type": "object",
                    "properties": {"start": {"type": "string"}, "end": {"type": "string"}},
                    "required": ["start", "end"],
                },
                "period_b": {
                    "type": "object",
                    "properties": {"start": {"type": "string"}, "end": {"type": "string"}},
                    "required": ["start", "end"],
                },
            },
            "required": ["metric", "period_a", "period_b"],
        },
    },
    {
        "name": "garmin_get_baseline",
        "description": "指标个人基线（均值/标准差）与最新值偏离度。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "metric": {"type": "string", "enum": sorted(METRICS.keys())},
                "lookback_days": {"type": "integer", "default": 28, "minimum": 7, "maximum": 365},
            },
            "required": ["metric"],
        },
    },
    {
        "name": "garmin_list_activities",
        "description": "活动列表，可按运动类型与日期过滤。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "sport": {"type": "string"},
                "start_date": {"type": "string"},
                "end_date": {"type": "string"},
                "limit": {"type": "integer", "default": 20, "minimum": 1, "maximum": 200},
            },
        },
    },
    {
        "name": "garmin_get_activity",
        "description": "单次活动详情；默认省略大样本数组，除非 include_samples=true。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "activity_id": {"type": "string"},
                "include_samples": {"type": "boolean", "default": False},
            },
            "required": ["activity_id"],
        },
    },
    {
        "name": "garmin_query",
        "description": "只读 SQL 逃生舱：仅允许 SELECT，在只读连接上执行。",
        "inputSchema": {
            "type": "object",
            "properties": {"sql": {"type": "string"}},
            "required": ["sql"],
        },
    },
    {
        "name": "garmin_show_chart",
        "description": "返回适合 AI 客户端展示的 chart-ready JSON series。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "metric": {"type": "string", "enum": sorted(METRICS.keys())},
                "start_date": {"type": "string"},
                "end_date": {"type": "string"},
            },
            "required": ["metric", "start_date", "end_date"],
        },
    },
]


def _parse_day(value: str) -> str:
    text = str(value or "").strip()[:10]
    datetime.strptime(text, "%Y-%m-%d")
    return text


def _strip_samples(obj: Any, *, include_samples: bool) -> Any:
    if include_samples:
        return obj
    if isinstance(obj, dict):
        out = {}
        for key, value in obj.items():
            low = str(key).lower()
            if low in {"samples", "sample", "hr_samples", "values_array", "bodybatteryvaluesarray"}:
                continue
            if low.endswith("_samples") or low.endswith("valuesarray"):
                continue
            out[key] = _strip_samples(value, include_samples=False)
        return out
    if isinstance(obj, list):
        # Large numeric sample arrays omitted; keep short lists of objects.
        if obj and all(isinstance(x, (int, float)) for x in obj) and len(obj) > 24:
            return {"omitted": True, "length": len(obj), "hint": "pass include_samples=true"}
        return [_strip_samples(x, include_samples=False) for x in obj]
    return obj


def _metric_series(archive: Archive, metric: str, start: str, end: str) -> list[dict[str, Any]]:
    if metric not in METRICS:
        raise ValueError(f"未知指标：{metric}。可选：{', '.join(sorted(METRICS))}")
    table, column = METRICS[metric]
    if table == "activities":
        # Aggregate training load by date.
        rows = archive.readonly_execute(
            "SELECT date AS d, SUM(training_load) AS v FROM activities "
            "WHERE date >= ? AND date <= ? AND training_load IS NOT NULL "
            "GROUP BY date ORDER BY date",
            (start, end),
        )
    else:
        rows = archive.readonly_execute(
            f"SELECT date AS d, {column} AS v FROM {table} "
            "WHERE date >= ? AND date <= ? ORDER BY date",
            (start, end),
        )
    return [{"date": r["d"], "value": r["v"]} for r in rows if r["d"]]


def _summarize(values: list[float]) -> dict[str, Any]:
    if not values:
        return {"n": 0, "mean": None, "median": None, "min": None, "max": None, "stdev": None}
    return {
        "n": len(values),
        "mean": round(statistics.mean(values), 4),
        "median": round(statistics.median(values), 4),
        "min": min(values),
        "max": max(values),
        "stdev": round(statistics.pstdev(values), 4) if len(values) > 1 else 0.0,
    }


def _week_bucket(day: str) -> str:
    d = date.fromisoformat(day)
    monday = d - timedelta(days=d.weekday())
    return monday.isoformat()


class McpToolService:
    """Pure local SQLite tool surface for the MCP server."""

    def __init__(self, archive: Archive):
        self.archive = archive

    def dispatch(self, name: str, arguments: dict[str, Any] | None) -> dict[str, Any]:
        args = arguments or {}
        handlers = {
            "garmin_get_day": self.get_day,
            "garmin_get_trend": self.get_trend,
            "garmin_compare_periods": self.compare_periods,
            "garmin_get_baseline": self.get_baseline,
            "garmin_list_activities": self.list_activities,
            "garmin_get_activity": self.get_activity,
            "garmin_query": self.query,
            "garmin_show_chart": self.show_chart,
        }
        if name not in handlers:
            raise ValueError(f"未知工具：{name}")
        return handlers[name](**args)

    def get_day(self, date: str, include_samples: bool = False, **_kwargs) -> dict[str, Any]:
        day = _parse_day(date)
        daily = self.archive.readonly_execute(
            "SELECT * FROM daily_summary WHERE date = ?", (day,)
        )
        sleep = self.archive.readonly_execute("SELECT * FROM sleep WHERE date = ?", (day,))
        hrv = self.archive.readonly_execute("SELECT * FROM hrv WHERE date = ?", (day,))
        acts = self.archive.readonly_execute(
            "SELECT activity_id, start_time, sport, name, duration, distance, avg_hr, training_load "
            "FROM activities WHERE date = ? ORDER BY start_time, activity_id",
            (day,),
        )
        payload = {
            "date": day,
            "daily_summary": _row_public(daily[0]) if daily else None,
            "sleep": _row_public(sleep[0]) if sleep else None,
            "hrv": _row_public(hrv[0]) if hrv else None,
            "activities": [_row_public(a) for a in acts],
            "source": "sqlite",
        }
        return _strip_samples(payload, include_samples=bool(include_samples))

    def get_trend(
        self,
        metric: str,
        start_date: str,
        end_date: str,
        granularity: str = "day",
        include_samples: bool = False,
        **_kwargs,
    ) -> dict[str, Any]:
        start, end = _parse_day(start_date), _parse_day(end_date)
        series = _metric_series(self.archive, metric, start, end)
        if granularity == "week":
            buckets: dict[str, list[float]] = {}
            for point in series:
                if point["value"] is None:
                    continue
                key = _week_bucket(point["date"])
                buckets.setdefault(key, []).append(float(point["value"]))
            series = [
                {"date": k, "value": round(sum(v) / len(v), 4), "n": len(v)}
                for k, v in sorted(buckets.items())
            ]
        result = {
            "metric": metric,
            "granularity": granularity,
            "start_date": start,
            "end_date": end,
            "series": series,
            "summary": _summarize([float(p["value"]) for p in series if p.get("value") is not None]),
            "source": "sqlite",
        }
        return _strip_samples(result, include_samples=bool(include_samples))

    def compare_periods(
        self,
        metric: str,
        period_a: dict,
        period_b: dict,
        **_kwargs,
    ) -> dict[str, Any]:
        a_start, a_end = _parse_day(period_a["start"]), _parse_day(period_a["end"])
        b_start, b_end = _parse_day(period_b["start"]), _parse_day(period_b["end"])
        a_vals = [
            float(p["value"])
            for p in _metric_series(self.archive, metric, a_start, a_end)
            if p.get("value") is not None
        ]
        b_vals = [
            float(p["value"])
            for p in _metric_series(self.archive, metric, b_start, b_end)
            if p.get("value") is not None
        ]
        a_sum = _summarize(a_vals)
        b_sum = _summarize(b_vals)
        delta = None
        if a_sum["mean"] is not None and b_sum["mean"] is not None:
            delta = round(b_sum["mean"] - a_sum["mean"], 4)
        return {
            "metric": metric,
            "period_a": {"start": a_start, "end": a_end, **a_sum},
            "period_b": {"start": b_start, "end": b_end, **b_sum},
            "delta_mean_b_minus_a": delta,
            "source": "sqlite",
        }

    def get_baseline(self, metric: str, lookback_days: int = 28, **_kwargs) -> dict[str, Any]:
        days = max(7, min(365, int(lookback_days or 28)))
        end_row = self.archive.readonly_execute(
            "SELECT MAX(date) AS d FROM daily_summary"
        )
        end = (end_row[0]["d"] if end_row and end_row[0]["d"] else date.today().isoformat())
        end_d = date.fromisoformat(_parse_day(end))
        start = (end_d - timedelta(days=days - 1)).isoformat()
        series = _metric_series(self.archive, metric, start, end_d.isoformat())
        values = [float(p["value"]) for p in series if p.get("value") is not None]
        summary = _summarize(values)
        current = values[-1] if values else None
        z = None
        if current is not None and summary["stdev"] not in (None, 0) and summary["mean"] is not None:
            z = round((current - summary["mean"]) / summary["stdev"], 4)
        return {
            "metric": metric,
            "lookback_days": days,
            "window": {"start": start, "end": end_d.isoformat()},
            "baseline": summary,
            "current": current,
            "z_score": z,
            "band": {
                "low": None
                if summary["mean"] is None or summary["stdev"] is None
                else round(summary["mean"] - summary["stdev"], 4),
                "high": None
                if summary["mean"] is None or summary["stdev"] is None
                else round(summary["mean"] + summary["stdev"], 4),
            },
            "source": "sqlite",
        }

    def list_activities(
        self,
        sport: str | None = None,
        start_date: str | None = None,
        end_date: str | None = None,
        limit: int = 20,
        **_kwargs,
    ) -> dict[str, Any]:
        lim = max(1, min(200, int(limit or 20)))
        clauses = ["1=1"]
        params: list[Any] = []
        if sport:
            clauses.append("LOWER(sport) = LOWER(?)")
            params.append(sport)
        if start_date:
            clauses.append("date >= ?")
            params.append(_parse_day(start_date))
        if end_date:
            clauses.append("date <= ?")
            params.append(_parse_day(end_date))
        sql = (
            "SELECT activity_id, date, start_time, sport, name, duration, distance, avg_hr, training_load "
            f"FROM activities WHERE {' AND '.join(clauses)} "
            "ORDER BY date DESC, start_time DESC LIMIT ?"
        )
        params.append(lim)
        rows = self.archive.readonly_execute(sql, tuple(params))
        return {"activities": [_row_public(r) for r in rows], "count": len(rows), "source": "sqlite"}

    def get_activity(self, activity_id: str, include_samples: bool = False, **_kwargs) -> dict[str, Any]:
        aid = str(activity_id)
        rows = self.archive.readonly_execute(
            "SELECT * FROM activities WHERE activity_id = ?", (aid,)
        )
        if not rows:
            return {"ok": False, "message": f"未找到活动 {aid}", "source": "sqlite"}
        act = _row_public(rows[0])
        details = self.archive.readonly_execute(
            "SELECT * FROM activity_details WHERE activity_id = ?", (aid,)
        )
        detail = _hydrate_detail(details[0]) if details else None
        if not include_samples:
            if act.get("raw_json"):
                act.pop("raw_json", None)
            if detail is not None:
                detail = _strip_samples(detail, include_samples=False)
                detail.pop("raw_json", None)
        return {
            "activity": act,
            "details": detail,
            "include_samples": bool(include_samples),
            "source": "sqlite",
        }

    def query(self, sql: str, **_kwargs) -> dict[str, Any]:
        try:
            cleaned = assert_readonly_select(sql)
        except SqlGuardError as exc:
            return {"ok": False, "error": str(exc), "source": "sqlite"}
        try:
            rows = self.archive.readonly_execute(cleaned)
        except sqlite3.Error as exc:
            return {"ok": False, "error": f"SQL 执行失败：{exc}", "source": "sqlite"}
        # Cap payload for model friendliness.
        capped = rows[:500]
        return {
            "ok": True,
            "sql": cleaned,
            "rows": capped,
            "row_count": len(rows),
            "truncated": len(rows) > 500,
            "source": "sqlite",
        }

    def show_chart(self, metric: str, start_date: str, end_date: str, **_kwargs) -> dict[str, Any]:
        start, end = _parse_day(start_date), _parse_day(end_date)
        series = _metric_series(self.archive, metric, start, end)
        xs = [p["date"] for p in series]
        ys = [p["value"] for p in series]
        baseline = self.get_baseline(metric, lookback_days=28)
        return {
            "metric": metric,
            "start_date": start,
            "end_date": end,
            "chart": {
                "type": "line",
                "labels": xs,
                "datasets": [
                    {"label": metric, "data": ys},
                    {
                        "label": "baseline_mean",
                        "data": [baseline["baseline"]["mean"]] * len(xs)
                        if baseline["baseline"]["mean"] is not None
                        else [],
                    },
                ],
                "band": baseline.get("band"),
            },
            "source": "sqlite",
        }


def _row_public(row: Any) -> dict[str, Any]:
    if row is None:
        return {}
    data = dict(row)
    # Prefer structured fields; keep raw_json only when asked via include_samples path.
    return data


def _hydrate_detail(row: Any) -> dict[str, Any]:
    detail = _row_public(row)
    for key in ("splits_json", "hr_zones_json", "power_json", "raw_json"):
        raw = detail.get(key)
        if isinstance(raw, str) and raw.strip().startswith(("{", "[")):
            try:
                parsed = json.loads(raw)
            except json.JSONDecodeError:
                continue
            short = key.replace("_json", "")
            detail[short] = parsed
            if key == "raw_json" and isinstance(parsed, dict):
                for nested_key, nested_val in parsed.items():
                    detail.setdefault(nested_key, nested_val)
    return detail


def json_tool_result(payload: dict[str, Any]) -> str:
    return json.dumps(payload, ensure_ascii=False, default=_json_default)


def _json_default(obj: Any):
    if isinstance(obj, float) and (math.isnan(obj) or math.isinf(obj)):
        return None
    if isinstance(obj, (date, datetime)):
        return obj.isoformat()
    raise TypeError(type(obj))
