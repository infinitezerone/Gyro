package dev.gyro.core.model.time

import java.util.Locale

/**
 * Formats milliseconds as "MM:SS" or "H:MM:SS" ([padHours] true pads the hours to two digits, e.g. "01:23:45").
 *
 * Milliseconds round to the nearest second and negative values clamp to 0. The project's only duration formatter.
 */
fun formatDuration(ms: Long, padHours: Boolean = false): String {
    val totalSeconds = ((ms + 500L) / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        val hourFormat = if (padHours) "%02d" else "%d"
        String.format(Locale.US, "$hourFormat:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
