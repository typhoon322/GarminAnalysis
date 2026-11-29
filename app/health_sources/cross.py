"""Cross-source correlate() and join_timeline() — no Garmin API calls."""

from __future__ import annotations

import math
from datetime import date, timedelta
from typing import Any

from app.health_sources.base import HealthSourceAdapter


def _parse_day(value: str) -> str:
    text = str(value).strip()[:10]
    date.fromisoformat(text)
    return text


def _shift(day: str, lag_days: int) -> str:
    return (date.fromisoformat(day) + timedelta(days=lag_days)).isoformat()


def _pearson(xs: list[float], ys: list[float]) -> float | None:
    n = len(xs)
    if n < 2 or n != len(ys):
        return None
    mean_x = sum(xs) / n
    mean_y = sum(ys) / n
    num = sum((x - mean_x) * (y - mean_y) for x, y in zip(xs, ys))
    den_x = math.sqrt(sum((x - mean_x) ** 2 for x in xs))
    den_y = math.sqrt(sum((y - mean_y) ** 2 for y in ys))
    if den_x == 0 or den_y == 0:
        return None
    return num / (den_x * den_y)


def correlate(
    source_a: HealthSourceAdapter,
    metric_a: str,
    source_b: HealthSourceAdapter,
    metric_b: str,
    date_range: tuple[str, str],
    *,
    lag_days: int = 0,
) -> dict[str, Any]:
    """Correlate metric_a[t] with metric_b[t + lag_days] over the window.

    lag_days > 0 means B is observed lag_days after A (e.g. run day → next-day sleep).
    Never calls Garmin or other remote APIs — adapters must be local.
    """
    start, end = _parse_day(date_range[0]), _parse_day(date_range[1])
    lag = int(lag_days or 0)
    series_a = {p["date"]: p["value"] for p in source_a.get_time_series(metric_a, (start, end))}
    # Extend B window to cover lag.
    b_start = start if lag >= 0 else _shift(start, lag)
    b_end = _shift(end, lag) if lag >= 0 else end
    if b_start > b_end:
        b_start, b_end = b_end, b_start
    series_b = {p["date"]: p["value"] for p in source_b.get_time_series(metric_b, (b_start, b_end))}

    xs: list[float] = []
    ys: list[float] = []
    pairs: list[dict[str, Any]] = []
    cursor = date.fromisoformat(start)
    end_d = date.fromisoformat(end)
    while cursor <= end_d:
        a_day = cursor.isoformat()
        b_day = _shift(a_day, lag)
        av, bv = series_a.get(a_day), series_b.get(b_day)
        if av is not None and bv is not None:
            xs.append(float(av))
            ys.append(float(bv))
            pairs.append({"date_a": a_day, "date_b": b_day, "a": float(av), "b": float(bv)})
        cursor += timedelta(days=1)

    r = _pearson(xs, ys)
    return {
        "ok": True,
        "source_a": source_a.name,
        "metric_a": metric_a,
        "source_b": source_b.name,
        "metric_b": metric_b,
        "date_range": {"start": start, "end": end},
        "lag_days": lag,
        "n": len(xs),
        "pearson_r": None if r is None else round(r, 6),
        "interpretation": _interpret(r, len(xs)),
        "pairs_preview": pairs[:12],
        "garmin_api_calls": 0,
    }


def _interpret(r: float | None, n: int) -> str:
    if n < 5:
        return "样本量不足（建议至少 5 个对齐日）。"
    if r is None:
        return "无法计算相关（方差为 0 或数据不足）。"
    strength = "弱"
    if abs(r) >= 0.7:
        strength = "强"
    elif abs(r) >= 0.4:
        strength = "中等"
    direction = "正" if r >= 0 else "负"
    return f"{direction}相关（{strength}），r={r:.3f}，n={n}。"


def join_timeline(
    sources: list[HealthSourceAdapter],
    metrics: dict[str, list[str]],
    date_range: tuple[str, str],
) -> dict[str, Any]:
    """Align multiple sources/metrics onto one calendar timeline.

    metrics: {source_name: [metric, ...]}
    """
    start, end = _parse_day(date_range[0]), _parse_day(date_range[1])
    by_name = {s.name: s for s in sources}
    columns: dict[str, dict[str, float | None]] = {}
    for source_name, metric_list in metrics.items():
        adapter = by_name.get(source_name)
        if adapter is None:
            raise ValueError(f"未提供数据源：{source_name}")
        for metric in metric_list:
            col = f"{source_name}.{metric}"
            series = {
                p["date"]: float(p["value"]) if p["value"] is not None else None
                for p in adapter.get_time_series(metric, (start, end))
            }
            columns[col] = series

    rows: list[dict[str, Any]] = []
    cursor = date.fromisoformat(start)
    end_d = date.fromisoformat(end)
    while cursor <= end_d:
        day = cursor.isoformat()
        row: dict[str, Any] = {"date": day}
        for col, series in columns.items():
            row[col] = series.get(day)
        rows.append(row)
        cursor += timedelta(days=1)

    return {
        "ok": True,
        "start": start,
        "end": end,
        "columns": list(columns.keys()),
        "rows": rows,
        "garmin_api_calls": 0,
    }
