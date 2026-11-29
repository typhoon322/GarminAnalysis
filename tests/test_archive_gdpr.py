"""SQLite archive + GDPR cold-start importer (no live Garmin)."""

from __future__ import annotations

import json
import zipfile
from pathlib import Path

from app.archive import Archive
from app.gdpr_import import import_into_archive
from app.sync_cli import run_api_sync, run_gdpr


def test_archive_uses_wal_and_upserts(tmp_path):
    db = tmp_path / "a.sqlite3"
    archive = Archive(db)
    assert archive.journal_mode() == "wal"
    archive.upsert_daily_summary({"date": "2026-11-20", "steps": 1000, "resting_hr": 52})
    archive.upsert_daily_summary({"date": "2026-11-20", "steps": 9000, "stress": 28})
    archive.upsert_sleep({"date": "2026-11-20", "sleep_seconds": 27000, "sleep_score": 82})
    archive.upsert_hrv({"date": "2026-11-20", "last_night_avg": 48})
    archive.upsert_activity(
        {
            "id": "99",
            "date": "2026-11-20",
            "name": "跑",
            "type": "running",
            "duration_s": 1800,
            "distance_m": 5000,
            "training_load": 85,
        }
    )
    counts = archive.count_rows()
    assert counts["daily_summary"] == 1
    assert counts["sleep"] == 1
    assert counts["hrv"] == 1
    assert counts["activities"] == 1
    view = archive.load_bundle_view()
    day = {d["date"]: d for d in view["days"]}["2026-11-20"]
    assert day["steps"] == 9000
    assert day["resting_hr"] == 52
    assert day["hrv"] == 48
    assert day["sleep_seconds"] == 27000
    archive.close()


def test_gdpr_import_from_bundle_json_and_zip(tmp_path):
    bundle = {
        "days": [
            {"date": "2026-11-01", "steps": 5000, "resting_hr": 55, "hrv": 40, "sleep_seconds": 25000},
            {"date": "2026-11-02", "steps": 8000, "hrv": 45},
        ],
        "activities": [
            {"id": "a1", "date": "2026-11-01", "name": "骑", "type": "cycling", "duration_s": 3600, "distance_m": 20000}
        ],
    }
    json_path = tmp_path / "bundle.json"
    json_path.write_text(json.dumps(bundle), encoding="utf-8")
    db = tmp_path / "gdpr.sqlite3"
    archive = Archive(db)
    result = import_into_archive(archive, json_path)
    assert result["ok"] is True
    assert result["counts"]["daily_summary"] >= 2
    assert result["counts"]["activities"] == 1
    archive.close()

    zpath = tmp_path / "export.zip"
    with zipfile.ZipFile(zpath, "w") as zf:
        zf.writestr("DI_CONNECT/bundle.json", json.dumps(bundle))
    result2 = run_gdpr(zpath, db=tmp_path / "fromzip.sqlite3")
    assert result2["ok"] is True
    assert result2["counts"]["activities"] == 1


def test_sync_cli_refuses_api_backfill_without_flag(tmp_path, monkeypatch):
    monkeypatch.setenv("DATA_DIR", str(tmp_path / "data"))
    db = tmp_path / "empty.sqlite3"
    Archive(db).close()
    result = run_api_sync(allow_api_backfill=False, db=db)
    assert result["ok"] is False
    assert "GDPR" in result["message"] or "冷启动" in result["message"]
    assert "--allow-api-backfill" in result["message"]
