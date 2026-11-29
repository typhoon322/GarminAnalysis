"""Standalone Garmin sync CLI (not embedded in MCP/dashboard).

Cold start defaults to GDPR import. API backfill requires --allow-api-backfill.
Respects the SQLite-persisted rate gate (15 min / 429 HARD HALT).
"""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from app import garmin_sync, storage
from app.archive import Archive, open_default_archive
from app.gdpr_import import import_into_archive
from app.rate_gate import RateGate, RateGateError


def _archive(db: Path | None) -> Archive:
    return Archive(db) if db else open_default_archive()


def run_gdpr(export_path: Path, *, db: Path | None = None) -> dict:
    archive = _archive(db)
    try:
        return import_into_archive(archive, export_path)
    finally:
        archive.close()


def run_api_sync(
    *,
    allow_api_backfill: bool = False,
    db: Path | None = None,
    skip_rate_limit: bool = False,
) -> dict:
    archive = _archive(db)
    try:
        has_data = archive.has_any_data()
        if not has_data and not allow_api_backfill:
            return {
                "ok": False,
                "message": (
                    "冷启动禁止 API 回填。请先用 GDPR 导出导入："
                    "python -m app.gdpr_import <导出包路径>；"
                    "仅当 GDPR 不可用时再显式加 --allow-api-backfill。"
                ),
                "bundle": None,
            }

        user = storage.active_user()
        if not user:
            return {"ok": False, "message": "没有当前配置。请先在页面或 secrets 中保存 Personal API Key。", "bundle": None}

        gate = RateGate(archive)
        if not skip_rate_limit:
            try:
                gate.require_allowed()
            except RateGateError as exc:
                return {
                    "ok": False,
                    "message": str(exc),
                    "bundle": None,
                    "rate_limited": True,
                    "hard_halt": "HARD HALT" in str(exc).upper() or "硬停止" in str(exc),
                }

        result = garmin_sync.sync_account(
            user,
            skip_rate_limit=True,  # CLI owns the authoritative SQLite gate
            archive=archive,
            rate_gate=gate,
        )
        return result
    finally:
        archive.close()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=(
            "独立同步进程：默认冷启动走 GDPR；API 同步需 --allow-api-backfill。"
            "不嵌入 MCP/仪表盘进程。"
        )
    )
    parser.add_argument(
        "--gdpr",
        type=Path,
        default=None,
        help="GDPR 导出 ZIP/目录路径（推荐冷启动）",
    )
    parser.add_argument(
        "--allow-api-backfill",
        action="store_true",
        help="允许在本地归档为空时用 Personal API 回填（降级路径）",
    )
    parser.add_argument(
        "--api-sync",
        action="store_true",
        help="执行增量/回填 API 同步（受 15 分钟门控与 HARD HALT 约束）",
    )
    parser.add_argument("--db", type=Path, default=None, help="SQLite 路径")
    args = parser.parse_args(argv)

    if args.gdpr is not None:
        result = run_gdpr(args.gdpr, db=args.db)
        print(result.get("message") or result)
        return 0 if result.get("ok") else 1

    if args.api_sync or args.allow_api_backfill:
        result = run_api_sync(allow_api_backfill=args.allow_api_backfill, db=args.db)
        print(result.get("message") or result)
        return 0 if result.get("ok") else 1

    parser.print_help()
    print(
        "\n示例：\n"
        "  python -m app.gdpr_import ~/Downloads/garmin-export.zip\n"
        "  python -m app.sync_cli --gdpr ~/Downloads/garmin-export.zip\n"
        "  python -m app.sync_cli --api-sync\n"
        "  python -m app.sync_cli --api-sync --allow-api-backfill\n",
        file=sys.stderr,
    )
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
