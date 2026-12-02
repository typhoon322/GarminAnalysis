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