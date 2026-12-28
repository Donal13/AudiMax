package com.donnydon.audimax.ui

import android.text.format.DateUtils
import java.util.Calendar
import java.util.Locale

object Format {
    /** "1:02:03" or "2:03". */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    }

    /** "12h 5m", "45m" or "under 1m". */
    fun length(ms: Long): String {
        val m = ms.coerceAtLeast(0) / 60_000
        return when {
            m >= 60 -> if (m % 60 == 0L) "${m / 60}h" else "${m / 60}h ${m % 60}m"
            m >= 1 -> "${m}m"
            else -> "under 1m"
        }
    }

    /** "1.25×" */
    fun speed(speed: Float): String {
        val text = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.')
        return "$text×"
    }

    fun percent(progress: Float): String = "${(progress * 100).toInt()}%"

    /** 3.0 becomes "3", 2.5 stays "2.5". */
    fun number(n: Double): String = if (n == Math.floor(n)) n.toLong().toString() else n.toString()

    fun size(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> String.format(Locale.getDefault(), "%.1f GB", bytes / 1e9)
        else -> "${(bytes / 1e6).toInt().coerceAtLeast(1)} MB"
    }

    fun timeOfDay(minutes: Int): String {
        val c = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, minutes / 60)
            set(Calendar.MINUTE, minutes % 60)
        }
        return java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(c.time)
    }

    fun time(at: Long): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(at)

    fun date(at: Long): String = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(at)

    fun day(at: Long): String = when {
        DateUtils.isToday(at) -> "Today"
        DateUtils.isToday(at + DateUtils.DAY_IN_MILLIS) -> "Yesterday"
        else -> date(at)
    }

    /** "3 books", "1 book". */
    fun count(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"
}
