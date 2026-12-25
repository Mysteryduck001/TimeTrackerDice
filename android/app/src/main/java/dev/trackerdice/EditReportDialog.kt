package dev.trackerdice

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun EditReportDialog(
    connection: DiceConnection,
    segment: ReportSegment,
    zone: ZoneId,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val revision = remember(segment) { connection.reportRevision }
    var block by remember(segment) { mutableStateOf<EditableReportBlock?>(null) }
    var failed by remember(segment) { mutableStateOf(false) }
    LaunchedEffect(segment) {
        try {
            block = withContext(Dispatchers.IO) { connection.editableBlock(segment, System.currentTimeMillis()) }
        } catch (error: SQLiteException) {
            failed = true
        }
    }
    val loaded = block
    if (loaded == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.report_edit_entry)) },
            text = {
                if (failed) Text(stringResource(R.string.report_edit_load_failed))
                else CircularProgressIndicator()
            },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
        )
    } else {
        EditReportFields(connection, segment, loaded, revision, zone, onDismiss, onSaved)
    }
}

@Composable
private fun EditReportFields(
    connection: DiceConnection,
    segment: ReportSegment,
    block: EditableReportBlock,
    revision: Int,
    zone: ZoneId,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val initialStart = remember(block, zone) { Instant.ofEpochMilli(block.startMillis).atZone(zone) }
    val initialEnd = remember(block, zone) { Instant.ofEpochMilli(block.endMillis).atZone(zone) }
    var startDate by rememberSaveable { mutableStateOf(initialStart.toLocalDate().toString()) }
    var endDate by rememberSaveable { mutableStateOf(initialEnd.toLocalDate().toString()) }
    var startMinute by rememberSaveable { mutableIntStateOf(initialStart.hour * 60 + initialStart.minute) }
    var endMinute by rememberSaveable { mutableIntStateOf(initialEnd.hour * 60 + initialEnd.minute) }
    var startChanged by rememberSaveable { mutableStateOf(false) }
    var endChanged by rememberSaveable { mutableStateOf(false) }
    var startLater by rememberSaveable {
        mutableStateOf(zone.rules.getValidOffsets(initialStart.toLocalDateTime()).lastOrNull() == initialStart.offset)
    }
    var endLater by rememberSaveable {
        mutableStateOf(zone.rules.getValidOffsets(initialEnd.toLocalDateTime()).lastOrNull() == initialEnd.offset)
    }
    var selectedFace by rememberSaveable { mutableStateOf(block.action.face) }
    var customName by rememberSaveable { mutableStateOf(if (block.action.face == null) block.action.name.orEmpty() else "") }
    var menuOpen by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val locale = LocalConfiguration.current.locales[0]
    val dateFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    val timeFormatter = DateTimeFormatter.ofPattern(
        if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a",
        locale,
    )
    val startLocal = LocalDateTime.of(LocalDate.parse(startDate), LocalTime.of(startMinute / 60, startMinute % 60))
    val endLocal = LocalDateTime.of(LocalDate.parse(endDate), LocalTime.of(endMinute / 60, endMinute % 60))
    val nameRequired = stringResource(R.string.report_name_required)
    val nonexistentTime = stringResource(R.string.report_nonexistent_time)
    val invalidTime = stringResource(R.string.report_invalid_time)
    val futureTime = stringResource(R.string.report_future_time)
    val saveFailed = stringResource(R.string.report_save_failed)
    val changedReport = stringResource(R.string.report_edit_changed)

    fun pickDate(date: LocalDate, onSelected: (LocalDate) -> Unit) {
        DatePickerDialog(context, { _, year, month, day ->
            onSelected(LocalDate.of(year, month + 1, day))
        }, date.year, date.monthValue - 1, date.dayOfMonth).show()
    }
    fun pickTime(minute: Int, onSelected: (Int) -> Unit) {
        TimePickerDialog(context, { _, hour, minuteOfHour -> onSelected(hour * 60 + minuteOfHour) },
            minute / 60, minute % 60, android.text.format.DateFormat.is24HourFormat(context)).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.report_edit_entry)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.report_choose_action), style = MaterialTheme.typography.labelLarge)
                Box {
                    OutlinedButton(onClick = { menuOpen = true }, modifier = Modifier.fillMaxWidth()) {
                        val face = selectedFace
                        Text(if (face == null) stringResource(R.string.report_custom_action)
                        else connection.faceNames[face]?.let { stringResource(R.string.face_with_name, face, it) }
                            ?: stringResource(R.string.face_number, face))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        for (face in 1..OFF_FACE) {
                            val name = connection.faceNames[face]
                            DropdownMenuItem(
                                text = {
                                    Text(if (name == null) stringResource(R.string.face_number, face)
                                    else stringResource(R.string.face_with_name, face, name))
                                },
                                onClick = { selectedFace = face; menuOpen = false },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.report_custom_action)) },
                            onClick = { selectedFace = null; menuOpen = false },
                        )
                    }
                }
                if (selectedFace == null) {
                    OutlinedTextField(
                        value = customName, onValueChange = { customName = it },
                        label = { Text(stringResource(R.string.report_custom_action_name)) }, singleLine = true,
                    )
                }
                Text(stringResource(R.string.report_timezone, zone.id), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    pickDate(startLocal.toLocalDate()) { startDate = it.toString(); startChanged = true; startLater = false }
                }) { Text(stringResource(R.string.report_start_date, startLocal.toLocalDate().format(dateFormatter))) }
                OutlinedButton(onClick = {
                    pickTime(startMinute) { startMinute = it; startChanged = true; startLater = false }
                }) { Text(stringResource(R.string.report_start_time, startLocal.toLocalTime().format(timeFormatter))) }
                RepeatedTimeChoice(zone.rules.getValidOffsets(startLocal), startLater, {
                    startLater = !startLater; startChanged = true
                }, R.string.report_start_occurrence)
                OutlinedButton(onClick = {
                    pickDate(endLocal.toLocalDate()) { endDate = it.toString(); endChanged = true; endLater = false }
                }) { Text(stringResource(R.string.report_end_date, endLocal.toLocalDate().format(dateFormatter))) }
                OutlinedButton(onClick = {
                    pickTime(endMinute) { endMinute = it; endChanged = true; endLater = false }
                }) { Text(stringResource(R.string.report_end_time, endLocal.toLocalTime().format(timeFormatter))) }
                RepeatedTimeChoice(zone.rules.getValidOffsets(endLocal), endLater, {
                    endLater = !endLater; endChanged = true
                }, R.string.report_end_occurrence)
                if (block.ongoing) {
                    Text(stringResource(R.string.report_edit_ongoing), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.report_edit_warning), style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val now = System.currentTimeMillis()
                val start = if (startChanged) resolveManualTime(LocalDate.parse(startDate), startMinute, zone, startLater)
                else block.startMillis
                val keepOngoing = block.ongoing && !endChanged
                val end = if (keepOngoing) now else if (endChanged) {
                    resolveManualTime(LocalDate.parse(endDate), endMinute, zone, endLater)
                } else block.endMillis
                val action = if (selectedFace == null) ReportAction(null, customName.trim())
                else if (selectedFace == block.action.face) block.action
                else ReportAction(selectedFace, connection.faceNames[selectedFace])
                when {
                    selectedFace == null && customName.isBlank() -> error = nameRequired
                    start == null || end == null -> error = nonexistentTime
                    end <= start -> error = invalidTime
                    end > now -> error = futureTime
                    connection.reportRevision != revision -> error = changedReport
                    start == block.startMillis && (keepOngoing || end == block.endMillis) && action == block.action -> onDismiss()
                    else -> try {
                        connection.editRecordedBlock(segment, block, start, end, action, keepOngoing, now, revision)
                        onSaved()
                    } catch (failure: SQLiteException) {
                        error = saveFailed
                    }
                }
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
