package dev.trackerdice

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DayReportTest {
    @Test
    fun roundsMinutesBeforeConvertingToDecimalHours() {
        assertEquals(75L, reportHundredthsOfHour(45 * 60_000L))
        assertEquals(2L, reportHundredthsOfHour(89_999))
        assertEquals(3L, reportHundredthsOfHour(90_000))
        assertEquals(100L, reportHundredthsOfHour(59 * 60_000L + 30_000))
        assertEquals(0L, reportHundredthsOfHour(29_999))
    }

    @Test
    fun filtersDailyActionTotalsAfterCombiningAndRoundingSegments() {
        val short = ReportAction(1, "Short")
        val boundary = ReportAction(2, "Boundary")
        val custom = ReportAction(null, "Custom")
        val segments = listOf(
            ReportSegment(0, 269_999, short, null),
            ReportSegment(0, 135_000, boundary, null),
            ReportSegment(200_000, 335_000, boundary, null),
            ReportSegment(0, 300_000, custom, 1),
        )

        assertEquals(mapOf(boundary to 270_000L, custom to 300_000L), reportActionTotals(segments))
        assertEquals(4, segments.size)
    }

    @Test
    fun keepsRecordedEventIdentityWhenManualEntriesSplitAnAction() {
        val events = listOf(
            DiceEvent(1, 1, 50),
            DiceEvent(2, 2, 110),
            DiceEvent(3, 2, 130),
            DiceEvent(4, OFF_FACE, 190),
        )
        val manual = listOf(ManualReportEntry(1, 120, 140, ReportAction(null, "Manual")))
        assertEquals(
            listOf(
                ReportSegment(100, 110, ReportAction(1, null), null, 1),
                ReportSegment(110, 120, ReportAction(2, null), null, 2),
                ReportSegment(120, 140, ReportAction(null, "Manual"), 1),
                ReportSegment(140, 190, ReportAction(2, null), null, 3),
            ),
            buildDayReport(events, manual, 100, 200, 200),
        )
    }

    @Test
    fun carriesThePreviousFaceIntoTheDayAndOmitsOffTime() {
        val events = listOf(
            DiceEvent(1, 2, 50, "Work"),
            DiceEvent(2, 12, 150),
            DiceEvent(3, 1, 180, "Other"),
            DiceEvent(4, 12, 250),
        )

        assertEquals(
            listOf(
                ReportSegment(100, 150, ReportAction(2, "Work"), null, 1),
                ReportSegment(180, 200, ReportAction(1, "Other"), null, 3),
            ),
            buildDayReport(events, emptyList(), 100, 200, 300),
        )
    }

    @Test
    fun manualEntriesReplaceOnlyTheirIntervalAndTheNewestOverlapWins() {
        val events = listOf(DiceEvent(1, 3, 50), DiceEvent(2, 12, 140), DiceEvent(3, 4, 170))
        val entries = listOf(
            ManualReportEntry(1, 120, 180, ReportAction(null, "Meeting")),
            ManualReportEntry(2, 150, 160, ReportAction(5, "Project")),
        )

        assertEquals(
            listOf(
                ReportSegment(100, 120, ReportAction(3, null), null, 1),
                ReportSegment(120, 150, ReportAction(null, "Meeting"), 1),
                ReportSegment(150, 160, ReportAction(5, "Project"), 2),
                ReportSegment(160, 180, ReportAction(null, "Meeting"), 1),
                ReportSegment(180, 200, ReportAction(4, null), null, 3),
            ),
            buildDayReport(events, entries, 100, 200, 300),
        )
        assertEquals(
            listOf(
                ReportSegment(100, 140, ReportAction(3, null), null, 1),
                ReportSegment(170, 200, ReportAction(4, null), null, 3),
            ),
            buildDayReport(events, emptyList(), 100, 200, 300),
        )
    }

    @Test
    fun ignoresUnknownAndFutureTimeAndUsesLatestEventForATimestampTie() {
        val events = listOf(DiceEvent(1, 2, 120), DiceEvent(2, 4, 120), DiceEvent(3, 5, 180))
        val manual = listOf(ManualReportEntry(1, 90, 110, ReportAction(null, "Early")))
        assertEquals(
            listOf(
                ReportSegment(100, 110, ReportAction(null, "Early"), 1),
                ReportSegment(120, 150, ReportAction(4, null), null, 2),
            ),
            buildDayReport(events, manual, 100, 200, 150),
        )
        assertTrue(buildDayReport(events, manual, 100, 200, 100).isEmpty())
    }

    @Test
    fun clipsAnOvernightActionAtDaylightSavingDayBoundaries() {
        val zone = ZoneId.of("Europe/Brussels")
        val day = LocalDate.of(2026, 3, 29)
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val event = DiceEvent(1, 1, start - 60_000)

        assertEquals(23 * 60 * 60 * 1_000L, end - start)
        assertEquals(
            listOf(ReportSegment(start, end, ReportAction(1, null), null, 1)),
            buildDayReport(listOf(event), emptyList(), start, end, end + 1),
        )
    }

    @Test
    fun manualTimesRejectClockGapsAndDistinguishRepeatedHours() {
        val zone = ZoneId.of("Europe/Brussels")
        val twoThirty = 2 * 60 + 30
        assertNull(resolveManualTime(LocalDate.of(2026, 3, 29), twoThirty, zone, false))
        val autumn = LocalDate.of(2026, 10, 25)
        val first = requireNotNull(resolveManualTime(autumn, twoThirty, zone, false))
        val second = requireNotNull(resolveManualTime(autumn, twoThirty, zone, true))
        assertEquals(3_600_000L, second - first)
    }
}
