"""D2 threshold alert engine — YAML rules against local SQLite (no Garmin API)."""

from __future__ import annotations

import argparse
import json
import sys
from datetime import date, datetime, timedelta
from pathlib import Path
from typing import Any

from app.analysis import ACWR_CHRONIC_DAYS, acwr_series
from app.archive import Archive, open_default_archive
from app.briefing import deliver_smtp, deliver_webhook
from app.clock import SHANGHAI, iso_sh, today_sh

try:
    import yaml  # type: ignore
except ImportError:  # pragma: no cover — tests install pyyaml; fallback for JSON-only
    yaml = None


def load_rules(path: Path) -> list[dict[str, Any]]:
    text = path.read_text(encoding="utf-8")
    if path.suffix.lower() in {".yaml", ".yml"}:
        if yaml is None:
            raise RuntimeError("需要 PyYAML 才能读取 YAML 规则：pip install pyyaml")
        data = yaml.safe_load(text)
    else:
        data = json.loads(text)
    if isinstance(data, dict):
        rules = data.get("rules") or []
    elif isinstance(data, list):
        rules = data
    else:
        raise ValueError("规则文件格式不对。")
    return [r for r in rules if isinstance(r, dict) and r.get("id")]


def _hrv_baseline(archive: Archive, end: date, lookback: int = 28) -> float | None:
    start = (end - timedelta(days=lookback)).isoformat()
    end_s = end.isoformat()
    vals = [
        float(r["last_night_avg"])
        for r in archive.readonly_execute(
            "SELECT last_night_avg FROM hrv WHERE date >= ? AND date < ? AND last_night_avg IS NOT NULL",
            (start, end_s),
        )
        if r["last_night_avg"] is not None
    ]
    if not vals:
        return None
    return sum(vals) / len(vals)


def _latest_acwr(archive: Archive, end: date) -> float | None:
    start = (end - timedelta(days=ACWR_CHRONIC_DAYS - 1)).isoformat()
    rows = {
        r["date"]: float(r["load"] or 0)
        for r in archive.readonly_execute(
            "SELECT date, SUM(training_load) AS load FROM activities "
            "WHERE date >= ? AND date <= ? GROUP BY date",
            (start, end.isoformat()),
        )
    }
    loads: list[float] = []
    c = date.fromisoformat(start)
    while c <= end:
        loads.append(rows.get(c.isoformat(), 0.0))
        c += timedelta(days=1)
    series = acwr_series(loads)
    return series[-1] if series else None


def _hrv_below_baseline_streak(archive: Archive, end: date, days: int, lookback: int = 28) -> bool:
    baseline = _hrv_baseline(archive, end - timedelta(days=days), lookback=lookback)
    if baseline is None:
        return False
    for i in range(days):
        day = (end - timedelta(days=i)).isoformat()
        rows = archive.readonly_execute(
            "SELECT last_night_avg FROM hrv WHERE date = ? AND last_night_avg IS NOT NULL",
            (day,),
        )
        if not rows:
            return False
        if float(rows[0]["last_night_avg"]) >= baseline:
            return False
    return True


def _day_metrics(archive: Archive, day: str) -> dict[str, Any]:
    daily = archive.readonly_execute("SELECT * FROM daily_summary WHERE date = ?", (day,))
    sleep = archive.readonly_execute("SELECT * FROM sleep WHERE date = ?", (day,))
    return {
        "body_battery": None if not daily else daily[0]["body_battery"],
        "sleep_score": None if not sleep else sleep[0]["sleep_score"],
    }


def _last_success_sync(archive: Archive) -> datetime | None:
    # Prefer sync_log success rows; fall back to kv last API call.
    rows = archive.readonly_execute(
        "SELECT created_at FROM sync_log WHERE status IN ('ok', 'success') "
        "ORDER BY created_at DESC LIMIT 1"
    )
    if rows and rows[0]["created_at"]:
        try:
            stamp = datetime.fromisoformat(str(rows[0]["created_at"]))
            if stamp.tzinfo is None:
                stamp = stamp.replace(tzinfo=SHANGHAI)
            return stamp.astimezone(SHANGHAI)
        except ValueError:
            pass
    from app.archive import KV_LAST_API_CALL_AT

    raw = archive.kv_get(KV_LAST_API_CALL_AT)
    if not raw:
        # Any data update_at as weak signal
        rows = archive.readonly_execute(
            "SELECT MAX(updated_at) AS u FROM daily_summary"
        )
        raw = rows[0]["u"] if rows else None
    if not raw:
        return None
    try:
        stamp = datetime.fromisoformat(str(raw))
    except ValueError:
        return None
    if stamp.tzinfo is None:
        stamp = stamp.replace(tzinfo=SHANGHAI)
    return stamp.astimezone(SHANGHAI)


def evaluate_rule(archive: Archive, rule: dict[str, Any], *, now: datetime | None = None) -> dict[str, Any]:
    moment = now or datetime.now(SHANGHAI)
    today = moment.astimezone(SHANGHAI).date()
    rule_id = str(rule.get("id"))
    kind = str(rule.get("type") or rule.get("kind") or "").strip()
    message = str(rule.get("message") or "")
    triggered = False
    detail: dict[str, Any] = {}

    if kind in {"overreaching", "acwr_hrv"}:
        acwr = _latest_acwr(archive, today)
        streak = int(rule.get("hrv_streak_days") or 3)
        acwr_threshold = float(rule.get("acwr_threshold") or 1.5)
        hrv_low = _hrv_below_baseline_streak(archive, today, streak)
        detail = {"acwr": acwr, "hrv_below_baseline_streak": hrv_low, "streak_days": streak}
        triggered = acwr is not None and acwr > acwr_threshold and hrv_low
        if not message:
            message = "建议降低训练强度（ACWR 偏高且 HRV 连续低于基线）。"

    elif kind in {"recovery_window", "recovery"}:
        day = (today - timedelta(days=1)).isoformat()
        metrics = _day_metrics(archive, day)
        bat_max = float(rule.get("body_battery_max") or 40)
        sleep_max = float(rule.get("sleep_score_max") or 60)
        bat = metrics["body_battery"]
        score = metrics["sleep_score"]
        detail = {"date": day, "body_battery": bat, "sleep_score": score}
        triggered = (
            bat is not None
            and score is not None
            and float(bat) < bat_max
            and float(score) < sleep_max
        )
        if not message:
            message = "优先恢复（身体电量与睡眠分数都偏低）。"

    elif kind in {"sync_stale", "data_gap"}:
        hours = float(rule.get("max_hours") or 48)
        last = _last_success_sync(archive)
        detail = {
            "last_sync_at": None if last is None else last.isoformat(timespec="seconds"),
            "max_hours": hours,
        }
        if last is None:
            triggered = True
            detail["reason"] = "missing_sync_timestamp"
        else:
            age_h = (moment - last).total_seconds() / 3600.0
            detail["age_hours"] = round(age_h, 2)
            triggered = age_h > hours
        if not message:
            message = "同步管道可能中断（超过设定时间未成功同步）。"

    else:
        return {
            "id": rule_id,
            "ok": False,
            "triggered": False,
            "error": f"未知规则类型：{kind}",
        }

    return {
        "id": rule_id,
        "type": kind,
        "ok": True,
        "triggered": bool(triggered),
        "message": message if triggered else "",
        "detail": detail,
        "evaluated_at": iso_sh(moment),
    }


def evaluate_rules(
    archive: Archive,
    rules: list[dict[str, Any]],
    *,
    now: datetime | None = None,
) -> list[dict[str, Any]]:
    return [evaluate_rule(archive, rule, now=now) for rule in rules if rule.get("enabled", True)]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="按 YAML/JSON 规则评估本地归档并可选通知。")
    parser.add_argument("--rules", type=Path, required=True, help="规则文件路径")
    parser.add_argument("--db", type=Path, default=None)
    parser.add_argument("--notify", action="store_true", help="对触发项走 BRIEFING_* SMTP/Webhook")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    rules = load_rules(args.rules)
    archive = Archive(args.db) if args.db else open_default_archive()
    try:
        results = evaluate_rules(archive, rules)
    finally:
        archive.close()

    triggered = [r for r in results if r.get("triggered")]
    print(json.dumps({"results": results, "triggered_count": len(triggered)}, ensure_ascii=False, indent=2))

    if args.notify and triggered:
        # Reuse briefing delivery channels with a compact text payload.
        text = "佳明阈值警报\n" + "\n".join(f"- [{r['id']}] {r['message']}" for r in triggered)
        payload = {
            "text": text,
            "verdict": "阈值触发",
            "metrics": {"date": today_sh().isoformat(), "flags": [r["id"] for r in triggered]},
            "html": f"<pre>{text}</pre>",
        }
        for channel in (deliver_smtp, deliver_webhook):
            info = channel(payload, dry_run=args.dry_run)
            if info.get("ok") or info.get("message", "").startswith("未配置"):
                print(json.dumps(info, ensure_ascii=False), file=sys.stderr)
            elif not info.get("ok"):
                print(json.dumps(info, ensure_ascii=False), file=sys.stderr)
                return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
