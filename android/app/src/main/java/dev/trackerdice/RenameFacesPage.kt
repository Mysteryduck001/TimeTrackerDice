package dev.trackerdice

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val rotationSaver = listSaver<Rotation, Double>(
    save = { listOf(it.w, it.x, it.y, it.z) },
    restore = { Rotation(it[0], it[1], it[2], it[3]).normalized() },
)

@Composable
internal fun RenameFacesPage(connection: DiceConnection, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var orientation by rememberSaveable(stateSaver = rotationSaver) {
        mutableStateOf(Dodecahedron.makeFaceUpright(Rotation.identity, 1))
    }
    var animationJob by remember { mutableStateOf<Job?>(null) }
    var editingFace by rememberSaveable { mutableStateOf<Int?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var draftColor by rememberSaveable { mutableIntStateOf(0) }
    val face = Dodecahedron.frontFace(orientation)

    fun settleOnFace(number: Int) {
        animationJob?.cancel()
        val start = orientation
        val target = Dodecahedron.orientToFace(start, number)
        animationJob = scope.launch {
            animate(0f, 1f, animationSpec = tween(220)) { progress, _ ->
                orientation = start.interpolateTo(target, progress.toDouble())
            }
        }
    }

    fun editFace(number: Int) {
        draft = connection.faceNames[number].orEmpty()
        draftColor = actionColor(connection.faceColors, ReportAction(number, null)).toArgb()
        editingFace = number
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(
                    painterResource(R.drawable.ic_arrow_back_24),
                    contentDescription = stringResource(R.string.back),
                )
            }
            Text(stringResource(R.string.rename_faces), style = MaterialTheme.typography.headlineSmall)
        }
        Text(stringResource(R.string.rename_faces_hint))
        DieModel(
            orientation = orientation,
            face = face,
            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).aspectRatio(1f),
            onEdit = { editFace(face) },
            onDragStart = { animationJob?.cancel() },
            onTurn = { orientation = (it * orientation).normalized() },
            onDragEnd = { settleOnFace(Dodecahedron.frontFace(orientation)) },
        )
        val faceName = connection.faceNames[face]
        Text(
            text = if (faceName == null) {
                stringResource(R.string.face_number, face)
            } else {
                stringResource(R.string.face_with_name, face, faceName)
            },
            color = actionTextColor(connection.faceColors, ReportAction(face, faceName)),
            style = MaterialTheme.typography.titleMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(
                enabled = face > 1,
                onClick = { settleOnFace(face - 1) },
            ) {
                Text(stringResource(R.string.previous_face))
            }
            OutlinedButton(
                enabled = face < 12,
                onClick = { settleOnFace(face + 1) },
            ) {
                Text(stringResource(R.string.next_face))
            }
        }
        connection.faceNameError?.let {
            Text(it, color = MaterialTheme.colorScheme.error)
        }
    }

    editingFace?.let { number ->
        AlertDialog(
            onDismissRequest = { editingFace = null },
            title = { Text(stringResource(R.string.edit_face_description, number)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        label = { Text(stringResource(R.string.face_name)) },
                        singleLine = true,
                    )
                    Text(stringResource(R.string.face_name_hint))
                    // Off never appears in the report, so it has no color.
                    if (number != OFF_FACE) {
                        Text(stringResource(R.string.face_color), style = MaterialTheme.typography.titleSmall)
                        ColorPicker(selected = Color(draftColor), onSelect = { draftColor = it.toArgb() })
                    }
                    connection.faceNameError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (connection.saveFaceName(number, draft) &&
                        (number == OFF_FACE || connection.saveFaceColor(number, draftColor))
                    ) {
                        editingFace = null
                    }
                }) {
                    Text(stringResource(R.string.save))
                }
            },
            dismissButton = {
                TextButton(onClick = { editingFace = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
        )
    }
}

private fun containsPoint(polygon: List<Offset>, point: Offset): Boolean {
    var inside = false
    for (i in polygon.indices) {
        val a = polygon[i]
        val b = polygon[(i + 1) % polygon.size]
        if ((a.y > point.y) != (b.y > point.y) &&
            point.x < (b.x - a.x) * (point.y - a.y) / (b.y - a.y) + a.x
        ) {
            inside = !inside
        }
    }
    return inside
}

@Composable
private fun DieModel(
    orientation: Rotation,
    face: Int,
    modifier: Modifier,
    onEdit: () -> Unit,
    onDragStart: () -> Unit,
    onTurn: (Rotation) -> Unit,
    onDragEnd: () -> Unit,
) {
    val description = stringResource(R.string.edit_face_description, face)
    val currentOrientation by rememberUpdatedState(orientation)
    val currentFace by rememberUpdatedState(face)
    val currentOnEdit by rememberUpdatedState(onEdit)
    DieRendering(
        orientation = orientation,
        modifier = modifier
            .semantics {
                contentDescription = description
                role = Role.Button
                onClick {
                    onEdit()
                    true
                }
            }
            .pointerInput(Unit) {
                detectTapGestures { point ->
                    val front = Dodecahedron.faces[currentFace - 1]
                    val canvasSize = Size(size.width.toFloat(), size.height.toFloat())
                    if (containsPoint(projectedFace(front, currentOrientation, canvasSize), point)) {
                        currentOnEdit()
                    }
                }
            }
            .dieDrag(onDragStart, onTurn, onDragEnd),
    )
}
