package dev.gyro.feature.history

import dev.gyro.core.model.BrowserHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class HistoryDateBucketTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private val nowMs: Long = LocalDateTime.of(2026, 6, 15, 18, 30, 0)
        .atZone(utc)
        .toInstant()
        .toEpochMilli()

    private fun utcMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute, 0)
            .atZone(utc)
            .toInstant()
            .toEpochMilli()

    @Test
    fun classifyHistoryBucket_respectsDayBoundariesAndInvalidTimestamps() {
        assertEquals(HistoryDateBucket.TODAY, classifyHistoryBucket(utcMillis(2026, 6, 15, 0, 0), nowMs, utc))
        assertEquals(HistoryDateBucket.TODAY, classifyHistoryBucket(utcMillis(2026, 6, 15, 18, 30), nowMs, utc))
        assertEquals(HistoryDateBucket.TODAY, classifyHistoryBucket(utcMillis(2026, 6, 15, 23, 59), nowMs, utc))

        assertEquals(HistoryDateBucket.YESTERDAY, classifyHistoryBucket(utcMillis(2026, 6, 14, 23, 59), nowMs, utc))
        assertEquals(HistoryDateBucket.YESTERDAY, classifyHistoryBucket(utcMillis(2026, 6, 14, 0, 0), nowMs, utc))

        assertEquals(HistoryDateBucket.EARLIER, classifyHistoryBucket(utcMillis(2026, 6, 13, 23, 59), nowMs, utc))
        assertEquals(HistoryDateBucket.EARLIER, classifyHistoryBucket(utcMillis(2025, 12, 31, 12, 0), nowMs, utc))

        assertEquals(HistoryDateBucket.EARLIER, classifyHistoryBucket(0L, nowMs, utc))
        assertEquals(HistoryDateBucket.EARLIER, classifyHistoryBucket(-100L, nowMs, utc))
    }

    @Test
    fun groupByHistoryBucket_ordersBucketsOmitsEmptyAndPreservesOrder() {
        val entries = listOf(
            BrowserHistoryEntry(url = "https://today-1.test", title = "T1", host = "today-1.test", visitedAtMs = utcMillis(2026, 6, 15, 17, 0)),
            BrowserHistoryEntry(url = "https://today-2.test", title = "T2", host = "today-2.test", visitedAtMs = utcMillis(2026, 6, 15, 9, 15)),
            BrowserHistoryEntry(url = "https://earlier.test", title = "E1", host = "earlier.test", visitedAtMs = utcMillis(2026, 6, 10, 8, 0)),
        )

        val groups = groupByHistoryBucket(entries, timestampOf = { it.visitedAtMs }, nowMs = nowMs, zoneId = utc)

        assertEquals(listOf(HistoryDateBucket.TODAY, HistoryDateBucket.EARLIER), groups.map { it.bucket })
        assertEquals(listOf("T1", "T2"), groups[0].items.map { it.title })
        assertEquals(listOf("E1"), groups[1].items.map { it.title })
    }

    @Test
    fun formatHistoryItemTime_formatsRelativeBuckets() {
        assertEquals("09:05", formatHistoryItemTime(utcMillis(2026, 6, 15, 9, 5), nowMs, utc))
        assertEquals("22:40", formatHistoryItemTime(utcMillis(2026, 6, 14, 22, 40), nowMs, utc))
        assertEquals("06-10", formatHistoryItemTime(utcMillis(2026, 6, 10, 14, 15), nowMs, utc))
        assertNull(formatHistoryItemTime(0L, nowMs, utc))
    }

    @Test
    fun formatResolutionLabel_handlesLandscapePortraitUltrawideAndUnknown() {
        assertEquals("4K", formatResolutionLabel(3840, 2160))
        assertEquals("4K", formatResolutionLabel(3840, 1600))
        assertEquals("1440p", formatResolutionLabel(2560, 1440))
        assertEquals("1080p", formatResolutionLabel(2560, 1080))
        assertEquals("1080p", formatResolutionLabel(1920, 1080))
        assertEquals("1080p", formatResolutionLabel(1920, 800))
        assertEquals("1080p", formatResolutionLabel(1080, 1920))
        assertEquals("720p", formatResolutionLabel(1280, 720))
        assertEquals("720p", formatResolutionLabel(1280, 534))
        assertEquals("480p", formatResolutionLabel(640, 480))
        assertNull(formatResolutionLabel(0, 0))
    }

    @Test
    fun extractHistoryHost_stripsWwwAndFallsBackToUrl() {
        assertEquals("bilibili.com", extractHistoryHost("www.bilibili.com", "https://www.bilibili.com/video/1"))
        assertEquals("example.org", extractHistoryHost("", "https://www.example.org/watch?v=1"))
        assertEquals("", extractHistoryHost("", "not a valid url"))
    }
}
