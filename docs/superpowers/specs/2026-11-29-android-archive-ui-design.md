# Android App: Room Archive + Glanceable UI

**Date:** 2026-11-29  
**Status:** Approved  
**Approach:** Data layer first, then UI (方案 1)

## Goals

Ship an Android client that:

1. Uses the **same SQLite schema v1** as desktop `data/archive.sqlite3` (Room + WAL).
2. Enforces guide constraints: **15 min API floor**, 429 backoff, **HARD HALT 72h**, GDPR-first cold start.
3. Opens on a **glanceable home**: green/yellow/red one-liner + Sleep / HRV / Load / TSB.
4. Adds read-only dashboard panels, local briefing + threshold alerts.
5. Is daily-usable (settings, sync UX, README, unit tests).

Out of scope this round: Cloud Agent env, MCP on phone, Oura/cross-source, n8n, activity heatmap, SMTP from phone.

## Data layer

- Room DB file: `filesDir/archive.sqlite3`.
- Tables: `meta`, `kv`, `daily_summary`, `sleep`, `hrv`, `activities`, `activity_details`, `sync_log` — field-aligned with `app/archive.py`.
- Secrets stay in private files (existing Storage secrets path); not in SQLite.
- Single archive DB (v1); active profile only selects which Personal API Key syncs.
- `RateGate` Kotlin port: persist state in `kv` + `sync_log`.
- `GarminSync` upserts into Room after fetch; all API calls go through RateGate.
- GDPR: SAF zip picker → parse → upsert Room; API backfill requires explicit user confirm.
- One-time migration: if legacy JSON bundle exists, import then mark migrated.
- `Analysis` keeps metric logic; input assembled from Room (or sample when empty).

## Data home UI

- Status strip: green / yellow / red + ≤16-char headline from existing flags.
- Four large metrics: Sleep, HRV, Load (acute 7d), TSB.
- Sync button + short rate-limit / HARD HALT hint.
- Range chips affect charts/detail only; status strip always “latest day”.
- Long suggestions/details collapsed under 「详情」.
- Charts via **Vico** (Compose-native), not custom Canvas.

## Dashboard / automation / polish

- Dashboard panels (Vico): recovery, sleep stages, ACWR/load, HRV+RHR ±1SD.
- Briefing: generate local short text (copy); no SMTP required.
- Alerts: ≥3 bundled rules (overtraining / recovery window / sync stale); badge + list.
- Settings: GDPR import, clear HARD HALT after cooldown, keys, sync policy messaging.
- README: JDK 17, SDK, assembleDebug, install.
- JVM unit tests: RateGate N2/N3, Room upsert, status color mapping, alert rules.

## Chart library

Default: **Vico**. Alternative (not preferred): MPAndroidChart via `AndroidView`.
