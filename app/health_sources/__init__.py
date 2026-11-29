"""Cross-source health adapters (local data only)."""

from app.health_sources.base import HealthSourceAdapter
from app.health_sources.cross import correlate, join_timeline
from app.health_sources.garmin_adapter import GarminAdapter
from app.health_sources.oura_adapter import OuraAdapter

__all__ = [
    "HealthSourceAdapter",
    "GarminAdapter",
    "OuraAdapter",
    "correlate",
    "join_timeline",
]
