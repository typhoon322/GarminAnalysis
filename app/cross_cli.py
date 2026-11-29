"""CLI for cross-source correlate / join_timeline (local adapters only)."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from app.archive import Archive, open_default_archive
from app.health_sources import GarminAdapter, OuraAdapter, correlate, join_timeline


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="跨源相关 / 时间轴对齐（不调用 Garmin API）。")
    parser.add_argument("--db", type=Path, default=None, help="Garmin SQLite 归档")
    parser.add_argument(
        "--oura",
        type=Path,
        default=Path("examples/fixtures/oura_daily.json"),
        help="Oura 本地 JSON/SQLite fixture",
    )
    sub = parser.add_subparsers(dest="cmd", required=True)

    c = sub.add_parser("correlate", help="计算两指标相关")
    c.add_argument("--metric-a", default="training_load")
    c.add_argument("--metric-b", default="readiness")
    c.add_argument("--start", required=True)
    c.add_argument("--end", required=True)
    c.add_argument("--lag-days", type=int, default=0)

    j = sub.add_parser("join", help="对齐时间轴")
    j.add_argument("--start", required=True)
    j.add_argument("--end", required=True)
    j.add_argument("--garmin-metrics", default="training_load,hrv")
    j.add_argument("--oura-metrics", default="readiness,sleep_score")

    args = parser.parse_args(argv)
    archive = Archive(args.db) if args.db else open_default_archive()
    try:
        garmin = GarminAdapter(archive)
        oura = OuraAdapter(args.oura)
        if args.cmd == "correlate":
            result = correlate(
                garmin,
                args.metric_a,
                oura,
                args.metric_b,
                (args.start, args.end),
                lag_days=args.lag_days,
            )
        else:
            result = join_timeline(
                [garmin, oura],
                {
                    "garmin": [m.strip() for m in args.garmin_metrics.split(",") if m.strip()],
                    "oura": [m.strip() for m in args.oura_metrics.split(",") if m.strip()],
                },
                (args.start, args.end),
            )
    finally:
        archive.close()
    print(json.dumps(result, ensure_ascii=False, indent=2))
    return 0 if result.get("ok") else 1


if __name__ == "__main__":
    raise SystemExit(main())
