package dev.trackerdice

internal const val OFF_FACE = 12
internal const val NO_FACE = 0

internal data class ReportAction(val face: Int?, val name: String?)

/** A custom action is stored as an event with a name but no face. */
internal val DiceEvent.action: ReportAction
    get() = if (face == NO_FACE && faceName != null) ReportAction(null, faceName) else ReportAction(face, faceName)

internal data class ManualReportEntry(
    val id: Long,
    val startMillis: Long,
    val endMillis: Long,
    val action: ReportAction,
    val priority: Long = id,
)

internal data class ReportSegment(
    val startMillis: Long,
    val endMillis: Long,
    val action: ReportAction,
    val manualEntryId: Long?,
    val eventSequence: Long? = null,
)

internal data class EditableReportBlock(
    val startMillis: Long,
    val endMillis: Long,
    val action: ReportAction,
    val previous: ReportAction,
    val next: ReportAction,
    val ongoing: Boolean,
)

internal fun roundedReportMinutes(millis: Long): Long =
    millis / 60_000 + if (millis % 60_000 >= 30_000) 1 else 0

internal fun reportHundredthsOfHour(millis: Long): Long =
    (roundedReportMinutes(millis) * 100 + 30) / 60

internal fun reportActionTotals(segments: List<ReportSegment>): Map<ReportAction, Long> =
    segments.groupBy { it.action }
        .mapValues { (_, entries) -> entries.sumOf { it.endMillis - it.startMillis } }
        .filterValues { roundedReportMinutes(it) >= 5 }

internal fun buildDayReport(
    events: List<DiceEvent>,
    manualEntries: List<ManualReportEntry>,
    dayStartMillis: Long,
    dayEndMillis: Long,
    nowMillis: Long,
): List<ReportSegment> =
    buildReportTimeline(events, manualEntries, dayStartMillis, dayEndMillis, nowMillis)
        .filter { it.action.face != OFF_FACE && it.action.face != NO_FACE }

internal fun buildReportTimeline(
    events: List<DiceEvent>,
    manualEntries: List<ManualReportEntry>,
    dayStartMillis: Long,
    dayEndMillis: Long,
    nowMillis: Long,
): List<ReportSegment> {
    val end = minOf(dayEndMillis, nowMillis)
    if (end <= dayStartMillis) return emptyList()

    val sortedEvents = events.filter { it.timestampMillis < end }
        .sortedWith(compareBy(DiceEvent::timestampMillis, DiceEvent::sequence))
    val applicableEntries = manualEntries.filter { it.startMillis < end && it.endMillis > dayStartMillis }
        .sortedWith(compareByDescending(ManualReportEntry::priority).thenByDescending { it.id })
    val boundaries = sortedSetOf(dayStartMillis, end)
    sortedEvents.forEach {
        if (it.timestampMillis > dayStartMillis) boundaries.add(it.timestampMillis)
    }
    applicableEntries.forEach {
        boundaries.add(it.startMillis.coerceIn(dayStartMillis, end))
        boundaries.add(it.endMillis.coerceIn(dayStartMillis, end))
    }

    val segments = mutableListOf<ReportSegment>()
    var eventIndex = 0
    var currentEvent: DiceEvent? = null
    boundaries.zipWithNext().forEach { (start, finish) ->
        while (eventIndex < sortedEvents.size && sortedEvents[eventIndex].timestampMillis <= start) {
            currentEvent = sortedEvents[eventIndex++]
        }
        val manual = applicableEntries.firstOrNull { it.startMillis <= start && it.endMillis > start }
        val action = manual?.action ?: currentEvent?.action ?: ReportAction(NO_FACE, null)
        val previous = segments.lastOrNull()
        if (previous != null && previous.endMillis == start &&
            previous.action == action && previous.manualEntryId == manual?.id
        ) {
            segments[segments.lastIndex] = previous.copy(endMillis = finish)
        } else {
            segments += ReportSegment(start, finish, action, manual?.id, if (manual == null) currentEvent?.sequence else null)
        }
    }
    return segments
}
