package com.garminanalysis.app.ui.components

/**
 * Calendar-aware X tick indices so 7-day vs 90-day charts read as different time scales
 * (daily ticks vs weekly/biweekly), instead of always stretching ~5 evenly spaced marks.
 */
object ChartXAxis {
    fun tickIndices(pointCount: Int): List<Int> {
        if (pointCount <= 0) return emptyList()
        if (pointCount == 1) return listOf(0)
        if (pointCount <= 8) return (0 until pointCount).toList()

        val step = when {
            pointCount <= 14 -> 2
            pointCount <= 40 -> 7
            pointCount <= 100 -> 14
            else -> 30
        }
        val out = ArrayList<Int>()
        out += 0
        var i = step
        while (i < pointCount - 1) {
            out += i
            i += step
        }
        if (out.last() != pointCount - 1) out += pointCount - 1
        return out
    }

    fun shortDate(raw: String, includeYear: Boolean = false): String {
        val text = raw.trim()
        if (text.length >= 10 && text[4] == '-' && text[7] == '-') {
            val y = text.substring(2, 4)
            val m = text.substring(5, 7).trimStart('0').ifEmpty { "0" }
            val d = text.substring(8, 10).trimStart('0').ifEmpty { "0" }
            return if (includeYear) "$y/$m/$d" else "$m/$d"
        }
        return text.take(5)
    }

    /** True when first/last labels sit in different calendar years. */
    fun spanCrossesYear(xLabels: List<String>): Boolean {
        if (xLabels.size < 2) return false
        fun yearOf(s: String): String? {
            val t = s.trim()
            return if (t.length >= 4 && t[4] == '-') t.take(4) else null
        }
        val a = yearOf(xLabels.first()) ?: return false
        val b = yearOf(xLabels.last()) ?: return false
        return a != b
    }
}
