"""OuraAdapter — secondary source from local JSON/SQLite fixture (no live Oura API required)."""

from __future__ import annotations

import json
import sqlite3
from pathlib import Path
from typing import Any

from app.health_sources.base import HealthSourceAdapter

# Supported Oura-like daily metrics for correlate demos.
OURA_METRICS = {
    "readiness",
    "sleep_score",
    "hrv",
    "resting_hr",
    "activity_score",
}


class OuraAdapter(HealthSourceAdapter):
    """Loads day-level rows from a JSON file or a tiny SQLite sidecar.

    Fixture shape (JSON list or {\"days\": [...]}):
      {\"date\": \"YYYY-MM-DD\", \"readiness\": 78, \"sleep_score\": 82, \"hrv\": 45, ...}
    """

    def __init__(self, path: Path | str):
        self.path = Path(path)
        self._days: list[dict[str, Any]] = []
        self._activities: list[dict[str, Any]] = []
        self._load()

    @property
    def name(self) -> str:
        return "oura"

    def _load(self) -> None:
        if not self.path.exists():
            raise FileNotFoundError(f"找不到 Oura 本地数据：{self.path}")
        if self.path.suffix.lower() in {".sqlite", ".sqlite3", ".db"}:
            self._load_sqlite()
            return
        raw = json.loads(self.path.read_text(encoding="utf-8"))
        if isinstance(raw, dict):
            days = raw.get("days") or raw.get("data") or []
            acts = raw.get("activities") or []
        elif isinstance(raw, list):
            days, acts = raw, []
        else:
            raise ValueError("Oura fixture 格式不对。")
        self._days = [d for d in days if isinstance(d, dict) and d.get("date")]
        self._activities = [a for a in acts if isinstance(a, dict)]
        self._days.sort(key=lambda d: str(d["date"]))

    def _load_sqlite(self) -> None:
        conn = sqlite3.connect(f"file:{self.path}?mode=ro", uri=True)
        conn.row_factory = sqlite3.Row
        try:
            try:
                rows = conn.execute(
                    "SELECT date, readiness, sleep_score, hrv, resting_hr, activity_score "
                    "FROM oura_daily ORDER BY date"
                ).fetchall()
            except sqlite3.Error:
                rows = []
            self._days = [dict(r) for r in rows]
            try:
                acts = conn.execute(
                    "SELECT date, sport, name, duration, distance FROM oura_activities ORDER BY date"
                ).fetchall()
            except sqlite3.Error:
                acts = []
            self._activities = [dict(a) for a in acts]
        finally:
            conn.close()

    def get_daily_metrics(self, date_range: tuple[str, str]) -> list[dict[str, Any]]:
        start, end = date_range
        return [dict(d) for d in self._days if start <= str(d["date"])[:10] <= end]

    def get_activities(
        self,
        date_range: tuple[str, str],
        filters: dict[str, Any] | None = None,
    ) -> list[dict[str, Any]]:
        start, end = date_range
        filters = filters or {}
        out = []
        for act in self._activities:
            day = str(act.get("date") or "")[:10]
            if not (start <= day <= end):
                continue
            sport = filters.get("sport")
            if sport and str(act.get("sport") or "").lower() != str(sport).lower():
                continue
            out.append(dict(act))
        return out

    def get_time_series(self, metric: str, date_range: tuple[str, str]) -> list[dict[str, Any]]:
        if metric not in OURA_METRICS:
            raise ValueError(f"Oura 未知指标：{metric}。可选：{', '.join(sorted(OURA_METRICS))}")
        start, end = date_range
        series = []
        for day in self._days:
            stamp = str(day["date"])[:10]
            if start <= stamp <= end and day.get(metric) is not None:
                series.append({"date": stamp, "value": float(day[metric])})
        return series
