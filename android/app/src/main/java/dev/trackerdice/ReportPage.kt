package dev.trackerdice

import android.app.DatePickerDialog
import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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
import kotlin.math.ceil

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
                    ReportList(currentSegments, zone, onDelete = { segment ->
                        deletingId = segment.manualEntryId
                        deletingRecordedSequence = segment.eventSequence
                    })
                } else {
                    key(day) {
                        ReportCalendar(currentSegments, dayStart, dayEnd, now, zone, onEdit = { editingSegment = it })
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
private fun ReportList(segments: List<ReportSegment>, zone: ZoneId, onDelete: (ReportSegment) -> Unit) {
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
                Text(
                    stringResource(
                        R.string.report_action_total,
                        reportActionName(context, action),
                        formatReportDuration(context, duration),
                    ),
                )
            }
            if (totals.size < segments.map { it.action }.distinct().size) {
                Text(stringResource(R.string.report_short_actions_note), style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
            Text(stringResource(R.string.report_entries_heading), style = MaterialTheme.typography.titleMedium)
            segments.forEach { segment ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(reportActionName(context, segment.action), style = MaterialTheme.typography.titleSmall)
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

@Composable
private fun ReportCalendar(
    segments: List<ReportSegment>,
    dayStart: Long,
    dayEnd: Long,
    now: Long,
    zone: ZoneId,
    onEdit: (ReportSegment) -> Unit,
) {
    val context = LocalContext.current
    val hourHeight = 120.dp
    val hourMillis = 3_600_000L
    val hours = (dayEnd - dayStart).toDouble() / hourMillis
    val initialTime = segments.firstOrNull()?.startMillis ?: if (now in dayStart until dayEnd) now else dayStart + 8 * hourMillis
    val initialOffset = ((initialTime - dayStart).toDouble() / hourMillis - 1.0).coerceAtLeast(0.0)
    val initialPixels = with(LocalDensity.current) { (hourHeight * initialOffset.toFloat()).roundToPx() }
    val scroll = rememberScrollState(initial = initialPixels)
    val colors = listOf(
        Color(0xFF245B80), Color(0xFF5C4E8C), Color(0xFF006B5F),
        Color(0xFF85532F), Color(0xFF8A3C59), Color(0xFF376334),
    )
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll)) {
        if (segments.isEmpty()) {
            Text(stringResource(R.string.report_no_actions), modifier = Modifier.padding(bottom = 8.dp))
        }
        Box(modifier = Modifier.fillMaxWidth().height(hourHeight * hours.toFloat() + 24.dp)) {
            for (hour in 0..ceil(hours).toInt()) {
                val millis = minOf(dayStart + hour * hourMillis, dayEnd)
                val y = hourHeight * ((millis - dayStart).toDouble() / hourMillis).toFloat()
                Text(
                    formatReportTime(context, millis, zone),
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
                val colorIndex = ((segment.action.face ?: segment.action.name.hashCode()) and Int.MAX_VALUE) % colors.size
                Box(
                    modifier = Modifier
                        .padding(start = 82.dp, end = 4.dp)
                        .offset(y = y)
                        .fillMaxWidth()
                        .height(maxOf(height, 2.dp))
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors[colorIndex])
                        .clickable { onEdit(segment) }
                        .semantics { contentDescription = "${reportActionName(context, segment.action)}: $description" },
                ) {
                    if (height >= 20.dp) {
                        Column(modifier = Modifier.padding(horizontal = 6.dp)) {
                            Text(
                                reportActionName(context, segment.action),
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (height >= 40.dp) {
                                Text(
                                    description,
                                    color = Color.White,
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
