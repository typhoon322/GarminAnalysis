"""GDPR export → SQLite cold-start importer (Constraint C / N5).

Default first-day path: parse a Garmin “导出你的数据” ZIP/folder into the local
archive. Does not call Garmin APIs.
"""

from __future__ import annotations

import argparse
import csv
import io
import json
import re
import sys
import zipfile
from pathlib import Path
from typing import Any, Iterable

from app.archive import Archive, open_default_archive
from app.clock import iso_sh

# Common Garmin GDPR / Connect export file name hints (case-insensitive).
_DAILY_HINTS = re.compile(r"(dailies|daily[_-]?summary|wellness|uwa|steps|aggregated)", re.I)
_SLEEP_HINTS = re.compile(r"sleep", re.I)
_HRV_HINTS = re.compile(r"(hrv|heart[_-]?rate[_-]?variability)", re.I)
_ACTIVITY_HINTS = re.compile(r"(activit|summarizedActivities|fitness_activities)", re.I)


def _open_members(source: Path) -> list[tuple[str, bytes]]:
    """Return (name, bytes) for files inside a ZIP or a directory tree."""
    source = source.expanduser().resolve()
    if not source.exists():
        raise FileNotFoundError(f"找不到 GDPR 导出路径：{source}")
    out: list[tuple[str, bytes]] = []
    if source.is_file() and zipfile.is_zipfile(source):
        with zipfile.ZipFile(source, "r") as zf:
            for info in zf.infolist():
                if info.is_dir():
                    continue
                name = info.filename
                if name.endswith((".json", ".csv", ".JSON", ".CSV")):
                    out.append((name, zf.read(info)))
        return out
    if source.is_dir():
        for path in source.rglob("*"):
            if path.is_file() and path.suffix.lower() in {".json", ".csv"}:
                out.append((str(path.relative_to(source)), path.read_bytes()))
        return out
    if source.is_file() and source.suffix.lower() in {".json", ".csv"}:
        return [(source.name, source.read_bytes())]
    raise ValueError(f"不支持的 GDPR 导出格式：{source}（需要 ZIP、目录，或 JSON/CSV）")


def _decode(raw: bytes) -> str:
    for enc in ("utf-8-sig", "utf-8", "utf-16", "latin-1"):
        try:
            return raw.decode(enc)
        except UnicodeDecodeError:
            continue
    return raw.decode("utf-8", errors="replace")


def _load_json(raw: bytes) -> Any:
    return json.loads(_decode(raw))


def _load_csv_rows(raw: bytes) -> list[dict[str, str]]:
    text = _decode(raw)
    reader = csv.DictReader(io.StringIO(text))
    return [dict(row) for row in reader]


def _day(value: Any) -> str | None:
    if value is None:
        return None
    text = str(value).strip()
    if not text:
        return None
    if len(text) >= 10 and text[4] == "-" and text[7] == "-":
        return text[:10]
    # Unix epoch seconds / millis (GDPR summarizedActivities beginTimestamp)
    if len(text) >= 10 and text.isdigit():
        from datetime import datetime, timezone, timedelta

        n = int(text)
        ms = n if n >= 10_000_000_000 else n * 1000
        sh = timezone(timedelta(hours=8))
        return datetime.fromtimestamp(ms / 1000.0, tz=sh).date().isoformat()
    m = re.search(r"(\d{4})[/-](\d{1,2})[/-](\d{1,2})", text)
    if m:
        return f"{int(m.group(1)):04d}-{int(m.group(2)):02d}-{int(m.group(3)):02d}"
    return None


def _num(value: Any) -> float | None:
    if value is None or value == "":
        return None
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _walk_dicts(node: Any) -> Iterable[dict]:
    if isinstance(node, list):
        for item in node:
            yield from _walk_dicts(item)
    elif isinstance(node, dict):
        yield node
        for value in node.values():
            if isinstance(value, (dict, list)):
                yield from _walk_dicts(value)


def _pick(row: dict, *keys: str) -> Any:
    lower = {str(k).lower(): v for k, v in row.items()}
    for key in keys:
        if key in row and row[key] not in (None, ""):
            return row[key]
        if key.lower() in lower and lower[key.lower()] not in (None, ""):
            return lower[key.lower()]
    return None


def parse_members(members: list[tuple[str, bytes]]) -> dict[str, list]:
    """Classify export members into daily / sleep / hrv / activities rows."""
    buckets: dict[str, list] = {
        "daily_summary": [],
        "sleep": [],
        "hrv": [],
        "activities": [],
        "_warnings": [],
    }
    for name, raw in members:
        try:
            if name.lower().endswith(".json"):
                payload = _load_json(raw)
                _ingest_json(name, payload, buckets)
            elif name.lower().endswith(".csv"):
                rows = _load_csv_rows(raw)
                _ingest_csv(name, rows, buckets)
        except (json.JSONDecodeError, csv.Error, UnicodeError, ValueError, TypeError) as exc:
            buckets["_warnings"].append(f"{name}: {exc}")
    return buckets


def _ingest_json(name: str, payload: Any, buckets: dict[str, list]) -> None:
    lower = name.lower()
    # Our own bundle.json shape (optional bridge / re-import).
    if isinstance(payload, dict) and ("days" in payload or "activities" in payload):
        for day in payload.get("days") or []:
            if isinstance(day, dict) and day.get("date"):
                buckets["daily_summary"].append(day)
                if any(day.get(k) is not None for k in ("sleep_seconds", "sleep_score")):
                    buckets["sleep"].append(day)
                if day.get("hrv") is not None:
                    buckets["hrv"].append(
                        {"date": day["date"], "last_night_avg": day["hrv"], "hrv": day["hrv"]}
                    )
        for act in payload.get("activities") or []:
            if isinstance(act, dict):
                buckets["activities"].append(act)
        return

    for node in _walk_dicts(payload):
        day = _day(_pick(node, "calendarDate", "date", "summaryDate", "Calendar Date", "Day"))
        if day is None:
            start = _pick(node, "startTimeLocal", "startTimeGMT", "beginTimestamp", "Start Time")
            day = _day(start) if start else None

        if _ACTIVITY_HINTS.search(lower) or _pick(node, "activityId", "activityUUID", "Activity ID"):
            duration = _num(_pick(node, "duration", "durationInSeconds", "Elapsed Duration", "duration_s"))
            if duration is not None and duration > 0:
                if duration > 1_000_000:
                    duration = duration / 1000.0
                sport = _pick(node, "activityType", "sport", "Activity Type")
                if isinstance(sport, dict):
                    sport = sport.get("typeKey") or sport.get("typeId")
                buckets["activities"].append(
                    {
                        "id": _pick(node, "activityId", "activityUUID", "Activity ID", "id"),
                        "date": day,
                        "start_time": _pick(node, "startTimeLocal", "startTimeGMT", "Start Time"),
                        "name": _pick(node, "activityName", "name", "Activity Name") or "",
                        "type": sport or "other",
                        "duration_s": duration,
                        "distance_m": _num(_pick(node, "distance", "distanceInMeters", "Distance")),
                        "avg_hr": _num(_pick(node, "averageHR", "avgHR", "Average Heart Rate")),
                        "training_load": _num(
                            _pick(node, "activityTrainingLoad", "training_load", "Training Load")
                        ),
                    }
                )
                continue

        if day is None:
            continue

        if _SLEEP_HINTS.search(lower) or _pick(node, "sleepTimeSeconds", "deepSleepSeconds", "sleepScores"):
            scores = node.get("sleepScores")
            score_val = None
            if isinstance(scores, dict):
                overall = scores.get("overall")
                if isinstance(overall, dict):
                    score_val = _num(overall.get("value"))
            if score_val is None:
                score_val = _num(_pick(node, "sleep_score", "Sleep Score"))
            buckets["sleep"].append(
                {
                    "date": day,
                    "sleep_seconds": _num(
                        _pick(node, "sleepTimeSeconds", "sleep_seconds", "Total Sleep Duration")
                    ),
                    "sleep_score": score_val,
                    "deep_s": _num(_pick(node, "deepSleepSeconds", "deep_s")),
                    "light_s": _num(_pick(node, "lightSleepSeconds", "light_s")),
                    "rem_s": _num(_pick(node, "remSleepSeconds", "rem_s")),
                    "awake_s": _num(_pick(node, "awakeSleepSeconds", "awake_s")),
                    "overnight_hrv": _num(_pick(node, "avgOvernightHrv", "overnight_hrv")),
                }
            )

        if _HRV_HINTS.search(lower) or _pick(node, "lastNightAvg", "hrvValue", "weeklyAvg"):
            buckets["hrv"].append(
                {
                    "date": day,
                    "last_night_avg": _num(
                        _pick(node, "lastNightAvg", "hrvValue", "hrv", "last_night_avg")
                    ),
                    "weekly_avg": _num(_pick(node, "weeklyAvg", "weekly_avg")),
                    "status": _pick(node, "status", "Status"),
                }
            )

        if _DAILY_HINTS.search(lower) or _pick(node, "totalSteps", "restingHeartRate", "steps"):
            buckets["daily_summary"].append(
                {
                    "date": day,
                    "steps": _num(_pick(node, "totalSteps", "steps", "Steps")),
                    "resting_hr": _num(
                        _pick(node, "restingHeartRate", "resting_hr", "Resting Heart Rate")
                    ),
                    "stress": _num(_pick(node, "averageStressLevel", "overallStressLevel", "stress")),
                    "body_battery": _num(_pick(node, "bodyBatteryMostRecentValue", "body_battery")),
                    "body_battery_high": _num(
                        _pick(node, "bodyBatteryHighestValue", "body_battery_high")
                    ),
                    "body_battery_low": _num(
                        _pick(node, "bodyBatteryLowestValue", "body_battery_low")
                    ),
                    "calories": _num(_pick(node, "totalKilocalories", "calories", "Calories")),
                }
            )


def _ingest_csv(name: str, rows: list[dict[str, str]], buckets: dict[str, list]) -> None:
    for row in rows:
        _ingest_json(name, row, buckets)


def import_into_archive(archive: Archive, source: Path) -> dict[str, Any]:
    members = _open_members(source)
    parsed = parse_members(members)
    stamp = iso_sh()
    for row in parsed.get("daily_summary") or []:
        if isinstance(row, dict) and row.get("date"):
            archive.upsert_daily_summary(row, at=stamp)
    for row in parsed.get("sleep") or []:
        if isinstance(row, dict) and row.get("date"):
            archive.upsert_sleep(row, at=stamp)
    for row in parsed.get("hrv") or []:
        if isinstance(row, dict) and row.get("date"):
            archive.upsert_hrv(row, at=stamp)
    for row in parsed.get("activities") or []:
        if isinstance(row, dict):
            archive.upsert_activity(row, at=stamp)
    counts = archive.count_rows()
    archive.append_sync_log(
        endpoint="gdpr_import",
        status="ok",
        detail=f"imported from {source.name}",
        at=stamp,
    )
    return {
        "ok": True,
        "source": str(source),
        "files_seen": len(members),
        "counts": counts,
        "warnings": list(parsed.get("_warnings") or []),
        "message": (
            f"GDPR 导入完成：daily={counts['daily_summary']} sleep={counts['sleep']} "
            f"hrv={counts['hrv']} activities={counts['activities']}"
        ),
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="将 Garmin GDPR 导出包导入本地 SQLite 归档（冷启动默认路径，不调用 API）。"
    )
    parser.add_argument("export_path", type=Path, help="GDPR ZIP、解压目录，或 bundle JSON")
    parser.add_argument(
        "--db",
        type=Path,
        default=None,
        help="SQLite 路径（默认 DATA_DIR/archive.sqlite3）",
    )
    args = parser.parse_args(argv)
    archive = Archive(args.db) if args.db else open_default_archive()
    try:
        result = import_into_archive(archive, args.export_path)
    except (OSError, ValueError) as exc:
        print(f"错误：{exc}", file=sys.stderr)
        return 1
    finally:
        archive.close()
    print(result["message"])
    for w in (result.get("warnings") or [])[:12]:
        print(f"警告：{w}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
