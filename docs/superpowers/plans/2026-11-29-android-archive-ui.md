# Android Room Archive + Glanceable UI Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Migrate the Android app to a Room SQLite archive matching desktop schema v1, enforce RateGate, GDPR import, and replace the text-heavy data tab with a glanceable status + Vico charts, plus dashboard/briefing/alerts polish.

**Architecture:** Room is the authority store. Sync and GDPR write through an Archive repository + RateGate. Analysis builds bundles from Room. UI home shows status color + four metrics; detail/dashboard use Vico.

**Tech Stack:** Kotlin, Jetpack Compose, Room, OkHttp, Vico, JUnit

**Spec:** `docs/superpowers/specs/2026-11-29-android-archive-ui-design.md`

---

### Task 1: Gradle — Room + Vico + test deps

**Files:**
- Modify: `android/app/build.gradle.kts`
- Modify: `android/build.gradle.kts` (ksp if needed)

- [ ] Add Room, KSP, Vico, coroutines-test, truth/junit
- [ ] Sync/assemble compiles empty project still

### Task 2: RateGate (TDD)

**Files:**
- Create: `android/app/src/test/java/.../sync/RateGateTest.kt`
- Create: `android/app/src/main/java/.../sync/RateGate.kt`
- Create: in-memory kv store interface used by gate (before full Room)

- [ ] Tests for 15m floor, backoff sequence, second 429 → HARD HALT
- [ ] Implement RateGate
- [ ] Tests pass on JVM

### Task 3: Room schema + ArchiveRepository

**Files:**
- Create: `android/.../archive/*.kt` (entities, dao, database, repository)
- Create: `android/app/src/test/java/.../archive/ArchiveRepositoryTest.kt`

- [ ] Entities match Python schema
- [ ] Upsert daily/sleep/hrv/activities + kv helpers
- [ ] In-memory Room tests

### Task 4: Bundle bridge + Analysis input

**Files:**
- Create: `android/.../archive/BundleAssembler.kt`
- Modify: `AppViewModel.kt`, `Storage.kt` (migration flag)

- [ ] Assemble Analysis-compatible JSONObject from Room
- [ ] Migrate legacy cache bundle → Room once
- [ ] Empty archive → sample data path unchanged

### Task 5: Wire GarminSync through RateGate + Room

**Files:**
- Modify: `GarminSync.kt`, `AppViewModel.kt`, `SyncPolicy.kt` defaults toward 15m

- [ ] Before each Garmin HTTP call, RateGate.check
- [ ] On 429, RateGate.record429
- [ ] On success upsert Room + optional legacy cache
- [ ] Surface hard_halt in UI state

### Task 6: GDPR import

**Files:**
- Create: `android/.../archive/GdprImporter.kt`
- Modify: Settings UI + ViewModel SAF launcher

- [ ] Parse zip json/csv heuristics similar to Python
- [ ] Write Room; unit test with fixture bytes

### Task 7: Glanceable DataScreen + status mapping

**Files:**
- Create: `android/.../ui/data/StatusMapper.kt` + test
- Modify: `DataScreen.kt`, theme colors

- [ ] Status strip + four metrics + sync
- [ ] Collapse long text under 详情

### Task 8: Vico charts + dashboard panels

**Files:**
- Replace custom `Charts.kt` usage with Vico
- Create: dashboard composables / screen section

- [ ] Load/CTL chart + recovery chart on home detail
- [ ] Four dashboard panels

### Task 9: Briefing + alerts

**Files:**
- Create: `Briefing.kt`, `AlertEngine.kt`, `assets/alerts/rules.json`
- Wire settings/data entry points

- [ ] Unit tests for rules
- [ ] UI: generate briefing, show alert list

### Task 10: README + assembleDebug

**Files:**
- Modify: `android/README.md`, root README Android section

- [ ] Document build/GDPR/HARD HALT
- [ ] `./gradlew test assembleDebug` green
---

I'm using the writing-plans skill to create the implementation plan. Next: execute Task 1–3.