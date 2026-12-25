package dev.trackerdice

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

class HomeDieAnimationTest {
    @Test
    fun animatesAndSettlesOnTheLatestFace() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        val face = mutableStateOf<Int?>(1)
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color.Black),
                            contentAlignment = Alignment.Center,
                        ) {
                            HomeDie(face.value, Modifier.size(250.dp))
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            Thread.sleep(500)
            val initial = instrumentation.uiAutomation.takeScreenshot()
            instrumentation.runOnMainSync { face.value = 6 }
            Thread.sleep(350)
            val firstFrame = instrumentation.uiAutomation.takeScreenshot()
            Thread.sleep(350)
            val secondFrame = instrumentation.uiAutomation.takeScreenshot()
            assertTrue(differingSamples(initial, firstFrame) > 20)
            assertTrue(differingSamples(firstFrame, secondFrame) > 20)

            instrumentation.runOnMainSync { face.value = 9 }
            Thread.sleep(250)
            instrumentation.runOnMainSync { face.value = 12 }
            Thread.sleep(3_000)
            val settled = instrumentation.uiAutomation.takeScreenshot()
            Thread.sleep(700)
            val settledAgain = instrumentation.uiAutomation.takeScreenshot()
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color.Black),
                            contentAlignment = Alignment.Center,
                        ) {
                            key("reference") { HomeDie(12, Modifier.size(250.dp)) }
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            Thread.sleep(500)
            val reference = instrumentation.uiAutomation.takeScreenshot()
            val movementAfterSettling = differingSamples(settled, settledAgain)
            val differenceFromReference = differingSamples(settledAgain, reference)
            assertTrue("Still moving: $movementAfterSettling samples", movementAfterSettling < 10)
            assertTrue("Different from reference: $differenceFromReference samples", differenceFromReference < 100)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @Test
    fun reportsTheFaceTheDieWasDraggedTo() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        var starts = 0
        val turned = mutableListOf<Int>()
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            HomeDie(1, Modifier.size(300.dp), onTurnStart = { starts++ }, onTurned = { turned += it })
                        }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            Thread.sleep(500)
            val screen = instrumentation.uiAutomation.takeScreenshot()
            val x = screen.width / 2
            val y = screen.height / 2
            val distance = (130 * activity.resources.displayMetrics.density).toInt()
            instrumentation.uiAutomation.executeShellCommand("input swipe $x $y ${x - distance} $y 500").close()
            Thread.sleep(1_500)
            instrumentation.runOnMainSync {
                assertEquals(1, starts)
                assertEquals(1, turned.size)
                assertNotEquals(1, turned.single())
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun differingSamples(first: Bitmap, second: Bitmap): Int {
        val radius = min(first.width, first.height) / 4
        val centerX = first.width / 2
        val centerY = first.height / 2
        var differences = 0
        for (y in centerY - radius until centerY + radius step 5) {
            for (x in centerX - radius until centerX + radius step 5) {
                if (first.getPixel(x, y) != second.getPixel(x, y)) differences++
            }
        }
        return differences
    }
}
