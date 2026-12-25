package dev.trackerdice

import android.app.TimePickerDialog
import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

internal fun resolveManualTime(date: LocalDate, minute: Int, zone: ZoneId, later: Boolean): Long? {
    val local = LocalDateTime.of(date, LocalTime.of(minute / 60, minute % 60))
    val offsets = zone.rules.getValidOffsets(local)
    if (offsets.isEmpty()) return null
    return local.toInstant(if (later) offsets.last() else offsets.first()).toEpochMilli()
}

@Composable
internal fun ManualEntryDialog(
    connection: DiceConnection,
    day: LocalDate,
    zone: ZoneId,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val now = remember(day) { ZonedDateTime.now(zone) }
    val defaultEnd = if (day == now.toLocalDate()) now.hour * 60 + now.minute else 10 * 60
    var startMinute by rememberSaveable { mutableIntStateOf(if (day == now.toLocalDate()) (defaultEnd - 60).coerceAtLeast(0) else 9 * 60) }
    var endMinute by rememberSaveable { mutableIntStateOf(defaultEnd) }
    var endNextDay by rememberSaveable { mutableStateOf(false) }
    var startLater by rememberSaveable { mutableStateOf(false) }
    var endLater by rememberSaveable { mutableStateOf(false) }
    var selectedFace by rememberSaveable { mutableStateOf<Int?>(1) }
    var customName by rememberSaveable { mutableStateOf("") }
    var actionMenu by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val endDay = if (endNextDay) day.plusDays(1) else day
    val startLocal = LocalDateTime.of(day, LocalTime.of(startMinute / 60, startMinute % 60))
    val endLocal = LocalDateTime.of(endDay, LocalTime.of(endMinute / 60, endMinute % 60))
    val startOffsets = zone.rules.getValidOffsets(startLocal)
    val endOffsets = zone.rules.getValidOffsets(endLocal)
    val locale = LocalConfiguration.current.locales[0]
    val nameRequired = stringResource(R.string.report_name_required)
    val nonexistentTime = stringResource(R.string.report_nonexistent_time)
    val invalidTime = stringResource(R.string.report_invalid_time)
    val futureTime = stringResource(R.string.report_future_time)
    val saveFailed = stringResource(R.string.report_save_failed)
    val timeFormatter = DateTimeFormatter.ofPattern(
        if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a",
        locale,
    )

    fun pickTime(minute: Int, onSelected: (Int) -> Unit) {
        TimePickerDialog(
            context,
            { _, hour, minuteOfHour -> onSelected(hour * 60 + minuteOfHour) },
            minute / 60,
            minute % 60,
            android.text.format.DateFormat.is24HourFormat(context),
        ).show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.report_add_entry)) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.report_choose_action), style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.Box {
                    OutlinedButton(onClick = { actionMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        val face = selectedFace
                        Text(
                            if (face == null) {
                                stringResource(R.string.report_custom_action)
                            } else {
                                connection.faceNames[face]?.let { stringResource(R.string.face_with_name, face, it) }
                                    ?: stringResource(R.string.face_number, face)
                            },
                        )
                    }
                    DropdownMenu(expanded = actionMenu, onDismissRequest = { actionMenu = false }) {
                        for (face in 1 until OFF_FACE) {
                            val name = connection.faceNames[face]
                            DropdownMenuItem(
                                text = {
                                    Text(if (name == null) stringResource(R.string.face_number, face)
                                    else stringResource(R.string.face_with_name, face, name))
                                },
                                onClick = {
                                    selectedFace = face
                                    actionMenu = false
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.report_custom_action)) },
                            onClick = {
                                selectedFace = null
                                actionMenu = false
                            },
                        )
                    }
                }
                if (selectedFace == null) {
                    OutlinedTextField(
                        value = customName,
                        onValueChange = { customName = it },
                        label = { Text(stringResource(R.string.report_custom_action_name)) },
                        singleLine = true,
                    )
                }
                Text(stringResource(R.string.report_timezone, zone.id), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    pickTime(startMinute) { startMinute = it; startLater = false }
                }) {
                    Text(stringResource(R.string.report_start_time, startLocal.toLocalTime().format(timeFormatter)))
                }
                RepeatedTimeChoice(
                    offsets = startOffsets,
                    later = startLater,
                    onToggle = { startLater = !startLater },
                    label = R.string.report_start_occurrence,
                )
                OutlinedButton(onClick = {
                    pickTime(endMinute) { endMinute = it; endLater = false }
                }) {
                    Text(stringResource(R.string.report_end_time, endLocal.toLocalTime().format(timeFormatter)))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = endNextDay, onCheckedChange = { endNextDay = it; endLater = false })
                    Text(stringResource(R.string.report_end_next_day))
                }
                RepeatedTimeChoice(
                    offsets = endOffsets,
                    later = endLater,
                    onToggle = { endLater = !endLater },
                    label = R.string.report_end_occurrence,
                )
                Text(stringResource(R.string.report_overlap_note), style = MaterialTheme.typography.bodySmall)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val start = resolveManualTime(day, startMinute, zone, startLater)
                val end = resolveManualTime(endDay, endMinute, zone, endLater)
                when {
                    selectedFace == null && customName.isBlank() ->
                        error = nameRequired
                    start == null || end == null ->
                        error = nonexistentTime
                    end <= start ->
                        error = invalidTime
                    end > System.currentTimeMillis() ->
                        error = futureTime
                    else -> {
                        try {
                            connection.saveManualEntry(start, end, selectedFace, customName)
                            onSaved()
                        } catch (failure: SQLiteException) {
                            error = saveFailed
                        }
                    }
                }
            }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
internal fun RepeatedTimeChoice(offsets: List<ZoneOffset>, later: Boolean, onToggle: () -> Unit, label: Int) {
    if (offsets.size > 1) {
        val occurrence = if (later) R.string.report_second_occurrence else R.string.report_first_occurrence
        val offset = if (later) offsets.last() else offsets.first()
        TextButton(onClick = onToggle) {
            Text(stringResource(label, stringResource(occurrence, offset.id)))
        }
    }
}
