"""Module D: morning briefing + YAML alert rules with simulated SQLite data."""

from __future__ import annotations

from datetime import date, datetime, timedelta
from pathlib import Path

from app.alerts import evaluate_rules, load_rules
from app.archive import KV_LAST_API_CALL_AT, Archive
from app.briefing import build_briefing, deliver_smtp
from app.clock import SHANGHAI

ROOT = Path(__file__).resolve().parents[1]
RULES = ROOT / "examples" / "alerts" / "rules.yaml"


def _seed_recovery_day(archive: Archive, day: str, *, battery: float, sleep_score: float, hrv: float) -> None:
    archive.upsert_daily_summary(
        {"date": day, "body_battery": battery, "resting_hr": 55, "stress": 40}
    )
    archive.upsert_sleep({"date": day, "sleep_score": sleep_score, "sleep_seconds": 6 * 3600})
    archive.upsert_hrv({"date": day, "last_night_avg": hrv})


def test_briefing_from_sqlite_no_garmin(tmp_path, monkeypatch):
    monkeypatch.setenv("GARMIN_FITNESS_DISABLE_NETWORK", "1")
    archive = Archive(tmp_path / "brief.sqlite3")
    # Baseline days
    for i in range(1, 20):
        d = date(2026, 11, i).isoformat()
        _seed_recovery_day(archive, d, battery=70, sleep_score=80, hrv=50)
    # Yesterday relative to 2026-11-21 → 2026-11-20 is stressed
    _seed_recovery_day(archive, "2026-11-20", battery=30, sleep_score=55, hrv=35)
    archive.upsert_activity(
        {
            "id": "y",
            "date": "2026-11-20",
            "type": "running",
            "name": "tempo",
            "duration_s": 2400,
            "training_load": 120,
        }
    )

    briefing = build_briefing(archive, on_date=date(2026, 11, 21))
    assert briefing["ok"] is True
    assert briefing["garmin_api_calls"] == 0
    assert briefing["metrics"]["date"] == "2026-11-20"
    assert briefing["metrics"]["hrv"] == 35
    assert "HRV" in " ".join(briefing["metrics"]["flags"]) or "睡眠" in " ".join(
        briefing["metrics"]["flags"]
    ) or "电量" in " ".join(briefing["metrics"]["flags"])
    assert "佳明晨报" in briefing["text"]
    assert "<h1>" in briefing["html"]

    monkeypatch.setenv("BRIEFING_SMTP_HOST", "smtp.test")
    monkeypatch.setenv("BRIEFING_MAIL_TO", "a@b.c")
    dry = deliver_smtp(briefing, dry_run=True)
    assert dry["ok"] is True and dry["dry_run"] is True
    archive.close()


def test_alert_rules_yaml_three_examples(tmp_path):
    rules = load_rules(RULES)
    assert len(rules) >= 3
    ids = {r["id"] for r in rules}
    assert "overreaching_risk" in ids
    assert "recovery_window" in ids
    assert "sync_pipeline_stale" in ids

    archive = Archive(tmp_path / "alerts.sqlite3")
    # Build chronic load + high recent load for ACWR > 1.5
    start = date(2026, 10, 1)
    for i in range(40):
        d = (start + timedelta(days=i)).isoformat()
        load = 30 if i < 33 else 120
        archive.upsert_activity(
            {
                "id": f"a{i}",
                "date": d,
                "type": "running",
                "name": "x",
                "duration_s": 1800,
                "training_load": load,
            }
        )
        # HRV below a higher historical baseline on last 3 days
        hrv = 55 if i < 37 else 35
        archive.upsert_hrv({"date": d, "last_night_avg": hrv})
        archive.upsert_daily_summary({"date": d, "body_battery": 70, "resting_hr": 50})
        archive.upsert_sleep({"date": d, "sleep_score": 80, "sleep_seconds": 25000})

    # Recovery window: yesterday low battery + low sleep
    end = start + timedelta(days=39)
    yday = (end - timedelta(days=1)).isoformat()
    archive.upsert_daily_summary({"date": yday, "body_battery": 25, "resting_hr": 56})
    archive.upsert_sleep({"date": yday, "sleep_score": 50, "sleep_seconds": 20000})

    # Fresh sync timestamp so sync_stale does NOT fire
    now = datetime(end.year, end.month, end.day, 12, 0, tzinfo=SHANGHAI)
    archive.kv_set(KV_LAST_API_CALL_AT, now.isoformat(timespec="seconds"))
    archive.append_sync_log(endpoint="test", status="ok", at=now.isoformat(timespec="seconds"))

    results = {r["id"]: r for r in evaluate_rules(archive, rules, now=now)}
    assert results["overreaching_risk"]["triggered"] is True
    assert results["recovery_window"]["triggered"] is True
    assert results["sync_pipeline_stale"]["triggered"] is False

    # Stale sync: only an old success remains (wipe fresher sync_log rows).
    old = (now - timedelta(hours=72)).isoformat(timespec="seconds")
    archive._conn.execute("DELETE FROM sync_log")
    archive._conn.commit()
    archive.kv_set(KV_LAST_API_CALL_AT, old)
    archive.append_sync_log(endpoint="test", status="ok", at=old)
    stale = evaluate_rules(archive, rules, now=now)
    by_id = {r["id"]: r for r in stale}
    assert by_id["sync_pipeline_stale"]["triggered"] is True
    archive.close()
