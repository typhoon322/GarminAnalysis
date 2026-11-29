"""N2/N3 rate-gate tests: 15-minute floor and second-429 HARD HALT (mocked clock)."""

from __future__ import annotations

from datetime import datetime, timedelta

import pytest

from app.archive import Archive
from app.clock import SHANGHAI
from app.rate_gate import (
    BACKOFF_SECONDS,
    HARD_HALT_HOURS,
    MIN_INTERVAL_SECONDS,
    SECOND_429_WINDOW_SECONDS,
    RateGate,
    RateGateError,
)


def _t(hour: int = 12, minute: int = 0, day: int = 26) -> datetime:
    return datetime(2026, 11, day, hour, minute, tzinfo=SHANGHAI)


@pytest.fixture
def archive(tmp_path):
    return Archive(tmp_path / "archive.sqlite3")


@pytest.fixture
def gate(archive):
    return RateGate(archive)


def test_n2_blocks_second_api_call_within_15_minutes(gate):
    """N2: two Garmin API calls must be ≥ 900s apart."""
    assert MIN_INTERVAL_SECONDS == 900
    t0 = _t(12, 0)
    decision = gate.check_before_call(now=t0)
    assert decision.allowed is True
    gate.record_api_call(now=t0, endpoint="daily_summary")

    too_soon = t0 + timedelta(seconds=899)
    blocked = gate.check_before_call(now=too_soon)
    assert blocked.allowed is False
    assert blocked.reason == "min_interval"
    assert blocked.retry_after_seconds == 1

    ready = t0 + timedelta(seconds=900)
    ok = gate.check_before_call(now=ready)
    assert ok.allowed is True


def test_n2_persists_across_new_gate_instance(archive):
    t0 = _t(12, 0)
    RateGate(archive).record_api_call(now=t0, endpoint="hrv")
    blocked = RateGate(archive).check_before_call(now=t0 + timedelta(minutes=5))
    assert blocked.allowed is False
    assert blocked.reason == "min_interval"
    assert blocked.retry_after_seconds == 10 * 60


def test_n3_first_429_schedules_backoff_with_sequence(gate):
    assert BACKOFF_SECONDS == [60, 120, 240, 480]
    t0 = _t(12, 0)
    gate.record_api_call(now=t0, endpoint="sleep")
    decision = gate.record_429(now=t0 + timedelta(seconds=1), endpoint="sleep")
    assert decision.allowed is False
    assert decision.reason == "backoff_429"
    assert decision.hard_halt is False
    assert decision.backoff_index == 0
    # Backoff base is 60s; jitter may add up to 20% → [60, 72]
    assert 60 <= decision.retry_after_seconds <= 72

    during = t0 + timedelta(seconds=30)
    still = gate.check_before_call(now=during)
    assert still.allowed is False
    assert still.reason in {"backoff_429", "min_interval"}


def test_n3_second_429_within_10_minutes_writes_hard_halt_72h(gate, archive):
    """N3: second 429 inside 10 minutes → hard_halt_until = now + 72h, persisted."""
    assert SECOND_429_WINDOW_SECONDS == 600
    assert HARD_HALT_HOURS == 72
    t0 = _t(12, 0)
    first = gate.record_429(now=t0, endpoint="activities")
    assert first.hard_halt is False

    t1 = t0 + timedelta(minutes=5)
    second = gate.record_429(now=t1, endpoint="activities")
    assert second.hard_halt is True
    assert second.reason == "hard_halt"
    expected_until = t1 + timedelta(hours=72)
    assert second.hard_halt_until == expected_until.isoformat(timespec="seconds")

    halt = archive.get_hard_halt_until()
    assert halt is not None
    assert halt == expected_until.isoformat(timespec="seconds")

    # Survives process restart (new gate on same SQLite).
    restarted = RateGate(archive)
    blocked = restarted.check_before_call(now=t1 + timedelta(hours=1))
    assert blocked.allowed is False
    assert blocked.reason == "hard_halt"
    assert blocked.hard_halt is True

    with pytest.raises(RateGateError) as excinfo:
        restarted.require_allowed(now=t1 + timedelta(hours=1))
    assert "人工" in str(excinfo.value) or "HARD" in str(excinfo.value).upper() or "硬停止" in str(excinfo.value)


def test_n3_second_429_outside_window_is_fresh_first_backoff(gate):
    t0 = _t(12, 0)
    gate.record_429(now=t0, endpoint="hrv")
    later = t0 + timedelta(minutes=11)
    again = gate.record_429(now=later, endpoint="hrv")
    assert again.hard_halt is False
    assert again.reason == "backoff_429"
    assert again.backoff_index == 0


def test_success_clears_429_window_count(gate):
    t0 = _t(12, 0)
    gate.record_429(now=t0, endpoint="steps")
    # After success, the next 429 is treated as first in a new window.
    gate.record_success(now=t0 + timedelta(minutes=16), endpoint="steps")
    again = gate.record_429(now=t0 + timedelta(minutes=17), endpoint="steps")
    assert again.hard_halt is False
    assert again.backoff_index == 0
