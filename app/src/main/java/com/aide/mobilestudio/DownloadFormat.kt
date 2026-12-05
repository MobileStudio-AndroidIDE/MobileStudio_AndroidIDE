package com.aide.mobilestudio

import android.content.Context
import java.util.Locale

/**
 * Shared download UI formatting: speed with automatic KB/s ↔ MB/s switching
 * and a human ETA that refreshes every second.
 *
 * Fixes the old "12 MB/s MB/s" double unit (the string resource already
 * carried "MB/s" and the caller appended a second one).
 */
object DownloadFormat {

    /** "812 KB/s" under 1 MB/s, "2.4 MB/s" at or above — never doubled. */
    fun speed(bytesPerSec: Long): String {
        val kb = bytesPerSec / 1024.0
        return if (kb >= 1024.0) {
            String.format(Locale.US, "%.1f MB/s", kb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f KB/s", kb)
        }
    }

    /**
     * Remaining-time text:
     *  - >= 1h  → "1시간 3분 29초" / "1h 3m 29s"
     *  - >= 1m  → "3분 29초" / "3m 29s"
     *  - < 1m   → "29초" / "29s"
     */
    fun eta(context: Context, secondsLeft: Long): String {
        val s = secondsLeft.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        val ko = AppLanguage.isKorean(context)
        return when {
            h > 0 -> if (ko) "${h}시간 ${m}분 ${sec}초" else "${h}h ${m}m ${sec}s"
            m > 0 -> if (ko) "${m}분 ${sec}초" else "${m}m ${sec}s"
            else -> if (ko) "${sec}초" else "${sec}s"
        }
    }

    /** Seconds until the transfer completes given progress; null when unknown. */
    fun secondsRemaining(downloadedBytes: Long, totalBytes: Long, bytesPerSec: Long): Long? {
        if (bytesPerSec <= 0) return null
        if (totalBytes <= 0) return null
        val left = totalBytes - downloadedBytes
        if (left <= 0) return 0L
        return left / bytesPerSec
    }
}
