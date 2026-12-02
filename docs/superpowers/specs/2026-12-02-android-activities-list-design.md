# Android: Activities List Inner Page

**Date:** 2026-12-02  
**Status:** Design dialogue approved — awaiting user review of this written spec  
**Approach:** A — lightweight overlay page stack (no Navigation Compose, no new bottom tab)

## Goals

1. Move the long activity list off the 详情 tab into a dedicated **inner page**.
2. Support **type filter chips** and **grouped sections** by sport category (跑步 / 骑行 / 滑雪 / …).
3. Entry from both **今天** and **详情**.
4. Keep list items **non-clickable** this round (per-activity detail deferred until splits / zones / power exist).

## Non-goals

- Single-activity detail screen or navigation.
- Populating or reading `activity_details` (splits, HR zones, power).
- New bottom-tab «活动».
- Introducing Navigation Compose.
- `adb uninstall` — ship with `install -r` only.

## Context (current)

- Activities render only on `DetailScreen` «活动记录» as a flat year-filtered list (`ActivityCard`, not clickable).
- Room `activities` holds summary fields only; `activity_details` is unused on Android.
- Sport display uses `ActivityNormalizer` + `Analysis.SPORT_ZH` (skiing keys largely missing today).

## Navigation & entry (§1)

- `GarminApp` owns `activityListOpen` (default false). When true, an overlay covers current tab content with top bar «← 活动»; back closes the overlay and restores the same tab.
- **详情:** Replace the long «活动记录» list with a single entry row, e.g. «活动记录 · N 次 ›».
- **今天:** Add a matching entry near freshness / data overview, e.g. «查看活动记录 ›».
- No per-item click handlers; no detail route stub required beyond leaving the list non-interactive.

## Filter, grouping, categories (§2)

### Chips

- **Type:** `全部` + category chips for categories that appear in the loaded dataset only.
- **Year:** Keep existing year chips; combine with type filter (AND).

### Category buckets (filter + section headers share one mapping)

| Bucket (ZH) | Example typeKeys |
|-------------|------------------|
| 跑步 | `running`, `trail_running`, `treadmill_running`, … |
| 骑行 | `cycling`, `road_biking`, `mountain_biking`, `virtual_ride`, … |
| 滑雪 | `alpine_skiing`, `resort_skiing`, `cross_country_skiing_ws`, `snowboarding`, … (+ `SPORT_ZH` labels) |
| 游泳 | `swimming`, `lap_swimming`, `open_water_swimming`, … |
| 步行/徒步 | `walking`, `hiking`, … |
| 力量/器械 | `strength_training`, `fitness_equipment`, `yoga`, `indoor_cardio`, … |
| 其他 | anything unmatched |

### List body

- Under current filters, render **sections** per bucket that still has rows.
- Section title: «跑步 · 42» (count after filters).
- Within a section, sort newest → oldest by `date` / `start_time`.
- Card content unchanged (title, date, duration, distance, etc.); no chevron / click affordance.

## Implementation sketch (§3)

| Area | Change |
|------|--------|
| New | `ui/data/ActivitiesScreen.kt` — chips + grouped list |
| New / extend | Sport-category helper (e.g. on `ActivityNormalizer` or small `ActivityCategories`) + `SPORT_ZH` skiing entries |
| `GarminApp.kt` | Overlay state + host `ActivitiesScreen` |
| `DetailScreen.kt` | List → entry row |
| `DataScreen.kt` | Entry row on 今天 |
| Tests | Category mapping unit tests |

## Acceptance

1. 今天 and 详情 both open the same activities inner page; back returns to the originating tab.
2. Type + year filters work; list is grouped by category under the active filters.
3. List rows are not clickable.
4. Debug install via `installDebug` / `-r` only; no uninstall.

## Follow-ups (out of this spec)

- Ingest / sync into `activity_details`, then add tappable rows → activity detail page.
- Optional formal Navigation Compose when detail depth warrants it.
