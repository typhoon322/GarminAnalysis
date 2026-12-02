# Android Activities List Inner Page Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move the activity list into a dedicated overlay inner page with type filter chips + category-grouped sections, reachable from 今天 and 详情; list rows stay non-clickable.

**Architecture:** Keep the existing 4-tab `GarminApp` scaffold. Add `activityListOpen` overlay state that hosts a new `ActivitiesScreen`. Extract sport→category mapping into `ActivityCategories`. Replace inline lists on Detail/Data with entry rows that flip the overlay open. No Navigation Compose, no activity detail route.

**Tech Stack:** Kotlin, Jetpack Compose Material3, existing `ActivityNormalizer` / `Analysis.SPORT_ZH`, JUnit unit tests, Gradle `:app:testDebugUnitTest` / `:app:installDebug`.

**Spec:** `docs/superpowers/specs/2026-12-02-android-activities-list-design.md`

---

## File structure

| File | Responsibility |
|------|----------------|
| Create: `android/app/src/main/java/com/garminanalysis/app/archive/ActivityCategories.kt` | Bucket enum/ids, typeKey→category, chip order, display labels |
| Create: `android/app/src/test/java/com/garminanalysis/app/archive/ActivityCategoriesTest.kt` | Mapping tests |
| Create: `android/app/src/main/java/com/garminanalysis/app/ui/data/ActivitiesScreen.kt` | Overlay page UI (year + type chips, grouped list, cards) |
| Modify: `android/app/src/main/java/com/garminanalysis/app/analysis/Analysis.kt` | Add skiing (+ related) entries to `SPORT_ZH` |
| Modify: `android/app/src/main/java/com/garminanalysis/app/ui/GarminApp.kt` | Overlay state; pass `onOpenActivities` into Data/Detail |
| Modify: `android/app/src/main/java/com/garminanalysis/app/ui/data/DetailScreen.kt` | Remove long list; entry row |
| Modify: `android/app/src/main/java/com/garminanalysis/app/ui/data/DataScreen.kt` | Entry row on 今天 |
| Modify: `android/app/build.gradle.kts` | Bump `versionCode` / `versionName` when shipping |

---

### Task 1: ActivityCategories (TDD)

**Files:**
- Create: `android/app/src/main/java/com/garminanalysis/app/archive/ActivityCategories.kt`
- Create: `android/app/src/test/java/com/garminanalysis/app/archive/ActivityCategoriesTest.kt`
- Modify: `android/app/src/main/java/com/garminanalysis/app/analysis/Analysis.kt` (`SPORT_ZH` map only)

- [ ] **Step 1: Write the failing test**

Create `ActivityCategoriesTest.kt`:

```kotlin
package com.garminanalysis.app.archive

import org.junit.Assert.assertEquals
import org.junit.Test

class ActivityCategoriesTest {
    @Test
    fun running_family_maps_to_run() {
        assertEquals(ActivityCategories.Id.RUN, ActivityCategories.bucketOf("running"))
        assertEquals(ActivityCategories.Id.RUN, ActivityCategories.bucketOf("trail_running"))
        assertEquals(ActivityCategories.Id.RUN, ActivityCategories.bucketOf("treadmill_running"))
    }

    @Test
    fun cycling_family_maps_to_ride() {
        assertEquals(ActivityCategories.Id.RIDE, ActivityCategories.bucketOf("cycling"))
        assertEquals(ActivityCategories.Id.RIDE, ActivityCategories.bucketOf("road_biking"))
        assertEquals(ActivityCategories.Id.RIDE, ActivityCategories.bucketOf("virtual_ride"))
    }

    @Test
    fun skiing_family_maps_to_ski() {
        assertEquals(ActivityCategories.Id.SKI, ActivityCategories.bucketOf("alpine_skiing"))
        assertEquals(ActivityCategories.Id.SKI, ActivityCategories.bucketOf("resort_skiing"))
        assertEquals(ActivityCategories.Id.SKI, ActivityCategories.bucketOf("cross_country_skiing_ws"))
        assertEquals(ActivityCategories.Id.SKI, ActivityCategories.bucketOf("snowboarding"))
    }

    @Test
    fun unknown_maps_to_other() {
        assertEquals(ActivityCategories.Id.OTHER, ActivityCategories.bucketOf(null))
        assertEquals(ActivityCategories.Id.OTHER, ActivityCategories.bucketOf(""))
        assertEquals(ActivityCategories.Id.OTHER, ActivityCategories.bucketOf("underwater_hockey"))
    }

    @Test
    fun label_zh() {
        assertEquals("跑步", ActivityCategories.labelZh(ActivityCategories.Id.RUN))
        assertEquals("滑雪", ActivityCategories.labelZh(ActivityCategories.Id.SKI))
        assertEquals("其他", ActivityCategories.labelZh(ActivityCategories.Id.OTHER))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run:

```bash
cd android && ./gradlew :app:testDebugUnitTest --tests 'com.garminanalysis.app.archive.ActivityCategoriesTest'
```

Expected: FAIL (class `ActivityCategories` unresolved).

- [ ] **Step 3: Write minimal implementation**

Create `ActivityCategories.kt`:

```kotlin
package com.garminanalysis.app.archive

/**
 * Coarse sport buckets for activity list filter chips + section headers.
 * Fine-grained display names stay on [ActivityNormalizer.Canonical.displaySport] / SPORT_ZH.
 */
object ActivityCategories {
    enum class Id {
        RUN, RIDE, SKI, SWIM, WALK, STRENGTH, OTHER
    }

    /** Chip / section order when present in data. */
    val ORDER: List<Id> = listOf(
        Id.RUN, Id.RIDE, Id.SKI, Id.SWIM, Id.WALK, Id.STRENGTH, Id.OTHER,
    )

    fun labelZh(id: Id): String = when (id) {
        Id.RUN -> "跑步"
        Id.RIDE -> "骑行"
        Id.SKI -> "滑雪"
        Id.SWIM -> "游泳"
        Id.WALK -> "步行/徒步"
        Id.STRENGTH -> "力量/器械"
        Id.OTHER -> "其他"
    }

    fun bucketOf(sportKey: String?): Id {
        val key = sportKey?.trim()?.lowercase()?.replace(' ', '_')?.replace('-', '_').orEmpty()
        if (key.isEmpty()) return Id.OTHER
        return when {
            key.contains("ski") || key.contains("snowboard") || key == "resort_skiing" -> Id.SKI
            key.contains("swim") -> Id.SWIM
            key.contains("cycl") || key.contains("bik") || key.contains("ride") -> Id.RIDE
            key.contains("run") || key == "track_running" -> Id.RUN
            key == "walking" || key == "hiking" || key.contains("walk") || key.contains("hike") -> Id.WALK
            key.contains("strength") || key.contains("fitness") || key.contains("yoga") ||
                key.contains("cardio") || key.contains("elliptical") || key.contains("stair") ||
                key.contains("row") -> Id.STRENGTH
            else -> Id.OTHER
        }
    }

    fun bucketOf(act: ActivityNormalizer.Canonical): Id = bucketOf(act.sport)
}
```

In `Analysis.kt`, extend `SPORT_ZH` (keep existing entries) with at least:

```kotlin
"alpine_skiing" to "高山滑雪",
"resort_skiing" to "雪场滑雪",
"cross_country_skiing_ws" to "越野滑雪",
"cross_country_skiing" to "越野滑雪",
"snowboarding" to "单板滑雪",
"backcountry_skiing" to "滑雪（野外）",
"skate_skiing" to "双板滑冰式滑雪",
```

- [ ] **Step 4: Run test to verify it passes**

```bash
cd android && ./gradlew :app:testDebugUnitTest --tests 'com.garminanalysis.app.archive.ActivityCategoriesTest'
```

Expected: `BUILD SUCCESSFUL`, all tests PASS.

- [ ] **Step 5: Commit**

```bash
git add \
  android/app/src/main/java/com/garminanalysis/app/archive/ActivityCategories.kt \
  android/app/src/test/java/com/garminanalysis/app/archive/ActivityCategoriesTest.kt \
  android/app/src/main/java/com/garminanalysis/app/analysis/Analysis.kt
git commit -m "$(cat <<'EOF'
Add activity sport category buckets for list filters.

EOF
)"
```

---

### Task 2: ActivitiesScreen (grouped list UI)

**Files:**
- Create: `android/app/src/main/java/com/garminanalysis/app/ui/data/ActivitiesScreen.kt`
- Modify: `android/app/src/main/java/com/garminanalysis/app/ui/data/DetailScreen.kt` (remove `ActivityCard` / `MetricChip` private composables after move — or leave until Task 4 deletes the list; preferred: move cards into `ActivitiesScreen` now and delete duplicates in Task 4)

- [ ] **Step 1: Create `ActivitiesScreen.kt`**

Implement a full-screen composable (no Scaffold required; parent provides padding). Signature:

```kotlin
@Composable
fun ActivitiesScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
)
```

UI structure:

1. Top row: IconButton(back) + Text("活动").
2. Parse `vm.recentActivities` via `ActivityNormalizer.fromAnyJson` into `List<Canonical>` (same as current DetailScreen).
3. Year chips: `全部` + distinct years (desc), same logic as current DetailScreen.
4. Type chips: `全部` + for each `ActivityCategories.Id` in `ORDER` that appears in **year-filtered** set, show `FilterChip` with `ActivityCategories.labelZh(id)` and count.
5. Apply filters: year AND category (`categoryFilter == null` means 全部).
6. Group filtered list by `ActivityCategories.bucketOf(act)` following `ORDER`; skip empty buckets.
7. For each group: section header Text(`"${labelZh} · ${count}"`), then cards (newest first — data already sorted in VM).
8. Cap display at 300 total rows across groups (preserve existing limit); show “显示 n / total” if truncated.
9. Empty copy: same Chinese hints as DetailScreen today.
10. **Do not** add `Modifier.clickable` on cards.

Move `ActivityCard` + `MetricChip` from `DetailScreen.kt` into this file as `internal`/`private` composables (copy styling: MistAlt, Forest, Teal, ActivityUnits formatters).

Use `Column(Modifier.verticalScroll(...))` consistent with DetailScreen (not LazyColumn unless already used elsewhere for long lists — keep scroll Column for consistency with current app).

- [ ] **Step 2: Compile check**

```bash
cd android && ./gradlew :app:compileDebugKotlin
```

Expected: SUCCESS (screen may be unused until Task 3).

- [ ] **Step 3: Commit**

```bash
git add android/app/src/main/java/com/garminanalysis/app/ui/data/ActivitiesScreen.kt
git commit -m "$(cat <<'EOF'
Add ActivitiesScreen with type and year filters.

EOF
)"
```

---

### Task 3: GarminApp overlay host

**Files:**
- Modify: `android/app/src/main/java/com/garminanalysis/app/ui/GarminApp.kt`

- [ ] **Step 1: Wire overlay state**

In `GarminApp`:

```kotlin
var activityListOpen by rememberSaveable { mutableStateOf(false) }
```

Change Data/Detail calls to pass open callback:

```kotlin
0 -> DataScreen(vm, Modifier.padding(padding), onOpenActivities = { activityListOpen = true })
1 -> DetailScreen(vm, Modifier.padding(padding), onOpenActivities = { activityListOpen = true })
```

When `activityListOpen` is true, **instead of** (or drawn over) the `when (tab)` content, show:

```kotlin
if (activityListOpen) {
    ActivitiesScreen(
        vm = vm,
        onBack = { activityListOpen = false },
        modifier = Modifier.padding(padding),
    )
} else {
    when (tab) { ... }
}
```

Keep bottom bar visible (spec: overlay covers tab **content**, not necessarily hide nav). Back via screen top bar sets `activityListOpen = false`; switching tabs while open may leave overlay up — acceptable; optional: `onClick` on nav items also set `activityListOpen = false` for clearer UX (do this).

Imports: add `mutableStateOf`, `ActivitiesScreen`.

- [ ] **Step 2: Compile**

```bash
cd android && ./gradlew :app:compileDebugKotlin
```

Expected: FAIL until DataScreen/DetailScreen signatures updated — if so, proceed immediately to Task 4/5 in same session **or** temporarily add default param `onOpenActivities: () -> Unit = {}` on both screens so Task 3 compiles alone. Prefer default empty lambda so Task 3 commit is green:

```kotlin
onOpenActivities: () -> Unit = {},
```

- [ ] **Step 3: Commit**

```bash
git add android/app/src/main/java/com/garminanalysis/app/ui/GarminApp.kt
# include DataScreen/DetailScreen signature-only default param if added here
git commit -m "$(cat <<'EOF'
Host activities list as a tab content overlay.

EOF
)"
```

---

### Task 4: DetailScreen entry row

**Files:**
- Modify: `android/app/src/main/java/com/garminanalysis/app/ui/data/DetailScreen.kt`

- [ ] **Step 1: Replace «活动记录» body**

Update signature:

```kotlin
fun DetailScreen(
    vm: AppViewModel,
    modifier: Modifier = Modifier,
    onOpenActivities: () -> Unit = {},
)
```

Replace the entire year-chip + `ActivityCard` block inside `SectionPanel(title = "活动记录", ...)` with:

```kotlin
SectionPanel(title = "活动记录", accent = Info) {
    Text(
        "同步与 ZIP 导入已统一为同一格式：时长（时分）、距离（公里）。",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val count = vm.archiveCoverage.activityCount
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MistAlt.copy(alpha = 0.75f))
            .clickable(onClick = onOpenActivities)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (count > 0) "活动记录 · $count 次" else "活动记录",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Forest,
        )
        Text("›", style = MaterialTheme.typography.titleLarge, color = Teal)
    }
    if (count == 0) {
        Text(
            "本地还没有活动。请到设置导入历史 ZIP，或点「更新数据」同步。",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
```

Delete private `ActivityCard` / `MetricChip` from this file if they now live only in `ActivitiesScreen`.
Remove unused imports (`FilterChip`, `ActivityNormalizer`, `ActivityUnits`, etc.) if no longer referenced.

- [ ] **Step 2: Compile**

```bash
cd android && ./gradlew :app:compileDebugKotlin
```

Expected: SUCCESS.

- [ ] **Step 3: Commit**

```bash
git add android/app/src/main/java/com/garminanalysis/app/ui/data/DetailScreen.kt
git commit -m "$(cat <<'EOF'
Replace detail activity list with entry to inner page.

EOF
)"
```

---

### Task 5: DataScreen (今天) entry

**Files:**
- Modify: `android/app/src/main/java/com/garminanalysis/app/ui/data/DataScreen.kt`

- [ ] **Step 1: Add entry after freshness card**

Update signature with `onOpenActivities: () -> Unit = {}`.

After `PlainFreshnessCard(...)` (before the sync `Button`), insert:

```kotlin
Row(
    Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(MistAlt.copy(alpha = 0.85f))
        .clickable(onClick = onOpenActivities)
        .padding(horizontal = 14.dp, vertical = 12.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            "查看活动记录",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Forest,
        )
        val n = coverage.activityCount
        Text(
            if (n > 0) "共 $n 条，按跑步 / 骑行 / 滑雪等分类浏览" else "导入或同步后可在这里浏览",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Text("›", style = MaterialTheme.typography.titleLarge, color = Teal)
}
```

Add imports: `clickable`, `Teal` if missing.

- [ ] **Step 2: Compile + category tests**

```bash
cd android && ./gradlew :app:compileDebugKotlin :app:testDebugUnitTest --tests 'com.garminanalysis.app.archive.ActivityCategoriesTest'
```

Expected: SUCCESS.

- [ ] **Step 3: Commit**

```bash
git add android/app/src/main/java/com/garminanalysis/app/ui/data/DataScreen.kt
git commit -m "$(cat <<'EOF'
Add today-tab entry to activities inner page.

EOF
)"
```

---

### Task 6: Version bump, install, smoke check

**Files:**
- Modify: `android/app/build.gradle.kts`

- [ ] **Step 1: Bump version**

Increment from current values (as of plan writing: `versionCode = 11`, `versionName = "1.0.10"` — re-read file and +1):

```kotlin
versionCode = 12
versionName = "1.0.11"
```

- [ ] **Step 2: Install (no uninstall)**

```bash
cd android && ./gradlew :app:installDebug
```

Expected: `Installed on 1 device` / `BUILD SUCCESSFUL`. If `INSTALL_FAILED_ABORTED`, wait for unlock and retry — never `adb uninstall`.

- [ ] **Step 3: Manual smoke (on device)**

1. 今天 → 「查看活动记录 ›」 opens list; back returns to 今天.  
2. 详情 → 「活动记录 · N 次 ›」 opens same list; back returns to 详情.  
3. Type chips filter; sections group (跑步/骑行/滑雪…).  
4. Rows do not navigate.  
5. Bottom tab switch closes overlay (if implemented in Task 3).

- [ ] **Step 4: Commit**

```bash
git add android/app/build.gradle.kts
git commit -m "$(cat <<'EOF'
Ship 1.0.11 activities list inner page.

EOF
)"
```

---

## Spec coverage self-check

| Spec requirement | Task |
|------------------|------|
| Inner page overlay (§1) | 3 |
| Entry from 详情 | 4 |
| Entry from 今天 | 5 |
| Type chips + year chips | 2 |
| Grouped sections + bucket table | 1 + 2 |
| Skiing SPORT_ZH | 1 |
| Non-clickable rows | 2 (explicit) |
| No activity_details / Navigation / new tab | all tasks (omitted) |
| install -r only | 6 |

## Placeholder scan

No TBD / “implement later” / “similar to Task N” without code. Commands and signatures are concrete.
