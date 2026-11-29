"""MCP tools read fixture SQLite only — no Garmin network."""

from __future__ import annotations

import json
import os

import pytest

from app.archive import Archive
from app.mcp_server import McpSession
from app.mcp_tools import McpToolService, TOOL_DEFINITIONS


@pytest.fixture
def seeded_archive(tmp_path):
    db = tmp_path / "mcp.sqlite3"
    archive = Archive(db)
    archive.upsert_daily_summary(
        {"date": "2026-11-20", "steps": 9000, "resting_hr": 52, "stress": 28, "body_battery": 61, "calories": 2200}
    )
    archive.upsert_daily_summary(
        {"date": "2026-11-21", "steps": 8000, "resting_hr": 53, "stress": 30, "body_battery": 55, "calories": 2100}
    )
    archive.upsert_sleep(
        {
            "date": "2026-11-20",
            "sleep_score": 82,
            "sleep_seconds": 27000,
            "deep_s": 5000,
            "light_s": 15000,
            "rem_s": 5000,
            "awake_s": 2000,
        }
    )
    archive.upsert_hrv({"date": "2026-11-20", "last_night_avg": 48, "weekly_avg": 50, "status": "BALANCED"})
    archive.upsert_hrv({"date": "2026-11-21", "last_night_avg": 45})
    archive.upsert_activity(
        {
            "id": "act-1",
            "date": "2026-11-20",
            "name": "慢跑",
            "type": "running",
            "duration_s": 1800,
            "distance_m": 5000,
            "avg_hr": 140,
            "training_load": 85,
        }
    )
    archive.upsert_activity_details(
        {
            "activity_id": "act-1",
            "splits": [400, 410, 405],
            "hr_zones": {"z2": 1200, "z3": 600},
            "samples": list(range(100)),
        }
    )
    yield archive
    archive.close()


def test_tool_definitions_cover_required_names():
    names = {t["name"] for t in TOOL_DEFINITIONS}
    assert names == {
        "garmin_get_day",
        "garmin_get_trend",
        "garmin_compare_periods",
        "garmin_get_baseline",
        "garmin_list_activities",
        "garmin_get_activity",
        "garmin_query",
        "garmin_show_chart",
    }


def test_get_day_and_trend_from_sqlite(seeded_archive, monkeypatch):
    monkeypatch.setenv("GARMIN_FITNESS_DISABLE_NETWORK", "1")
    # Prove no accidental network dependency is required.
    monkeypatch.delenv("http_proxy", raising=False)
    svc = McpToolService(seeded_archive)
    day = svc.get_day("2026-11-20")
    assert day["source"] == "sqlite"
    assert day["daily_summary"]["steps"] == 9000
    assert day["sleep"]["sleep_score"] == 82
    assert day["hrv"]["last_night_avg"] == 48
    assert len(day["activities"]) == 1

    trend = svc.get_trend("hrv", "2026-11-20", "2026-11-21", granularity="day")
    assert trend["summary"]["n"] == 2
    assert trend["series"][0]["value"] == 48


def test_compare_baseline_list_chart(seeded_archive):
    svc = McpToolService(seeded_archive)
    cmp_ = svc.compare_periods(
        "steps",
        {"start": "2026-11-20", "end": "2026-11-20"},
        {"start": "2026-11-21", "end": "2026-11-21"},
    )
    assert cmp_["delta_mean_b_minus_a"] == -1000.0

    base = svc.get_baseline("resting_hr", lookback_days=28)
    assert base["baseline"]["n"] >= 1
    assert base["band"]["low"] is not None

    listed = svc.list_activities(sport="running", limit=10)
    assert listed["count"] == 1
    assert listed["activities"][0]["activity_id"] == "act-1"

    chart = svc.show_chart("body_battery", "2026-11-20", "2026-11-21")
    assert chart["chart"]["type"] == "line"
    assert len(chart["chart"]["labels"]) >= 1


def test_get_activity_omits_samples_by_default(seeded_archive):
    svc = McpToolService(seeded_archive)
    slim = svc.get_activity("act-1", include_samples=False)
    assert slim["details"] is not None
    # Large sample arrays omitted
    assert "samples" not in (slim["details"] or {})
    full = svc.get_activity("act-1", include_samples=True)
    assert "samples" in (full["details"] or {}) or full["details"].get("raw_json")


def test_garmin_query_select_only(seeded_archive):
    svc = McpToolService(seeded_archive)
    ok = svc.query("SELECT date, steps FROM daily_summary ORDER BY date")
    assert ok["ok"] is True
    assert ok["row_count"] == 2
    bad = svc.query("DELETE FROM daily_summary")
    assert bad["ok"] is False
    assert "拒绝" in bad["error"] or "SELECT" in bad["error"]


def test_mcp_session_tools_call_jsonrpc(seeded_archive):
    session = McpSession(seeded_archive)
    init = session.handle({"jsonrpc": "2.0", "id": 1, "method": "initialize", "params": {}})
    assert init["result"]["serverInfo"]["name"] == "garmin-personal-data"

    listed = session.handle({"jsonrpc": "2.0", "id": 2, "method": "tools/list"})
    assert len(listed["result"]["tools"]) == 8

    called = session.handle(
        {
            "jsonrpc": "2.0",
            "id": 3,
            "method": "tools/call",
            "params": {"name": "garmin_get_day", "arguments": {"date": "2026-11-20"}},
        }
    )
    text = called["result"]["content"][0]["text"]
    payload = json.loads(text)
    assert payload["daily_summary"]["resting_hr"] == 52
    assert payload["source"] == "sqlite"
    # Ensure test environment forbids live Garmin hammering.
    assert os.environ.get("GARMIN_FITNESS_DISABLE_NETWORK") == "1"
