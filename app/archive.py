"""SQLite WAL archive for Garmin personal data (local read-mostly store).

Shared by the sync CLI, dashboard, and (later) MCP — never write to Garmin here.
"""

from __future__ import annotations

import json
import sqlite3
from pathlib import Path
from typing import Any, Iterable

from app.clock import iso_sh

SCHEMA_VERSION = 1

SCHEMA_SQL = """
PRAGMA journal_mode=WAL;
PRAGMA synchronous=NORMAL;

CREATE TABLE IF NOT EXISTS meta (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS kv (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS daily_summary (
  date TEXT PRIMARY KEY,
  steps REAL,
  resting_hr REAL,
  stress_avg REAL,
  body_battery_high REAL,
  body_battery_low REAL,
  body_battery REAL,
  calories REAL,
  raw_json TEXT,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sleep (
  date TEXT PRIMARY KEY,
  sleep_score REAL,
  deep_s REAL,
  light_s REAL,
  rem_s REAL,
  awake_s REAL,
  sleep_seconds REAL,
  overnight_hrv REAL,
  raw_json TEXT,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS hrv (
  date TEXT PRIMARY KEY,
  last_night_avg REAL,
  weekly_avg REAL,
  status TEXT,
  raw_json TEXT,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS activities (
  activity_id TEXT PRIMARY KEY,
  start_time TEXT,
  date TEXT,
  sport TEXT,
  name TEXT,
  duration REAL,
  distance REAL,
  avg_hr REAL,
  training_load REAL,
  raw_json TEXT,
  updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS activity_details (
  activity_id TEXT PRIMARY KEY,
  splits_json TEXT,
  hr_zones_json TEXT,
  power_json TEXT,
  raw_json TEXT,
  updated_at TEXT NOT NULL,
  FOREIGN KEY (activity_id) REFERENCES activities(activity_id)
);

CREATE TABLE IF NOT EXISTS sync_log (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  endpoint TEXT NOT NULL,
  last_synced_date TEXT,
  status TEXT,
  http_status INTEGER,
  detail TEXT,
  rate_429_count_window INTEGER DEFAULT 0,
  hard_halt_until TEXT,
  created_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_activities_date ON activities(date);
CREATE INDEX IF NOT EXISTS idx_sync_log_created ON sync_log(created_at);
"""

# Rate-limit / gate keys persisted in kv (survive restarts).
KV_LAST_API_CALL_AT = "rate.last_api_call_at"
KV_429_COUNT = "rate.429_count_window"
KV_429_WINDOW_START = "rate.429_window_start"
KV_BACKOFF_UNTIL = "rate.backoff_until"
KV_BACKOFF_INDEX = "rate.backoff_index"
KV_HARD_HALT_UNTIL = "rate.hard_halt_until"


class Archive:
    """Thin SQLite WAL wrapper. One file per data directory (shared across users for v1)."""

    def __init__(self, path: Path | str):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(str(self.path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA foreign_keys=ON")
        self.ensure_schema()

    def close(self) -> None:
        self._conn.close()

    def __enter__(self) -> Archive:
        return self

    def __exit__(self, *exc: object) -> None:
        self.close()

    def ensure_schema(self) -> None:
        self._conn.executescript(SCHEMA_SQL)
        self._conn.execute(
            "INSERT INTO meta(key, value) VALUES(?, ?) "
            "ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            ("schema_version", str(SCHEMA_VERSION)),
        )
        self._conn.commit()
        # Re-assert WAL after executescript (some platforms reset it).
        mode = self._conn.execute("PRAGMA journal_mode=WAL").fetchone()[0]
        if str(mode).lower() != "wal":
            raise RuntimeError(f"SQLite WAL mode required, got {mode!r}")

    def journal_mode(self) -> str:
        return str(self._conn.execute("PRAGMA journal_mode").fetchone()[0]).lower()

    def readonly_execute(self, sql: str, params: tuple | list = ()) -> list[dict[str, Any]]:
        """WAL-safe read via a separate read-only connection (dashboard/MCP)."""
        uri = f"file:{self.path}?mode=ro"
        conn = sqlite3.connect(uri, uri=True, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        try:
            # Readers should not block writers unduly; query_only is extra safety.
            conn.execute("PRAGMA query_only=ON")
            cur = conn.execute(sql, params)
            return [dict(row) for row in cur.fetchall()]
        finally:
            conn.close()

    # --- kv / rate-limit persistence ---

    def kv_get(self, key: str) -> str | None:
        row = self._conn.execute("SELECT value FROM kv WHERE key = ?", (key,)).fetchone()
        return None if row is None else str(row["value"])

    def kv_set(self, key: str, value: str, *, at: str | None = None) -> None:
        stamp = at or iso_sh()
        self._conn.execute(
            "INSERT INTO kv(key, value, updated_at) VALUES(?, ?, ?) "
            "ON CONFLICT(key) DO UPDATE SET value=excluded.value, updated_at=excluded.updated_at",
            (key, value, stamp),
        )
        self._conn.commit()

    def kv_delete(self, key: str) -> None:
        self._conn.execute("DELETE FROM kv WHERE key = ?", (key,))
        self._conn.commit()

    def get_hard_halt_until(self) -> str | None:
        return self.kv_get(KV_HARD_HALT_UNTIL)

    def set_hard_halt_until(self, until_iso: str | None, *, at: str | None = None) -> None:
        if until_iso is None:
            self.kv_delete(KV_HARD_HALT_UNTIL)
        else:
            self.kv_set(KV_HARD_HALT_UNTIL, until_iso, at=at)

    def append_sync_log(
        self,
        *,
        endpoint: str,
        status: str,
        last_synced_date: str | None = None,
        http_status: int | None = None,
        detail: str | None = None,
        rate_429_count_window: int = 0,
        hard_halt_until: str | None = None,
        at: str | None = None,
    ) -> None:
        stamp = at or iso_sh()
        self._conn.execute(
            "INSERT INTO sync_log("
            "endpoint, last_synced_date, status, http_status, detail, "
            "rate_429_count_window, hard_halt_until, created_at"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
            (
                endpoint,
                last_synced_date,
                status,
                http_status,
                detail,
                rate_429_count_window,
                hard_halt_until,
                stamp,
            ),
        )
        self._conn.commit()

    # --- upserts ---

    def upsert_daily_summary(self, row: dict[str, Any], *, at: str | None = None) -> None:
        stamp = at or iso_sh()
        day = str(row["date"])[:10]
        self._conn.execute(
            "INSERT INTO daily_summary("
            "date, steps, resting_hr, stress_avg, body_battery_high, body_battery_low, "
            "body_battery, calories, raw_json, updated_at"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(date) DO UPDATE SET "
            "steps=COALESCE(excluded.steps, daily_summary.steps), "
            "resting_hr=COALESCE(excluded.resting_hr, daily_summary.resting_hr), "
            "stress_avg=COALESCE(excluded.stress_avg, daily_summary.stress_avg), "
            "body_battery_high=COALESCE(excluded.body_battery_high, daily_summary.body_battery_high), "
            "body_battery_low=COALESCE(excluded.body_battery_low, daily_summary.body_battery_low), "
            "body_battery=COALESCE(excluded.body_battery, daily_summary.body_battery), "
            "calories=COALESCE(excluded.calories, daily_summary.calories), "
            "raw_json=COALESCE(excluded.raw_json, daily_summary.raw_json), "
            "updated_at=excluded.updated_at",
            (
                day,
                row.get("steps"),
                row.get("resting_hr"),
                row.get("stress_avg", row.get("stress")),
                row.get("body_battery_high"),
                row.get("body_battery_low"),
                row.get("body_battery"),
                row.get("calories"),
                _raw_json(row),
                stamp,
            ),
        )
        self._conn.commit()

    def upsert_sleep(self, row: dict[str, Any], *, at: str | None = None) -> None:
        stamp = at or iso_sh()
        day = str(row["date"])[:10]
        self._conn.execute(
            "INSERT INTO sleep("
            "date, sleep_score, deep_s, light_s, rem_s, awake_s, sleep_seconds, "
            "overnight_hrv, raw_json, updated_at"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(date) DO UPDATE SET "
            "sleep_score=COALESCE(excluded.sleep_score, sleep.sleep_score), "
            "deep_s=COALESCE(excluded.deep_s, sleep.deep_s), "
            "light_s=COALESCE(excluded.light_s, sleep.light_s), "
            "rem_s=COALESCE(excluded.rem_s, sleep.rem_s), "
            "awake_s=COALESCE(excluded.awake_s, sleep.awake_s), "
            "sleep_seconds=COALESCE(excluded.sleep_seconds, sleep.sleep_seconds), "
            "overnight_hrv=COALESCE(excluded.overnight_hrv, sleep.overnight_hrv), "
            "raw_json=COALESCE(excluded.raw_json, sleep.raw_json), "
            "updated_at=excluded.updated_at",
            (
                day,
                row.get("sleep_score"),
                row.get("deep_s"),
                row.get("light_s"),
                row.get("rem_s"),
                row.get("awake_s"),
                row.get("sleep_seconds"),
                row.get("overnight_hrv", row.get("hrv")),
                _raw_json(row),
                stamp,
            ),
        )
        self._conn.commit()

    def upsert_hrv(self, row: dict[str, Any], *, at: str | None = None) -> None:
        stamp = at or iso_sh()
        day = str(row["date"])[:10]
        self._conn.execute(
            "INSERT INTO hrv(date, last_night_avg, weekly_avg, status, raw_json, updated_at) "
            "VALUES (?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(date) DO UPDATE SET "
            "last_night_avg=COALESCE(excluded.last_night_avg, hrv.last_night_avg), "
            "weekly_avg=COALESCE(excluded.weekly_avg, hrv.weekly_avg), "
            "status=COALESCE(excluded.status, hrv.status), "
            "raw_json=COALESCE(excluded.raw_json, hrv.raw_json), "
            "updated_at=excluded.updated_at",
            (
                day,
                row.get("last_night_avg", row.get("hrv")),
                row.get("weekly_avg"),
                row.get("status"),
                _raw_json(row),
                stamp,
            ),
        )
        self._conn.commit()

    def upsert_activity(self, row: dict[str, Any], *, at: str | None = None) -> None:
        stamp = at or iso_sh()
        activity_id = row.get("activity_id", row.get("id"))
        if activity_id is None or str(activity_id).strip() == "":
            # Synthetic key for GDPR rows without an id.
            activity_id = "fallback:{date}|{name}|{duration}|{distance}".format(
                date=row.get("date") or row.get("start_time") or "",
                name=row.get("name") or "",
                duration=row.get("duration", row.get("duration_s")) if row.get("duration", row.get("duration_s")) is not None else "",
                distance=row.get("distance", row.get("distance_m")) if row.get("distance", row.get("distance_m")) is not None else "",
            )
        activity_id = str(activity_id)
        self._conn.execute(
            "INSERT INTO activities("
            "activity_id, start_time, date, sport, name, duration, distance, avg_hr, "
            "training_load, raw_json, updated_at"
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(activity_id) DO UPDATE SET "
            "start_time=COALESCE(excluded.start_time, activities.start_time), "
            "date=COALESCE(excluded.date, activities.date), "
            "sport=COALESCE(excluded.sport, activities.sport), "
            "name=COALESCE(excluded.name, activities.name), "
            "duration=COALESCE(excluded.duration, activities.duration), "
            "distance=COALESCE(excluded.distance, activities.distance), "
            "avg_hr=COALESCE(excluded.avg_hr, activities.avg_hr), "
            "training_load=COALESCE(excluded.training_load, activities.training_load), "
            "raw_json=COALESCE(excluded.raw_json, activities.raw_json), "
            "updated_at=excluded.updated_at",
            (
                activity_id,
                row.get("start_time"),
                (str(row["date"])[:10] if row.get("date") else None),
                row.get("sport", row.get("type")),
                row.get("name"),
                row.get("duration", row.get("duration_s")),
                row.get("distance", row.get("distance_m")),
                row.get("avg_hr", row.get("avg_hr_bpm")),
                row.get("training_load"),
                _raw_json(row),
                stamp,
            ),
        )
        self._conn.commit()

    def upsert_activity_details(self, row: dict[str, Any], *, at: str | None = None) -> None:
        stamp = at or iso_sh()
        activity_id = str(row["activity_id"])
        self._conn.execute(
            "INSERT INTO activity_details("
            "activity_id, splits_json, hr_zones_json, power_json, raw_json, updated_at"
            ") VALUES (?, ?, ?, ?, ?, ?) "
            "ON CONFLICT(activity_id) DO UPDATE SET "
            "splits_json=COALESCE(excluded.splits_json, activity_details.splits_json), "
            "hr_zones_json=COALESCE(excluded.hr_zones_json, activity_details.hr_zones_json), "
            "power_json=COALESCE(excluded.power_json, activity_details.power_json), "
            "raw_json=COALESCE(excluded.raw_json, activity_details.raw_json), "
            "updated_at=excluded.updated_at",
            (
                activity_id,
                _maybe_json(row.get("splits_json", row.get("splits"))),
                _maybe_json(row.get("hr_zones_json", row.get("hr_zones"))),
                _maybe_json(row.get("power_json", row.get("power"))),
                _raw_json(row),
                stamp,
            ),
        )
        self._conn.commit()

    def merge_bundle_days_and_activities(self, bundle: dict[str, Any], *, at: str | None = None) -> None:
        """Incremental merge from the existing JSON bundle shape into SQLite."""
        stamp = at or iso_sh()
        for day in bundle.get("days") or []:
            if not isinstance(day, dict) or not day.get("date"):
                continue
            self.upsert_daily_summary(day, at=stamp)
            if any(day.get(k) is not None for k in ("sleep_seconds", "sleep_score", "deep_s", "light_s", "rem_s")):
                self.upsert_sleep(day, at=stamp)
            if day.get("hrv") is not None:
                self.upsert_hrv({"date": day["date"], "hrv": day.get("hrv"), "last_night_avg": day.get("hrv")}, at=stamp)
        for act in bundle.get("activities") or []:
            if isinstance(act, dict):
                self.upsert_activity(act, at=stamp)

    def has_any_data(self) -> bool:
        for table in ("daily_summary", "sleep", "hrv", "activities"):
            row = self._conn.execute(f"SELECT 1 FROM {table} LIMIT 1").fetchone()
            if row is not None:
                return True
        return False

    def count_rows(self) -> dict[str, int]:
        out: dict[str, int] = {}
        for table in ("daily_summary", "sleep", "hrv", "activities", "activity_details", "sync_log"):
            out[table] = int(self._conn.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0])
        return out

    def load_bundle_view(self) -> dict[str, Any]:
        """Rebuild a minimal analyze()-compatible bundle from SQLite (optional bridge)."""
        days_map: dict[str, dict] = {}
        for row in self._conn.execute("SELECT * FROM daily_summary ORDER BY date"):
            day = dict(row)
            key = day["date"]
            days_map[key] = {
                "date": key,
                "steps": day["steps"],
                "resting_hr": day["resting_hr"],
                "stress": day["stress_avg"],
                "body_battery": day["body_battery"],
                "calories": day["calories"],
            }
        for row in self._conn.execute("SELECT * FROM sleep ORDER BY date"):
            day = dict(row)
            key = day["date"]
            entry = days_map.setdefault(key, {"date": key})
            entry["sleep_seconds"] = day["sleep_seconds"]
            entry["sleep_score"] = day["sleep_score"]
            if day["overnight_hrv"] is not None:
                entry.setdefault("hrv", day["overnight_hrv"])
        for row in self._conn.execute("SELECT * FROM hrv ORDER BY date"):
            day = dict(row)
            key = day["date"]
            entry = days_map.setdefault(key, {"date": key})
            if day["last_night_avg"] is not None:
                entry["hrv"] = day["last_night_avg"]
        activities = []
        for row in self._conn.execute("SELECT * FROM activities ORDER BY date, activity_id"):
            act = dict(row)
            activities.append(
                {
                    "id": act["activity_id"],
                    "name": act["name"] or "",
                    "type": act["sport"] or "other",
                    "date": act["date"],
                    "duration_s": act["duration"],
                    "distance_m": act["distance"],
                    "avg_hr": act["avg_hr"],
                    "training_load": act["training_load"],
                }
            )
        return {
            "sample": False,
            "fetched_at": iso_sh(),
            "warnings": [],
            "profile": {},
            "activities": activities,
            "days": [days_map[k] for k in sorted(days_map)],
        }


def _raw_json(row: dict[str, Any]) -> str | None:
    if "raw_json" in row and isinstance(row["raw_json"], str):
        return row["raw_json"]
    try:
        return json.dumps(row, ensure_ascii=False, default=str)
    except (TypeError, ValueError):
        return None


def _maybe_json(value: Any) -> str | None:
    if value is None:
        return None
    if isinstance(value, str):
        return value
    return json.dumps(value, ensure_ascii=False, default=str)


def default_archive_path(data_dir: Path) -> Path:
    return Path(data_dir) / "archive.sqlite3"


def open_default_archive(data_dir: Path | None = None) -> Archive:
    from app import storage

    root = data_dir or storage.data_dir()
    storage.ensure_private_dir(Path(root))
    return Archive(default_archive_path(Path(root)))
