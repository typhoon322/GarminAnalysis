"""GarminAdapter — reads local SQLite archive only (no Garmin API)."""

from __future__ import annotations

from typing import Any

from app.archive import Archive
from app.health_sources.base import HealthSourceAdapter

# Metric name → (table, column) for daily-ish series.
_DAILY_METRICS = {
    "steps": ("daily_summary", "steps"),
    "resting_hr": ("daily_summary", "resting_hr"),
    "stress": ("daily_summary", "stress_avg"),
    "body_battery": ("daily_summary", "body_battery"),
    "calories": ("daily_summary", "calories"),
    "sleep_score": ("sleep", "sleep_score"),
    "sleep_seconds": ("sleep", "sleep_seconds"),
    "hrv": ("hrv", "last_night_avg"),
    "training_load": ("activities", "training_load"),
}


class GarminAdapter(HealthSourceAdapter):
    def __init__(self, archive: Archive):
        self.archive = archive

    @property
    def name(self) -> str:
        return "garmin"

    def get_daily_metrics(self, date_range: tuple[str, str]) -> list[dict[str, Any]]:
        start, end = date_range
        daily = {
            r["date"]: dict(r)
            for r in self.archive.readonly_execute(
                "SELECT date, steps, resting_hr, stress_avg AS stress, body_battery, calories "
                "FROM daily_summary WHERE date >= ? AND date <= ? ORDER BY date",
                (start, end),
            )
        }
        for r in self.archive.readonly_execute(
            "SELECT date, sleep_score, sleep_seconds, overnight_hrv FROM sleep "
            "WHERE date >= ? AND date <= ?",
            (start, end),
        ):
            row = daily.setdefault(r["date"], {"date": r["date"]})
            row["sleep_score"] = r["sleep_score"]
            row["sleep_seconds"] = r["sleep_seconds"]
            if r["overnight_hrv"] is not None:
                row.setdefault("hrv", r["overnight_hrv"])
        for r in self.archive.readonly_execute(
            "SELECT date, last_night_avg FROM hrv WHERE date >= ? AND date <= ?",
            (start, end),
        ):
            row = daily.setdefault(r["date"], {"date": r["date"]})
            if r["last_night_avg"] is not None:
                row["hrv"] = r["last_night_avg"]
        loads = self.archive.readonly_execute(
            "SELECT date, SUM(training_load) AS training_load FROM activities "
            "WHERE date >= ? AND date <= ? GROUP BY date",
            (start, end),
        )
        for r in loads:
            row = daily.setdefault(r["date"], {"date": r["date"]})
            row["training_load"] = r["training_load"]
        return [daily[k] for k in sorted(daily)]

    def get_activities(
        self,
        date_range: tuple[str, str],
        filters: dict[str, Any] | None = None,
    ) -> list[dict[str, Any]]:
        start, end = date_range
        filters = filters or {}
        clauses = ["date >= ?", "date <= ?"]
        params: list[Any] = [start, end]
        sport = filters.get("sport")
        if sport:
            clauses.append("LOWER(sport) = LOWER(?)")
            params.append(sport)
        sql = (
            "SELECT activity_id, date, start_time, sport, name, duration, distance, "
            "avg_hr, training_load FROM activities "
            f"WHERE {' AND '.join(clauses)} ORDER BY date, activity_id"
        )
        return [dict(r) for r in self.archive.readonly_execute(sql, tuple(params))]

    def get_time_series(self, metric: str, date_range: tuple[str, str]) -> list[dict[str, Any]]:
        start, end = date_range
        if metric not in _DAILY_METRICS:
            raise ValueError(f"Garmin 未知指标：{metric}")
        table, column = _DAILY_METRICS[metric]
        if table == "activities":
            rows = self.archive.readonly_execute(
                "SELECT date AS d, SUM(training_load) AS v FROM activities "
                "WHERE date >= ? AND date <= ? GROUP BY date ORDER BY date",
                (start, end),
            )
        else:
            rows = self.archive.readonly_execute(
                f"SELECT date AS d, {column} AS v FROM {table} "
                "WHERE date >= ? AND date <= ? ORDER BY date",
                (start, end),
            )
        return [{"date": r["d"], "value": r["v"]} for r in rows if r["d"]]
