"""SQL whitelist tests for garmin_query."""

from __future__ import annotations

import pytest

from app.sql_guard import SqlGuardError, assert_readonly_select


@pytest.mark.parametrize(
    "sql",
    [
        "SELECT date, steps FROM daily_summary",
        "select * from sleep where date >= '2026-01-01'",
        "WITH x AS (SELECT date FROM hrv) SELECT * FROM x",
        "SELECT COUNT(*) FROM activities;",
    ],
)
def test_allows_select(sql):
    cleaned = assert_readonly_select(sql)
    assert "SELECT" in cleaned.upper() or cleaned.upper().startswith("WITH")


@pytest.mark.parametrize(
    "sql",
    [
        "INSERT INTO daily_summary(date) VALUES ('2026-01-01')",
        "UPDATE sleep SET sleep_score = 1",
        "DELETE FROM hrv",
        "DROP TABLE activities",
        "ALTER TABLE sleep ADD COLUMN x TEXT",
        "CREATE TABLE evil(x INT)",
        "SELECT 1; DELETE FROM activities",
        "PRAGMA journal_mode",
        "ATTACH DATABASE 'x.db' AS other",
    ],
)
def test_rejects_writes_and_dangerous(sql):
    with pytest.raises(SqlGuardError):
        assert_readonly_select(sql)
