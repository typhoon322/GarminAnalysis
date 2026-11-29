"""Read-only dashboard panels from SQLite (never calls Garmin)."""

from __future__ import annotations

import statistics
from datetime import date, timedelta
from typing import Any

from app.analysis import ACWR_ACUTE_DAYS, ACWR_CHRONIC_DAYS, acwr_series
from app.archive import Archive
from app.clock import iso_sh, today_sh

RANGE_DAYS = {"7": 7, "30": 30, "90": 90, "today": 1}


def normalize_dashboard_range(raw: str | None) -> str:
    key = str(raw or "30").strip().lower()
    if key in RANGE_DAYS:
        return key
    return "30"


def _window(range_key: str, *, today: date | None = None) -> tuple[str, str, int]:
    end = today or today_sh()
    days = RANGE_DAYS[normalize_dashboard_range(range_key)]
    start = end - timedelta(days=days - 1)
    return start.isoformat(), end.isoformat(), days


def _mean(values: list[float]) -> float | None:
    return round(statistics.mean(values), 3) if values else None


def _stdev(values: list[float]) -> float | None:
    if len(values) < 2:
        return 0.0 if values else None
    return round(statistics.pstdev(values), 3)


def build_dashboard(archive: Archive, range_key: str = "30", *, today: date | None = None) -> dict[str, Any]:
    """Four required panels + meta. All rows from local SQLite via WAL-safe reads."""
    start, end, days = _window(range_key, today=today)
    daily = {
        r["date"]: r
        for r in archive.readonly_execute(
            "SELECT date, steps, resting_hr, stress_avg, body_battery, body_battery_high, "
            "body_battery_low, calories FROM daily_summary "
            "WHERE date >= ? AND date <= ? ORDER BY date",
            (start, end),
        )
    }
    sleep = {
        r["date"]: r
        for r in archive.readonly_execute(
            "SELECT date, sleep_score, deep_s, light_s, rem_s, awake_s, sleep_seconds, overnight_hrv "
            "FROM sleep WHERE date >= ? AND date <= ? ORDER BY date",
            (start, end),
        )
    }
    hrv = {
        r["date"]: r
        for r in archive.readonly_execute(
            "SELECT date, last_night_avg, weekly_avg, status FROM hrv "
            "WHERE date >= ? AND date <= ? ORDER BY date",
            (start, end),
        )
    }
    activities = archive.readonly_execute(
        "SELECT activity_id, date, sport, name, duration, distance, training_load "
        "FROM activities WHERE date >= ? AND date <= ? ORDER BY date",
        (start, end),
    )

    labels: list[str] = []
    cursor = date.fromisoformat(start)
    end_d = date.fromisoformat(end)
    while cursor <= end_d:
        labels.append(cursor.isoformat())
        cursor += timedelta(days=1)

    def series_for(getter) -> list[float | None]:
        out: list[float | None] = []
        for day in labels:
            value = getter(day)
            out.append(float(value) if value is not None else None)
        return out

    body_battery = series_for(lambda d: (daily.get(d) or {}).get("body_battery"))
    resting_hr = series_for(lambda d: (daily.get(d) or {}).get("resting_hr"))
    sleep_score = series_for(lambda d: (sleep.get(d) or {}).get("sleep_score"))
    hrv_vals = series_for(
        lambda d: (hrv.get(d) or {}).get("last_night_avg")
        if (hrv.get(d) or {}).get("last_night_avg") is not None
        else (sleep.get(d) or {}).get("overnight_hrv")
    )
    deep = series_for(lambda d: (sleep.get(d) or {}).get("deep_s"))
    light = series_for(lambda d: (sleep.get(d) or {}).get("light_s"))
    rem = series_for(lambda d: (sleep.get(d) or {}).get("rem_s"))
    awake = series_for(lambda d: (sleep.get(d) or {}).get("awake_s"))

    # Training load by day for ACWR (need lookback beyond window for chronic).
    load_start = (date.fromisoformat(start) - timedelta(days=ACWR_CHRONIC_DAYS)).isoformat()
    load_rows = archive.readonly_execute(
        "SELECT date, SUM(training_load) AS load FROM activities "
        "WHERE date >= ? AND date <= ? GROUP BY date ORDER BY date",
        (load_start, end),
    )
    load_map = {r["date"]: float(r["load"] or 0) for r in load_rows}
    load_labels: list[str] = []
    load_values: list[float] = []
    c = date.fromisoformat(load_start)
    while c <= end_d:
        key = c.isoformat()
        load_labels.append(key)
        load_values.append(load_map.get(key, 0.0))
        c += timedelta(days=1)
    acwr_full = acwr_series(load_values)
    # Align ACWR to dashboard window labels.
    acwr_by_date = dict(zip(load_labels, acwr_full))
    acwr = [acwr_by_date.get(d) for d in labels]
    window_loads = [load_map.get(d, 0.0) for d in labels]

    # Sport distribution
    sport_minutes: dict[str, float] = {}
    for act in activities:
        sport = str(act.get("sport") or "other")
        mins = float(act.get("duration") or 0) / 60.0
        sport_minutes[sport] = sport_minutes.get(sport, 0.0) + mins

    # Baseline band for HRV / RHR (±1 SD over window, or longer lookback if thin).
    def baseline_band(values: list[float | None]) -> dict[str, float | None]:
        nums = [float(v) for v in values if v is not None]
        mean = _mean(nums)
        sd = _stdev(nums)
        if mean is None or sd is None:
            return {"mean": None, "low": None, "high": None}
        return {"mean": mean, "low": round(mean - sd, 3), "high": round(mean + sd, 3)}

    hrv_band = baseline_band(hrv_vals)
    rhr_band = baseline_band(resting_hr)

    recovery = {
        "body_battery_latest": next((v for v in reversed(body_battery) if v is not None), None),
        "body_battery_mean": _mean([v for v in body_battery if v is not None]),
        "hrv_latest": next((v for v in reversed(hrv_vals) if v is not None), None),
        "hrv_mean": _mean([v for v in hrv_vals if v is not None]),
        "sleep_score_latest": next((v for v in reversed(sleep_score) if v is not None), None),
        "sleep_score_mean": _mean([v for v in sleep_score if v is not None]),
        "resting_hr_latest": next((v for v in reversed(resting_hr) if v is not None), None),
        "resting_hr_mean": _mean([v for v in resting_hr if v is not None]),
        "series": {
            "labels": labels,
            "body_battery": body_battery,
            "hrv": hrv_vals,
            "sleep_score": sleep_score,
            "resting_hr": resting_hr,
        },
    }

    return {
        "ok": True,
        "source": "sqlite",
        "generated_at": iso_sh(),
        "range_key": normalize_dashboard_range(range_key),
        "start": start,
        "end": end,
        "days": days,
        "empty": not archive.has_any_data(),
        "recovery": recovery,
        "sleep_stages": {
            "labels": labels,
            "deep_s": deep,
            "light_s": light,
            "rem_s": rem,
            "awake_s": awake,
            "sleep_score": sleep_score,
        },
        "load": {
            "labels": labels,
            "daily_load": window_loads,
            "acwr": acwr,
            "acwr_latest": next((v for v in reversed(acwr) if v is not None), None),
            "sport_minutes": [
                {"sport": k, "minutes": round(v, 1)}
                for k, v in sorted(sport_minutes.items(), key=lambda kv: -kv[1])
            ],
            "acute_days": ACWR_ACUTE_DAYS,
            "chronic_days": ACWR_CHRONIC_DAYS,
        },
        "hrv_rhr": {
            "labels": labels,
            "hrv": hrv_vals,
            "resting_hr": resting_hr,
            "hrv_band": hrv_band,
            "rhr_band": rhr_band,
        },
        "counts": archive.count_rows(),
    }
