"""Garmin API rate gate: 15-minute floor + 429 backoff + HARD HALT (persisted).

Constraint B from docs/garmin-personal-data-guide.md — highest-priority runtime rule.
"""

from __future__ import annotations

import random
from dataclasses import dataclass
from datetime import datetime, timedelta
from typing import Callable

from app.archive import (
    KV_429_COUNT,
    KV_429_WINDOW_START,
    KV_BACKOFF_INDEX,
    KV_BACKOFF_UNTIL,
    KV_HARD_HALT_UNTIL,
    KV_LAST_API_CALL_AT,
    Archive,
)
from app.clock import SHANGHAI, iso_sh, now_sh

MIN_INTERVAL_SECONDS = 15 * 60  # N2: 900s
BACKOFF_SECONDS = [60, 120, 240, 480]  # max 4 retries
SECOND_429_WINDOW_SECONDS = 10 * 60
HARD_HALT_HOURS = 72
JITTER_FRACTION = 0.20


class RateGateError(RuntimeError):
    """Raised when a call must not proceed (hard halt / interval / backoff)."""


@dataclass
class GateDecision:
    allowed: bool
    reason: str = ""
    retry_after_seconds: int = 0
    hard_halt: bool = False
    hard_halt_until: str | None = None
    backoff_index: int | None = None
    message: str = ""


def _parse_iso(value: str | None) -> datetime | None:
    if not value or not isinstance(value, str):
        return None
    text = value.strip()
    if not text:
        return None
    try:
        moment = datetime.fromisoformat(text)
    except ValueError:
        return None
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=SHANGHAI)
    return moment.astimezone(SHANGHAI)


def _iso(moment: datetime) -> str:
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=SHANGHAI)
    return moment.astimezone(SHANGHAI).isoformat(timespec="seconds")


class RateGate:
    """Persists gate state in Archive kv + sync_log so restarts keep discipline."""

    def __init__(
        self,
        archive: Archive,
        *,
        rng: random.Random | None = None,
        sleep_fn: Callable[[float], None] | None = None,
    ):
        self.archive = archive
        self._rng = rng or random.Random()
        self._sleep = sleep_fn

    def check_before_call(self, *, now: datetime | None = None) -> GateDecision:
        moment = now or now_sh()
        halt_until = _parse_iso(self.archive.kv_get(KV_HARD_HALT_UNTIL))
        if halt_until is not None and moment < halt_until:
            remaining = int(max(1, (halt_until - moment).total_seconds()))
            return GateDecision(
                allowed=False,
                reason="hard_halt",
                retry_after_seconds=remaining,
                hard_halt=True,
                hard_halt_until=_iso(halt_until),
                message=(
                    f"佳明 API 硬停止中（HARD HALT），需人工介入。解除时间约 {_iso(halt_until)}。"
                    "在此之前不要自动重试，否则可能触发账户锁定。"
                ),
            )

        backoff_until = _parse_iso(self.archive.kv_get(KV_BACKOFF_UNTIL))
        if backoff_until is not None and moment < backoff_until:
            remaining = int(max(1, (backoff_until - moment).total_seconds()))
            idx_raw = self.archive.kv_get(KV_BACKOFF_INDEX)
            try:
                idx = int(idx_raw) if idx_raw is not None else None
            except ValueError:
                idx = None
            return GateDecision(
                allowed=False,
                reason="backoff_429",
                retry_after_seconds=remaining,
                backoff_index=idx,
                message=f"处于 429 退避中，约 {remaining} 秒后再试。",
            )

        last = _parse_iso(self.archive.kv_get(KV_LAST_API_CALL_AT))
        if last is not None:
            elapsed = (moment - last).total_seconds()
            if elapsed < MIN_INTERVAL_SECONDS:
                remaining = int(max(1, MIN_INTERVAL_SECONDS - elapsed))
                return GateDecision(
                    allowed=False,
                    reason="min_interval",
                    retry_after_seconds=remaining,
                    message=(
                        f"同步过于频繁。佳明 API 最小间隔 {MIN_INTERVAL_SECONDS // 60} 分钟，"
                        f"请再等待约 {max(1, (remaining + 59) // 60)} 分钟。"
                    ),
                )
        return GateDecision(allowed=True, reason="ok")

    def require_allowed(self, *, now: datetime | None = None) -> GateDecision:
        decision = self.check_before_call(now=now)
        if not decision.allowed:
            raise RateGateError(decision.message or decision.reason)
        return decision

    def record_api_call(
        self,
        *,
        now: datetime | None = None,
        endpoint: str = "garmin",
        status: str = "called",
        http_status: int | None = None,
    ) -> None:
        moment = now or now_sh()
        stamp = _iso(moment)
        self.archive.kv_set(KV_LAST_API_CALL_AT, stamp, at=stamp)
        self.archive.append_sync_log(
            endpoint=endpoint,
            status=status,
            http_status=http_status,
            rate_429_count_window=self._429_count(),
            hard_halt_until=self.archive.kv_get(KV_HARD_HALT_UNTIL),
            at=stamp,
        )

    def record_success(self, *, now: datetime | None = None, endpoint: str = "garmin") -> None:
        """Successful call clears the current 429 window count (Constraint B)."""
        moment = now or now_sh()
        stamp = _iso(moment)
        self.archive.kv_set(KV_LAST_API_CALL_AT, stamp, at=stamp)
        self.archive.kv_delete(KV_429_COUNT)
        self.archive.kv_delete(KV_429_WINDOW_START)
        self.archive.kv_delete(KV_BACKOFF_UNTIL)
        self.archive.kv_delete(KV_BACKOFF_INDEX)
        self.archive.append_sync_log(
            endpoint=endpoint,
            status="ok",
            http_status=200,
            rate_429_count_window=0,
            at=stamp,
        )

    def record_429(
        self,
        *,
        now: datetime | None = None,
        endpoint: str = "garmin",
        retry_after_header: float | None = None,
    ) -> GateDecision:
        moment = now or now_sh()
        stamp = _iso(moment)
        count = self._429_count()
        window_start = _parse_iso(self.archive.kv_get(KV_429_WINDOW_START))

        if count >= 1 and window_start is not None:
            age = (moment - window_start).total_seconds()
            if age <= SECOND_429_WINDOW_SECONDS:
                # Second 429 within 10 minutes → HARD HALT 72h.
                halt_until = moment + timedelta(hours=HARD_HALT_HOURS)
                halt_iso = _iso(halt_until)
                self.archive.kv_set(KV_HARD_HALT_UNTIL, halt_iso, at=stamp)
                self.archive.kv_set(KV_429_COUNT, str(count + 1), at=stamp)
                self.archive.kv_delete(KV_BACKOFF_UNTIL)
                self.archive.append_sync_log(
                    endpoint=endpoint,
                    status="hard_halt",
                    http_status=429,
                    detail="second 429 within 10 minutes",
                    rate_429_count_window=count + 1,
                    hard_halt_until=halt_iso,
                    at=stamp,
                )
                return GateDecision(
                    allowed=False,
                    reason="hard_halt",
                    retry_after_seconds=int(HARD_HALT_HOURS * 3600),
                    hard_halt=True,
                    hard_halt_until=halt_iso,
                    message=(
                        "10 分钟内第二次 429：已 HARD HALT 72 小时。"
                        f"需人工介入，最早 {_iso(halt_until)} 后再试。"
                    ),
                )

        # First 429 (or outside window): start/reset window and apply backoff sequence.
        if window_start is None or (moment - window_start).total_seconds() > SECOND_429_WINDOW_SECONDS:
            count = 0
            self.archive.kv_set(KV_429_WINDOW_START, stamp, at=stamp)

        new_count = count + 1
        self.archive.kv_set(KV_429_COUNT, str(new_count), at=stamp)
        # Backoff index: 0..3 for the four retries; clamp at last.
        idx = min(max(0, new_count - 1), len(BACKOFF_SECONDS) - 1)
        base = BACKOFF_SECONDS[idx]
        if retry_after_header is not None and retry_after_header > 0:
            base = max(base, float(retry_after_header))
        delay = self._with_jitter(base)
        until = moment + timedelta(seconds=delay)
        until_iso = _iso(until)
        self.archive.kv_set(KV_BACKOFF_UNTIL, until_iso, at=stamp)
        self.archive.kv_set(KV_BACKOFF_INDEX, str(idx), at=stamp)
        self.archive.kv_set(KV_LAST_API_CALL_AT, stamp, at=stamp)
        self.archive.append_sync_log(
            endpoint=endpoint,
            status="backoff_429",
            http_status=429,
            detail=f"backoff_index={idx} delay={delay}s",
            rate_429_count_window=new_count,
            at=stamp,
        )
        return GateDecision(
            allowed=False,
            reason="backoff_429",
            retry_after_seconds=int(delay),
            hard_halt=False,
            backoff_index=idx,
            message=f"收到 429，退避约 {int(delay)} 秒（第 {idx + 1}/{len(BACKOFF_SECONDS)} 档）。",
        )

    def clear_hard_halt(self, *, now: datetime | None = None) -> None:
        """Manual recovery after human review (not automatic)."""
        stamp = _iso(now or now_sh())
        self.archive.kv_delete(KV_HARD_HALT_UNTIL)
        self.archive.kv_delete(KV_429_COUNT)
        self.archive.kv_delete(KV_429_WINDOW_START)
        self.archive.kv_delete(KV_BACKOFF_UNTIL)
        self.archive.kv_delete(KV_BACKOFF_INDEX)
        self.archive.append_sync_log(
            endpoint="gate",
            status="hard_halt_cleared",
            detail="manual clear",
            at=stamp,
        )

    def _429_count(self) -> int:
        raw = self.archive.kv_get(KV_429_COUNT)
        try:
            return int(raw or 0)
        except ValueError:
            return 0

    def _with_jitter(self, base: float) -> float:
        # Uniform jitter up to +20% (never below base).
        return float(base) * (1.0 + self._rng.random() * JITTER_FRACTION)
