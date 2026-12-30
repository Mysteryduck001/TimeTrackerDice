package dev.trackerdice

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceColorsTest {
    @Test
    fun usesTheChosenColorOnlyForItsFace() {
        val colors = mapOf(1 to Color.Red.toArgb())

        assertEquals(Color.Red, actionColor(colors, ReportAction(1, "Work")))
        assertEquals(actionColor(emptyMap(), ReportAction(7, null)), actionColor(colors, ReportAction(7, null)))
    }

    @Test
    fun adjustsTextColorsOnlyWhereTheyWouldBeHardToRead() {
        val dark = Color(0xFF141218)
        val light = Color(0xFFFEF7FF)
        val navy = Color(0xFF245B80)
        val yellow = Color(0xFFFBC02D)
        fun contrast(a: Color, b: Color) =
            (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

        assertEquals(navy, readableOn(navy, light))
        assertEquals(yellow, readableOn(yellow, dark))
        assertTrue(contrast(readableOn(navy, dark), dark) >= 4.5f)
        assertTrue(contrast(readableOn(yellow, light), light) >= 4.5f)
        assertEquals(Color.White, contentColorOn(navy))
        assertEquals(Color.Black, contentColorOn(yellow))
    }
}
