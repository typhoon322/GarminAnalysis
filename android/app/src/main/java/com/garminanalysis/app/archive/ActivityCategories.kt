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