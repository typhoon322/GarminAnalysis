"""Module C: adapters + correlate/join — no Garmin network."""

from __future__ import annotations

from pathlib import Path

from app.archive import Archive
from app.health_sources import GarminAdapter, OuraAdapter, correlate, join_timeline

ROOT = Path(__file__).resolve().parents[1]
OURA_FIXTURE = ROOT / "examples" / "fixtures" / "oura_daily.json"


def _seed_garmin(archive: Archive) -> None:
    loads = {
        "2026-11-01": 40,
        "2026-11-02": 70,
        "2026-11-03": 95,
        "2026-11-04": 80,
        "2026-11-05": 110,
        "2026-11-06": 50,
        "2026-11-07": 45,
    }
    for day, load in loads.items():
        archive.upsert_daily_summary({"date": day, "resting_hr": 50, "body_battery": 60})
        archive.upsert_hrv({"date": day, "last_night_avg": 50})
        archive.upsert_activity(
            {
                "id": f"g-{day}",
                "date": day,
                "type": "running",
                "name": "run",
                "duration_s": 1800,
                "training_load": load,
            }
        )


def test_garmin_and_oura_adapters_and_correlate(tmp_path, monkeypatch):
    monkeypatch.setenv("GARMIN_FITNESS_DISABLE_NETWORK", "1")
    archive = Archive(tmp_path / "g.sqlite3")
    _seed_garmin(archive)
    garmin = GarminAdapter(archive)
    oura = OuraAdapter(OURA_FIXTURE)

    daily = garmin.get_daily_metrics(("2026-11-01", "2026-11-07"))
    assert len(daily) == 7
    assert daily[0]["training_load"] == 40

    series = oura.get_time_series("readiness", ("2026-11-01", "2026-11-07"))
    assert len(series) == 7

    result = correlate(
        garmin,
        "training_load",
        oura,
        "readiness",
        ("2026-11-01", "2026-11-07"),
        lag_days=0,
    )
    assert result["ok"] is True
    assert result["garmin_api_calls"] == 0
    assert result["n"] == 7
    assert result["pearson_r"] is not None
    assert result["pearson_r"] < 0

    lagged = correlate(
        garmin,
        "training_load",
        oura,
        "sleep_score",
        ("2026-11-01", "2026-11-06"),
        lag_days=1,
    )
    assert lagged["lag_days"] == 1
    assert lagged["n"] >= 5

    timeline = join_timeline(
        [garmin, oura],
        {"garmin": ["training_load", "hrv"], "oura": ["readiness"]},
        ("2026-11-01", "2026-11-03"),
    )
    assert timeline["ok"] is True
    assert timeline["garmin_api_calls"] == 0
    assert "garmin.training_load" in timeline["columns"]
    assert timeline["rows"][0]["date"] == "2026-11-01"
    assert timeline["rows"][0]["oura.readiness"] == 82
    archive.close()
