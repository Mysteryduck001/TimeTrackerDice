package dev.trackerdice

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.min

internal fun projectedFace(face: DieFace, orientation: Rotation, size: Size): List<Offset> {
    val scale = min(size.width, size.height) * 0.46 / Dodecahedron.radius
    return face.vertices.map { vertex ->
        val point = orientation.rotate(vertex)
        Offset(
            (size.width / 2 + point.x * scale).toFloat(),
            (size.height / 2 - point.y * scale).toFloat(),
        )
    }
}

@Composable
internal fun Modifier.dieDrag(onStart: () -> Unit, onTurn: (Rotation) -> Unit, onEnd: () -> Unit): Modifier {
    val currentOnStart by rememberUpdatedState(onStart)
    val currentOnTurn by rememberUpdatedState(onTurn)
    val currentOnEnd by rememberUpdatedState(onEnd)
    return pointerInput(Unit) {
        detectDragGestures(
            onDragStart = { currentOnStart() },
            onDragEnd = { currentOnEnd() },
            onDragCancel = { currentOnEnd() },
        ) { change, amount ->
            change.consume()
            val sensitivity = PI / min(size.width, size.height).coerceAtLeast(1)
            val horizontal = Rotation.around(Vector3(0.0, 1.0, 0.0), amount.x * sensitivity)
            val vertical = Rotation.around(Vector3(1.0, 0.0, 0.0), amount.y * sensitivity)
            currentOnTurn(horizontal * vertical)
        }
    }
}

@Composable
internal fun DieRendering(
    orientation: Rotation,
    modifier: Modifier,
    showFaceNumbers: Boolean = true,
) {
    Canvas(modifier = modifier) {
        val frontFace = Dodecahedron.frontFace(orientation)
        val visibleFaces = Dodecahedron.faces.mapNotNull { face ->
            val facing = orientation.rotate(face.normal).z
            if (facing > 1e-8) face to facing else null
        }.sortedBy { it.second }
        val iconSides = listOf(
            Color(0xFF37D3C3),
            Color(0xFF1FA89B),
            Color(0xFF177F86),
            Color(0xFF146A78),
            Color(0xFF2BBFB0),
        )
        visibleFaces.forEach { (face, _) ->
            val points = projectedFace(face, orientation, size)
            val path = Path().apply {
                moveTo(points.first().x, points.first().y)
                points.drop(1).forEach { lineTo(it.x, it.y) }
                close()
            }
            val isFront = face.number == frontFace
            if (isFront) {
                drawPath(
                    path,
                    brush = Brush.linearGradient(
                        colors = listOf(Color(0xFFFFD35C), Color(0xFFFF9F1C)),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    ),
                )
            } else {
                drawPath(path, color = iconSides[(face.number - 1) % iconSides.size])
            }
            drawPath(path, color = Color(0xFFEAFFFB), style = Stroke(width = 2.dp.toPx()))

            val label = when {
                !showFaceNumbers && isFront -> "?"
                !showFaceNumbers -> null
                face.number == 6 || face.number == 9 -> "${face.number}."
                else -> "${face.number}"
            } ?: return@forEach
            val center = points.reduce { a, b -> a + b } / points.size.toFloat()
            val xDirection = orientation.rotate(face.textXAxis)
            val yDirection = orientation.rotate(face.textYAxis)
            val matrix = android.graphics.Matrix().apply {
                setValues(
                    floatArrayOf(
                        xDirection.x.toFloat(), -yDirection.x.toFloat(), center.x,
                        -xDirection.y.toFloat(), yDirection.y.toFloat(), center.y,
                        0f, 0f, 1f,
                    ),
                )
            }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (!isFront) {
                    android.graphics.Color.rgb(234, 255, 251)
                } else {
                    android.graphics.Color.rgb(11, 19, 37)
                }
                textAlign = Paint.Align.CENTER
                textSize = 34.dp.toPx()
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            val nativeCanvas = drawContext.canvas.nativeCanvas
            nativeCanvas.save()
            nativeCanvas.concat(matrix)
            nativeCanvas.drawText(label, 0f, -(paint.ascent() + paint.descent()) / 2, paint)
            nativeCanvas.restore()
        }
    }
}
