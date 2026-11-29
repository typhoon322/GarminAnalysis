"""Dashboard panels read SQLite only (WAL-safe)."""

from __future__ import annotations

from datetime import date

from fastapi.testclient import TestClient

from app.archive import Archive
from app.dashboard import build_dashboard
from app.main import app


def test_build_dashboard_panels(tmp_path):
    archive = Archive(tmp_path / "dash.sqlite3")
    for i, day in enumerate(["2026-11-01", "2026-11-02", "2026-11-03"]):
        archive.upsert_daily_summary(
            {"date": day, "steps": 7000 + i * 100, "resting_hr": 50 + i, "body_battery": 60 - i}
        )
        archive.upsert_sleep(
            {
                "date": day,
                "sleep_score": 70 + i,
                "deep_s": 4000,
                "light_s": 14000,
                "rem_s": 4000,
                "awake_s": 1000,
                "sleep_seconds": 23000,
            }
        )
        archive.upsert_hrv({"date": day, "last_night_avg": 40 + i})
        archive.upsert_activity(
            {
                "id": f"a{i}",
                "date": day,
                "type": "running" if i % 2 == 0 else "cycling",
                "name": "x",
                "duration_s": 1800,
                "training_load": 50 + i * 10,
            }
        )
    payload = build_dashboard(archive, "7", today=date(2026, 11, 3))
    assert payload["source"] == "sqlite"
    assert payload["ok"] is True
    assert "recovery" in payload and "sleep_stages" in payload
    assert "load" in payload and "hrv_rhr" in payload
    assert payload["hrv_rhr"]["hrv_band"]["mean"] is not None
    archive.close()


def test_dashboard_http_no_garmin(tmp_path, monkeypatch):
    monkeypatch.setenv("DATA_DIR", str(tmp_path / "data"))
    monkeypatch.setenv("GARMIN_FITNESS_DISABLE_NETWORK", "1")
    archive = Archive(tmp_path / "data" / "archive.sqlite3")
    archive.upsert_daily_summary({"date": "2026-11-20", "resting_hr": 52, "body_battery": 70})
    archive.upsert_hrv({"date": "2026-11-20", "last_night_avg": 48})
    archive.close()

    client = TestClient(app)
    page = client.get("/dashboard?range=30")
    assert page.status_code == 200
    assert "恢复总览" in page.text
    assert "chart.umd.min.js" in page.text

    api = client.get("/api/dashboard?range=7")
    assert api.status_code == 200
    body = api.json()
    assert body["source"] == "sqlite"
    assert body["ok"] is True

    chart = client.get("/static/chart.umd.min.js")
    assert chart.status_code == 200
    assert b"Chart" in chart.content
