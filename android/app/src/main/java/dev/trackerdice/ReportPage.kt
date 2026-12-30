package dev.trackerdice

import android.app.DatePickerDialog
import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun ReportPage(connection: DiceConnection, onBack: () -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    var dateText by rememberSaveable { mutableStateOf(LocalDate.now(zone).toString()) }
    val day = LocalDate.parse(dateText)
    val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    var showList by rememberSaveable { mutableStateOf(false) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<Long?>(null) }
    var deletingRecordedSequence by rememberSaveable { mutableStateOf<Long?>(null) }
    var editingSegment by remember { mutableStateOf<ReportSegment?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableLongStateOf(0L) }
    val hourHeight = rememberSaveable { mutableFloatStateOf(NOT_ZOOMED) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var segments by remember(day) { mutableStateOf<List<ReportSegment>?>(null) }
    var loadError by remember(day) { mutableStateOf(false) }
    val revision = connection.reportRevision
    val selectDateDescription = stringResource(R.string.report_select_date)
    val deleteFailed = stringResource(R.string.report_delete_failed)
    val locale = LocalConfiguration.current.locales[0]
    val formattedDay = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = System.currentTimeMillis()
        }
    }
    LaunchedEffect(day, revision, now, retry) {
        try {
            val data = withContext(Dispatchers.IO) { connection.reportData(dayStart, dayEnd) }
            segments = buildDayReport(data.first, data.second, dayStart, dayEnd, now)
            loadError = false
        } catch (error: SQLiteException) {
            segments = null
            loadError = true
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp).padding(top = 36.dp, bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back_24), contentDescription = stringResource(R.string.back))
            }
            Text(
                stringResource(R.string.report),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            IconButton(onClick = { showList = !showList }) {
                Icon(
                    painterResource(if (showList) R.drawable.ic_calendar_24 else R.drawable.ic_list_24),
                    contentDescription = stringResource(if (showList) R.string.report_show_calendar else R.string.report_show_list),
                )
            }
            IconButton(onClick = { showAdd = true }) {
                Icon(painterResource(R.drawable.ic_add_24), contentDescription = stringResource(R.string.report_add_entry))
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { dateText = day.minusDays(1).toString() }) {
                Icon(painterResource(R.drawable.ic_arrow_back_24), contentDescription = stringResource(R.string.report_previous_day))
            }
            TextButton(
                modifier = Modifier.weight(1f).semantics { contentDescription = "$selectDateDescription: $formattedDay" },
                onClick = {
                    DatePickerDialog(context, { _, year, month, dayOfMonth ->
                        dateText = LocalDate.of(year, month + 1, dayOfMonth).toString()
                    }, day.year, day.monthValue - 1, day.dayOfMonth).show()
                },
            ) {
                Text(formattedDay, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { dateText = day.plusDays(1).toString() }) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back_24),
                    contentDescription = stringResource(R.string.report_next_day),
                    modifier = Modifier.rotate(180f),
                )
            }
        }
        actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val currentSegments = segments
        when {
            loadError -> {
                Text(stringResource(R.string.report_load_failed), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { retry++ }) { Text(stringResource(R.string.report_retry)) }
            }
            currentSegments == null -> CircularProgressIndicator(modifier = Modifier.padding(16.dp))
            else -> {
                val total = currentSegments.sumOf { it.endMillis - it.startMillis }
                Text(
                    stringResource(R.string.report_total, formatReportDuration(context, total)),
                    modifier = Modifier.padding(vertical = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (showList) {
                    ReportList(currentSegments, connection.faceColors, zone, onDelete = { segment ->
                        deletingId = segment.manualEntryId
                        deletingRecordedSequence = segment.eventSequence
                    })
                } else {
                    if (currentSegments.isEmpty()) {
                        Text(stringResource(R.string.report_no_actions), modifier = Modifier.padding(bottom = 8.dp))
                    }
                    key(day) {
                        ReportCalendar(
                            currentSegments,
                            connection.faceColors,
                            dayStart,
                            dayEnd,
                            zone,
                            hourHeight,
                            onEdit = { editingSegment = it },
                        )
                    }
                }
            }
        }
    }
    if (showAdd) {
        ManualEntryDialog(
            connection = connection,
            day = day,
            zone = zone,
            onDismiss = { showAdd = false },
            onSaved = {
                actionError = null
                now = System.currentTimeMillis()
                showAdd = false
            },
        )
    }
    editingSegment?.let { segment ->
        EditReportDialog(
            connection = connection,
            segment = segment,
            zone = zone,
            onDismiss = { editingSegment = null },
            onSaved = {
                actionError = null
                now = System.currentTimeMillis()
                editingSegment = null
            },
        )
    }
    if (deletingId != null || deletingRecordedSequence != null) {
        val isManual = deletingId != null
        AlertDialog(
            onDismissRequest = {
                deletingId = null
                deletingRecordedSequence = null
            },
            title = { Text(stringResource(if (isManual) R.string.report_delete_entry else R.string.report_delete_recorded)) },
            text = { Text(stringResource(if (isManual) R.string.report_delete_confirmation else R.string.report_delete_recorded_confirmation)) },
            confirmButton = {
                Button(onClick = {
                    try {
                        if (isManual) {
                            connection.deleteManualEntry(requireNotNull(deletingId))
                        } else {
                            connection.deleteRecordedAction(requireNotNull(deletingRecordedSequence))
                        }
                        actionError = null
                        deletingId = null
                        deletingRecordedSequence = null
                    } catch (error: SQLiteException) {
                        actionError = deleteFailed
                        deletingId = null
                        deletingRecordedSequence = null
                    }
                }) { Text(stringResource(R.string.report_delete)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    deletingId = null
                    deletingRecordedSequence = null
                }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

internal fun reportActionName(context: Context, action: ReportAction): String =
    action.name ?: context.getString(R.string.face_number, requireNotNull(action.face))

internal fun formatReportDuration(context: Context, millis: Long): String {
    val hundredths = reportHundredthsOfHour(millis)
    return context.getString(R.string.report_duration_decimal_hours, hundredths / 100, hundredths % 100)
}

private fun formatReportTime(context: Context, millis: Long, zone: ZoneId): String {
    val zoned = Instant.ofEpochMilli(millis).atZone(zone)
    val time = android.text.format.DateFormat.getTimeFormat(context).format(Date(millis))
    return if (zone.rules.getValidOffsets(zoned.toLocalDateTime()).size > 1) "$time ${zoned.offset.id}" else time
}

@Composable
private fun ReportList(
    segments: List<ReportSegment>,
    faceColors: Map<Int, Int>,
    zone: ZoneId,
    onDelete: (ReportSegment) -> Unit,
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (segments.isEmpty()) {
            Text(stringResource(R.string.report_no_actions))
        } else {
            Text(stringResource(R.string.report_totals_heading), style = MaterialTheme.typography.titleMedium)
            val totals = reportActionTotals(segments)
            totals.forEach { (action, duration) ->
                val name = reportActionName(context, action)
                val hours = formatReportDuration(context, duration)
                val description = stringResource(R.string.report_action_total, name, hours)
                Row(
                    modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(name, modifier = Modifier.weight(1f), color = actionTextColor(faceColors, action))
                    Text(hours)
                }
            }
            if (totals.size < segments.map { it.action }.distinct().size) {
                Text(stringResource(R.string.report_short_actions_note), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            Text(stringResource(R.string.report_entries_heading), style = MaterialTheme.typography.titleMedium)
            segments.forEach { segment ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            reportActionName(context, segment.action),
                            color = actionTextColor(faceColors, segment.action),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            stringResource(
                                R.string.report_time_range,
                                formatReportTime(context, segment.startMillis, zone),
                                formatReportTime(context, segment.endMillis, zone),
                                formatReportDuration(context, segment.endMillis - segment.startMillis),
                            ),
                        )
                        if (segment.manualEntryId != null) {
                            Text(stringResource(R.string.report_manual_label), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    IconButton(onClick = { onDelete(segment) }) {
                        Icon(
                            painterResource(R.drawable.ic_delete_24),
                            contentDescription = if (segment.manualEntryId != null) {
                                stringResource(R.string.report_delete_entry)
                            } else {
                                stringResource(
                                    R.string.report_delete_recorded_description,
                                    reportActionName(context, segment.action),
                                    formatReportTime(context, segment.startMillis, zone),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

private const val NOT_ZOOMED = 0f
private const val WORKDAY_START_HOUR = 8
private const val WORKDAY_END_HOUR = 17
private const val MIN_HOUR_HEIGHT = 24f
private const val MAX_HOUR_HEIGHT = 960f

// The finest step that still leaves room between the time labels.
internal fun reportGridStepMinutes(hourHeight: Float): Int =
    intArrayOf(5, 10, 15, 30, 60).firstOrNull { it * hourHeight / 60 >= 40 } ?: 120

private data class PinchScroll(val hourHeight: Float, val position: Float)

private suspend fun PointerInputScope.detectPinch(onPinch: (previousY: Float, y: Float, zoom: Float) -> Unit) {
    awaitEachGesture {
        var pinching = false
        do {
            // The initial pass runs before scrolling and tapping, so a pinch can claim the gesture.
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.count { it.pressed } >= 2) pinching = true
            if (pinching) {
                if (event.changes.count { it.pressed && it.previousPressed } >= 2) {
                    onPinch(
                        event.calculateCentroid(useCurrent = false).y,
                        event.calculateCentroid(useCurrent = true).y,
                        event.calculateZoom(),
                    )
                }
                event.changes.forEach { it.consume() }
            }
        } while (event.changes.any { it.pressed })
    }
}

@Composable
private fun ReportCalendar(
    segments: List<ReportSegment>,
    faceColors: Map<Int, Int>,
    dayStart: Long,
    dayEnd: Long,
    zone: ZoneId,
    hourHeightState: MutableFloatState,
    onEdit: (ReportSegment) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val context = LocalContext.current
    // Leaves room for the last time label. Remembered so the grid stays put while this day is shown.
    val workdayHourHeight = remember {
        ((maxHeight - 16.dp) / (WORKDAY_END_HOUR - WORKDAY_START_HOUR)).value
            .coerceIn(MIN_HOUR_HEIGHT, MAX_HOUR_HEIGHT)
    }
    fun currentHourHeight() = hourHeightState.floatValue.takeUnless { it == NOT_ZOOMED } ?: workdayHourHeight
    val zoomedHourHeight = currentHourHeight()
    val hourHeight = zoomedHourHeight.dp
    val hourMillis = 3_600_000L
    val hours = (dayEnd - dayStart).toDouble() / hourMillis
    val workdayStart = Instant.ofEpochMilli(dayStart).atZone(zone).withHour(WORKDAY_START_HOUR).toInstant().toEpochMilli()
    val initialPixels = with(LocalDensity.current) {
        (hourHeight * ((workdayStart - dayStart).toDouble() / hourMillis).toFloat()).roundToPx()
    }
    val scroll = rememberScrollState(initial = initialPixels)
    var pinchScroll by remember { mutableStateOf<PinchScroll?>(null) }
    val stepMillis = reportGridStepMinutes(zoomedHourHeight) * 60_000L
    val gridLines = remember(context, dayStart, dayEnd, zone, stepMillis) {
        ((dayStart until dayEnd step stepMillis) + dayEnd).map { it to formatReportTime(context, it, zone) }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectPinch { previousY, y, zoom ->
                    val oldHeight = currentHourHeight()
                    val newHeight = (oldHeight * zoom).coerceIn(MIN_HOUR_HEIGHT, MAX_HOUR_HEIGHT)
                    val position = pinchScroll?.position ?: scroll.value.toFloat()
                    // Keep the time between the fingers underneath them.
                    val newPosition = (position + previousY) * (newHeight / oldHeight) - y
                    hourHeightState.floatValue = newHeight
                    pinchScroll = PinchScroll(newHeight, newPosition.coerceAtLeast(0f))
                }
            }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                // Scroll only once the new height is measured; before that the scroll range is too small.
                pinchScroll?.takeIf { it.hourHeight == zoomedHourHeight }?.let {
                    Snapshot.withoutReadObservation { scroll.dispatchRawDelta(it.position - scroll.value) }
                    pinchScroll = null
                }
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }
            .verticalScroll(scroll),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(hourHeight * hours.toFloat() + 24.dp)) {
            gridLines.forEach { (millis, label) ->
                val y = hourHeight * ((millis - dayStart).toDouble() / hourMillis).toFloat()
                Text(
                    label,
                    modifier = Modifier.offset(y = y).width(78.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
                HorizontalDivider(modifier = Modifier.padding(start = 80.dp).offset(y = y))
            }
            segments.forEach { segment ->
                val y = hourHeight * ((segment.startMillis - dayStart).toDouble() / hourMillis).toFloat()
                val height = hourHeight * ((segment.endMillis - segment.startMillis).toDouble() / hourMillis).toFloat()
                val description = stringResource(
                    R.string.report_time_range,
                    formatReportTime(context, segment.startMillis, zone),
                    formatReportTime(context, segment.endMillis, zone),
                    formatReportDuration(context, segment.endMillis - segment.startMillis),
                )
                val color = actionColor(faceColors, segment.action)
                val textColor = contentColorOn(color)
                Box(
                    modifier = Modifier
                        .padding(start = 82.dp, end = 4.dp)
                        .offset(y = y)
                        .fillMaxWidth()
                        .height(maxOf(height, 2.dp))
                        .clip(RoundedCornerShape(4.dp))
                        .background(color)
                        .clickable { onEdit(segment) }
                        .semantics { contentDescription = "${reportActionName(context, segment.action)}: $description" },
                ) {
                    if (height >= 20.dp) {
                        Column(modifier = Modifier.padding(horizontal = 6.dp)) {
                            Text(
                                reportActionName(context, segment.action),
                                color = textColor,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (height >= 40.dp) {
                                Text(
                                    description,
                                    color = textColor,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
