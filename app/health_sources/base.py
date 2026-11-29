"""HealthSourceAdapter interface — local data only, never hits Garmin API."""

from __future__ import annotations

from abc import ABC, abstractmethod
from typing import Any


class HealthSourceAdapter(ABC):
    """Common surface for Garmin and secondary health sources."""

    @property
    @abstractmethod
    def name(self) -> str:
        raise NotImplementedError

    @abstractmethod
    def get_daily_metrics(self, date_range: tuple[str, str]) -> list[dict[str, Any]]:
        """Return day-keyed metric rows for [start, end] inclusive (YYYY-MM-DD)."""

    @abstractmethod
    def get_activities(
        self,
        date_range: tuple[str, str],
        filters: dict[str, Any] | None = None,
    ) -> list[dict[str, Any]]:
        """Return activity summaries in the window."""

    @abstractmethod
    def get_time_series(
        self,
        metric: str,
        date_range: tuple[str, str],
    ) -> list[dict[str, Any]]:
        """Return [{date, value}, ...] for one metric."""
