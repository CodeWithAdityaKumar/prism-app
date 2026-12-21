package dev.prism.manager.ui

import java.util.Locale

object Format {
    fun bytes(b: Long): String {
        if (b < 0) return "—"
        if (b < 1024) return "$b B"
        val kb = b / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    fun speed(bps: Long): String {
        if (bps <= 0) return ""
        return "${bytes(bps)}/s"
    }

    fun eta(secs: Long?): String {
        if (secs == null || secs <= 0) return ""
        val h = secs / 3600
        val m = (secs % 3600) / 60
        val s = secs % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${s}s"
            else -> "${s}s"
        }
    }

    fun duration(secs: Double?): String {
        if (secs == null || secs <= 0.0) return ""
        val total = secs.toLong()
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }
}
