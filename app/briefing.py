"""D1 morning briefing — SQLite only; optional SMTP / webhook delivery."""

from __future__ import annotations

import argparse
import json
import os
import smtplib
import statistics
import sys
import urllib.error
import urllib.request
from datetime import date, timedelta
from email.message import EmailMessage
from pathlib import Path
from typing import Any

from app.analysis import ACWR_ACUTE_DAYS, ACWR_CHRONIC_DAYS, acwr_series
from app.archive import Archive, open_default_archive
from app.clock import iso_sh, today_sh


def _mean(vals: list[float]) -> float | None:
    return statistics.mean(vals) if vals else None


def _stdev(vals: list[float]) -> float | None:
    if len(vals) < 2:
        return 0.0 if vals else None
    return statistics.pstdev(vals)


def build_briefing(
    archive: Archive,
    *,
    on_date: date | None = None,
    baseline_days: int = 28,
) -> dict[str, Any]:
    """Build yesterday's recovery briefing from SQLite (no Garmin API)."""
    today = on_date or today_sh()
    target = today - timedelta(days=1)
    day = target.isoformat()
    base_start = (target - timedelta(days=max(7, baseline_days) - 1)).isoformat()

    daily = archive.readonly_execute("SELECT * FROM daily_summary WHERE date = ?", (day,))
    sleep = archive.readonly_execute("SELECT * FROM sleep WHERE date = ?", (day,))
    hrv = archive.readonly_execute("SELECT * FROM hrv WHERE date = ?", (day,))
    acts = archive.readonly_execute(
        "SELECT activity_id, sport, name, duration, training_load FROM activities WHERE date = ?",
        (day,),
    )

    hrv_hist = [
        float(r["last_night_avg"])
        for r in archive.readonly_execute(
            "SELECT last_night_avg FROM hrv WHERE date >= ? AND date < ? AND last_night_avg IS NOT NULL",
            (base_start, day),
        )
        if r["last_night_avg"] is not None
    ]
    rhr_hist = [
        float(r["resting_hr"])
        for r in archive.readonly_execute(
            "SELECT resting_hr FROM daily_summary WHERE date >= ? AND date < ? AND resting_hr IS NOT NULL",
            (base_start, day),
        )
        if r["resting_hr"] is not None
    ]

    hrv_val = None
    if hrv and hrv[0]["last_night_avg"] is not None:
        hrv_val = float(hrv[0]["last_night_avg"])
    elif sleep and sleep[0].get("overnight_hrv") is not None:
        hrv_val = float(sleep[0]["overnight_hrv"])

    rhr_val = float(daily[0]["resting_hr"]) if daily and daily[0]["resting_hr"] is not None else None
    battery = float(daily[0]["body_battery"]) if daily and daily[0]["body_battery"] is not None else None
    stress = float(daily[0]["stress_avg"]) if daily and daily[0]["stress_avg"] is not None else None
    sleep_score = float(sleep[0]["sleep_score"]) if sleep and sleep[0]["sleep_score"] is not None else None
    sleep_hours = (
        float(sleep[0]["sleep_seconds"]) / 3600.0
        if sleep and sleep[0]["sleep_seconds"] is not None
        else None
    )

    hrv_mean, hrv_sd = _mean(hrv_hist), _stdev(hrv_hist)
    rhr_mean, rhr_sd = _mean(rhr_hist), _stdev(rhr_hist)
    flags: list[str] = []
    if hrv_val is not None and hrv_mean is not None and hrv_sd is not None and hrv_sd > 0:
        if hrv_val < hrv_mean - hrv_sd:
            flags.append("HRV 低于基线 1 SD")
    if rhr_val is not None and rhr_mean is not None and rhr_sd is not None and rhr_sd > 0:
        if rhr_val > rhr_mean + rhr_sd:
            flags.append("静息心率高于基线 1 SD")
    if sleep_score is not None and sleep_score < 60:
        flags.append("睡眠分数偏低")
    if battery is not None and battery < 40:
        flags.append("身体电量偏低")

    # Simple ACWR hint from recent loads.
    load_start = (target - timedelta(days=ACWR_CHRONIC_DAYS - 1)).isoformat()
    load_rows = {
        r["date"]: float(r["load"] or 0)
        for r in archive.readonly_execute(
            "SELECT date, SUM(training_load) AS load FROM activities "
            "WHERE date >= ? AND date <= ? GROUP BY date",
            (load_start, day),
        )
    }
    loads: list[float] = []
    c = date.fromisoformat(load_start)
    while c <= target:
        loads.append(load_rows.get(c.isoformat(), 0.0))
        c += timedelta(days=1)
    acwr = acwr_series(loads)[-1] if loads else None
    if acwr is not None and acwr > 1.5:
        flags.append(f"ACWR 偏高（{acwr:.2f}）")

    if not flags:
        verdict = "恢复状态大致平稳，可按计划训练，留意主观疲劳。"
        advice = "保持有氧主量，避免突然加量；睡眠与补水按往常执行。"
    elif any("ACWR" in f or "HRV" in f for f in flags):
        verdict = "恢复偏紧，建议降低强度或缩短课次。"
        advice = "今天优先 Zone2 / 技术课或休息；把高强度挪到 HRV 回升之后。"
    else:
        verdict = "有个别恢复指标偏离，训练宜保守。"
        advice = "可进行中低强度有氧；睡前减少屏幕与咖啡因。"

    metrics = {
        "date": day,
        "hrv": hrv_val,
        "hrv_baseline_mean": None if hrv_mean is None else round(hrv_mean, 2),
        "resting_hr": rhr_val,
        "body_battery": battery,
        "stress": stress,
        "sleep_score": sleep_score,
        "sleep_hours": None if sleep_hours is None else round(sleep_hours, 2),
        "acwr": None if acwr is None else round(acwr, 3),
        "activities": [
            {
                "name": a.get("name") or "",
                "sport": a.get("sport"),
                "duration_min": None
                if a.get("duration") is None
                else round(float(a["duration"]) / 60.0, 1),
                "training_load": a.get("training_load"),
            }
            for a in acts
        ],
        "flags": flags,
    }

    text = _render_text(verdict, advice, metrics)
    html = _render_html(verdict, advice, metrics)
    return {
        "ok": True,
        "generated_at": iso_sh(),
        "source": "sqlite",
        "verdict": verdict,
        "advice": advice,
        "metrics": metrics,
        "text": text,
        "html": html,
        "garmin_api_calls": 0,
    }


def _render_text(verdict: str, advice: str, m: dict[str, Any]) -> str:
    lines = [
        f"佳明晨报 · {m['date']}",
        "",
        f"判断：{verdict}",
        f"建议：{advice}",
        "",
        f"HRV: {m['hrv']}（基线均 {m['hrv_baseline_mean']}）",
        f"静息心率: {m['resting_hr']}",
        f"身体电量: {m['body_battery']}  压力: {m['stress']}",
        f"睡眠分数: {m['sleep_score']}  时长(h): {m['sleep_hours']}",
        f"ACWR: {m['acwr']}",
    ]
    if m["flags"]:
        lines.append("标记：" + "；".join(m["flags"]))
    if m["activities"]:
        lines.append("昨日活动：")
        for a in m["activities"]:
            lines.append(
                f"  - {a['sport']} {a['name']} {a['duration_min']} 分 负荷 {a['training_load']}"
            )
    else:
        lines.append("昨日活动：无")
    lines.append("")
    lines.append("（数据来自本地 SQLite，未调用 Garmin API）")
    return "\n".join(lines)


def _render_html(verdict: str, advice: str, m: dict[str, Any]) -> str:
    flags = "".join(f"<li>{f}</li>" for f in m["flags"]) or "<li>无</li>"
    acts = "".join(
        f"<li>{a['sport']} {a['name']} — {a['duration_min']} 分，负荷 {a['training_load']}</li>"
        for a in m["activities"]
    ) or "<li>无</li>"
    return f"""<!DOCTYPE html>
<html lang="zh-Hans"><body>
<h1>佳明晨报 · {m['date']}</h1>
<p><strong>判断：</strong>{verdict}</p>
<p><strong>建议：</strong>{advice}</p>
<ul>
<li>HRV: {m['hrv']}（基线均 {m['hrv_baseline_mean']}）</li>
<li>静息心率: {m['resting_hr']}</li>
<li>身体电量: {m['body_battery']} · 压力: {m['stress']}</li>
<li>睡眠分数: {m['sleep_score']} · 时长: {m['sleep_hours']} h</li>
<li>ACWR: {m['acwr']}</li>
</ul>
<p>标记</p><ul>{flags}</ul>
<p>昨日活动</p><ul>{acts}</ul>
<p style="color:#666">数据来自本地 SQLite，未调用 Garmin API。</p>
</body></html>"""


def deliver_smtp(briefing: dict[str, Any], *, dry_run: bool = False) -> dict[str, Any]:
    host = (os.environ.get("BRIEFING_SMTP_HOST") or "").strip()
    port = int(os.environ.get("BRIEFING_SMTP_PORT") or "587")
    user = (os.environ.get("BRIEFING_SMTP_USER") or "").strip()
    password = (os.environ.get("BRIEFING_SMTP_PASSWORD") or "").strip()
    mail_from = (os.environ.get("BRIEFING_MAIL_FROM") or user).strip()
    mail_to = (os.environ.get("BRIEFING_MAIL_TO") or "").strip()
    use_tls = (os.environ.get("BRIEFING_SMTP_TLS") or "1").strip() != "0"
    if not host or not mail_to:
        return {"ok": False, "channel": "smtp", "message": "未配置 BRIEFING_SMTP_HOST / BRIEFING_MAIL_TO"}
    if dry_run:
        return {"ok": True, "channel": "smtp", "dry_run": True, "to": mail_to}
    msg = EmailMessage()
    msg["Subject"] = f"佳明晨报 {briefing['metrics']['date']}"
    msg["From"] = mail_from
    msg["To"] = mail_to
    msg.set_content(briefing["text"])
    msg.add_alternative(briefing["html"], subtype="html")
    with smtplib.SMTP(host, port, timeout=30) as smtp:
        if use_tls:
            smtp.starttls()
        if user:
            smtp.login(user, password)
        smtp.send_message(msg)
    return {"ok": True, "channel": "smtp", "to": mail_to}


def deliver_webhook(briefing: dict[str, Any], *, dry_run: bool = False) -> dict[str, Any]:
    url = (os.environ.get("BRIEFING_WEBHOOK_URL") or "").strip()
    if not url:
        return {"ok": False, "channel": "webhook", "message": "未配置 BRIEFING_WEBHOOK_URL"}
    if dry_run:
        return {"ok": True, "channel": "webhook", "dry_run": True, "url": url}
    payload = json.dumps(
        {"text": briefing["text"], "verdict": briefing["verdict"], "metrics": briefing["metrics"]},
        ensure_ascii=False,
    ).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=payload,
        headers={"Content-Type": "application/json; charset=utf-8"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:  # noqa: S310 — user-configured webhook
            return {"ok": True, "channel": "webhook", "status": getattr(resp, "status", 200)}
    except urllib.error.URLError as exc:
        return {"ok": False, "channel": "webhook", "message": str(exc)}


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="从本地 SQLite 生成晨报（可选 SMTP/Webhook）。")
    parser.add_argument("--db", type=Path, default=None)
    parser.add_argument("--date", type=str, default=None, help="以该日为“今天”，晨报覆盖其前一日")
    parser.add_argument("--print", action="store_true", dest="do_print", help="打印文本到 stdout")
    parser.add_argument("--smtp", action="store_true", help="通过 SMTP 发送")
    parser.add_argument("--webhook", action="store_true", help="通过 Webhook POST")
    parser.add_argument("--dry-run", action="store_true", help="只验证配置，不真正发送")
    args = parser.parse_args(argv)

    archive = Archive(args.db) if args.db else open_default_archive()
    try:
        on_date = date.fromisoformat(args.date) if args.date else None
        briefing = build_briefing(archive, on_date=on_date)
    finally:
        archive.close()

    if args.do_print or (not args.smtp and not args.webhook):
        print(briefing["text"])

    results = []
    if args.smtp:
        results.append(deliver_smtp(briefing, dry_run=args.dry_run))
    if args.webhook:
        results.append(deliver_webhook(briefing, dry_run=args.dry_run))
    for item in results:
        print(json.dumps(item, ensure_ascii=False), file=sys.stderr)
        if not item.get("ok"):
            return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
