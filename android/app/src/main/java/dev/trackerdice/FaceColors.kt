package dev.trackerdice

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

// In the order of R.array.color_names. The first ones are used for actions without a chosen color.
private val colorChoices = listOf(
    Color(0xFF245B80), Color(0xFF5C4E8C), Color(0xFF006B5F),
    Color(0xFF85532F), Color(0xFF8A3C59), Color(0xFF376334),
    Color(0xFFD32F2F), Color(0xFFF57C00), Color(0xFFFBC02D),
    Color(0xFF7CB342), Color(0xFF00ACC1), Color(0xFF1E88E5),
    Color(0xFF3949AB), Color(0xFF8E24AA), Color(0xFFD81B60),
    Color(0xFFF06292), Color(0xFF607D8B), Color(0xFF616161),
)
private const val DEFAULT_COLOR_COUNT = 6
private const val COLORS_PER_ROW = 6
private const val MIN_TEXT_CONTRAST = 4.5f

internal fun actionColor(faceColors: Map<Int, Int>, action: ReportAction): Color =
    faceColors[action.face]?.let { Color(it) }
        ?: colorChoices[((action.face ?: action.name.hashCode()) and Int.MAX_VALUE) % DEFAULT_COLOR_COUNT]

/** The action's color, adjusted to be readable as text on the app background. Off has none. */
@Composable
internal fun actionTextColor(faceColors: Map<Int, Int>, action: ReportAction): Color =
    if (action.face == OFF_FACE) Color.Unspecified
    else readableOn(actionColor(faceColors, action), MaterialTheme.colorScheme.surface)

private fun contrast(first: Color, second: Color): Float {
    val a = first.luminance()
    val b = second.luminance()
    return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
}

internal fun contentColorOn(background: Color): Color =
    if (contrast(Color.White, background) >= contrast(Color.Black, background)) Color.White else Color.Black

// Lightens or darkens the color only as far as needed.
internal fun readableOn(color: Color, background: Color): Color {
    val target = contentColorOn(background)
    return (0..10).asSequence()
        .map { lerp(color, target, it / 10f) }
        .firstOrNull { contrast(it, background) >= MIN_TEXT_CONTRAST }
        ?: target
}

@Composable
internal fun ColorPicker(selected: Color, onSelect: (Color) -> Unit) {
    val names = stringArrayResource(R.array.color_names)
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        colorChoices.indices.chunked(COLORS_PER_ROW).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                row.forEach { index ->
                    val color = colorChoices[index]
                    val isSelected = color == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(color) }
                            .semantics { contentDescription = names[index] }
                            .then(
                                if (isSelected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                                else Modifier,
                            )
                            .padding(6.dp)
                            .background(color, CircleShape),
                    )
                }
            }
        }
    }
}
