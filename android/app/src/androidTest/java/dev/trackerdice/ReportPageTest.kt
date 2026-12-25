package dev.trackerdice

import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportPageTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun editsTheFaceOfACalendarBlock() {
        val context = instrumentation.targetContext
        val databaseName = "report-edit-ui-test.db"
        context.deleteDatabase(databaseName)
        val store = DiceEventStore(context, databaseName)
        val start = LocalDate.now().minusDays(1).atTime(8, 0)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val hour = 3_600_000L
        listOf(
            DiceEvent(1, 1, start), DiceEvent(2, 2, start + hour),
            DiceEvent(3, 1, start + 2 * hour), DiceEvent(4, OFF_FACE, start + 3 * hour),
        ).forEach(store::save)
        val connection = DiceConnection(context, store)
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent { MaterialTheme { ReportPage(connection, onBack = {}) } }
            }
            click("Previous day")
            val formatter = android.text.format.DateFormat.getTimeFormat(context)
            val range = context.getString(
                R.string.report_time_range, formatter.format(java.util.Date(start + hour)),
                formatter.format(java.util.Date(start + 2 * hour)), "1.00h",
            )
            val block = "Face 2: $range"
            waitFor(block).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            instrumentation.waitForIdleSync()
            click(block)
            waitFor("Edit action")
            click("Face 2")
            click("Face 3")
            click(context.getString(R.string.report_start_time, formatter.format(java.util.Date(start + hour))))
            tap(waitForNode {
                it.className?.toString()?.contains("RadialPickerTouchHelper") == true &&
                    it.contentDescription?.toString() == "8"
            })
            tap(waitForNode {
                it.className?.toString()?.contains("RadialPickerTouchHelper") == true &&
                    it.contentDescription?.toString() == "30"
            })
            click("OK")
            waitFor(context.getString(R.string.report_start_time, formatter.format(java.util.Date(start + hour / 2))))
            click(context.getString(R.string.report_end_time, formatter.format(java.util.Date(start + 2 * hour))))
            tap(waitForNode {
                it.className?.toString()?.contains("RadialPickerTouchHelper") == true &&
                    it.contentDescription?.toString() == "9"
            })
            tap(waitForNode {
                it.className?.toString()?.contains("RadialPickerTouchHelper") == true &&
                    it.contentDescription?.toString() == "30"
            })
            click("OK")
            waitFor(context.getString(R.string.report_end_time, formatter.format(java.util.Date(start + hour + hour / 2))))
            click("Save")
            click("Show list")
            waitFor("Face 3 · 1.00h")
            waitFor("Face 1 · 2.00h")
            assertEquals(listOf(1, 3, 1, OFF_FACE), store.recent().reversed().map { it.face })
            assertEquals(OFF_FACE, connection.lastKnownFace)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            store.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun deletesRecordedActionAndRefreshesTheReport() {
        val context = instrumentation.targetContext
        val databaseName = "report-delete-ui-test.db"
        context.deleteDatabase(databaseName)
        val store = DiceEventStore(context, databaseName)
        val day = LocalDate.now().minusDays(1)
        val start = day.atTime(8, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val hour = 3_600_000L
        listOf(
            DiceEvent(1, 1, start),
            DiceEvent(2, 2, start + hour),
            DiceEvent(3, 1, start + 2 * hour),
            DiceEvent(4, 3, start + 3 * hour),
            DiceEvent(5, OFF_FACE, start + 4 * hour),
        ).forEach(store::save)
        val connection = DiceConnection(context, store)
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent { MaterialTheme { ReportPage(connection, onBack = {}) } }
            }
            click("Previous day")
            click("Show list")
            waitFor("Face 2 · 1.00h")
            val startTime = android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(start + hour))
            val deleteLabel = context.getString(R.string.report_delete_recorded_description, "Face 2", startTime)
            waitFor(deleteLabel).performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
            instrumentation.waitForIdleSync()
            click(deleteLabel)
            click("Delete")
            waitFor("Face 1 · 3.00h")
            assertEquals(listOf(1L, 4L, 5L), store.reportEvents(start, start + 5 * hour).map { it.sequence })
            assertEquals(listOf(5L, 4L, 1L), connection.recentEvents.map { it.sequence })
            assertEquals(OFF_FACE, connection.lastKnownFace)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            store.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun addsAndDeletesFaceAndCustomEntriesWithoutChangingDieEvents() {
        val context = instrumentation.targetContext
        val databaseName = "report-ui-test.db"
        context.deleteDatabase(databaseName)
        val store = DiceEventStore(context, databaseName)
        val day = LocalDate.now().minusDays(1)
        val zone = ZoneId.systemDefault()
        val start = day.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val end = day.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        store.save(DiceEvent(1, 2, start))
        store.save(DiceEvent(2, OFF_FACE, end))
        store.save(DiceEvent(3, 3, end))
        store.save(DiceEvent(4, OFF_FACE, end + 269_000))
        store.save(DiceEvent(5, 4, end + 300_000))
        store.save(DiceEvent(6, OFF_FACE, end + 570_000))
        val connection = DiceConnection(context, store)
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent { MaterialTheme { ReportPage(connection, onBack = {}) } }
            }
            click("Previous day")
            click("Show list")
            assertEquals("0.75h", formatReportDuration(context, 45 * 60_000L))
            waitFor("Total: 4.15h")
            waitFor("Face 2 · 4.00h")
            waitFor("Face 4 · 0.08h")
            waitFor("Face 3")
            assertNull(findNode(instrumentation.uiAutomation.rootInActiveWindow) {
                it.text?.toString() == "Face 3 · 0.07h"
            })
            click("Add missing entry")
            click("Save")
            waitFor("Face 1 · 1.00h")
            waitFor("Face 2 · 3.00h")
            click("Delete manual entry")
            click("Delete")
            waitFor("Face 2 · 4.00h")
            assertTrue(store.manualEntries(start, end).isEmpty())

            click("Add missing entry")
            click("Face 1")
            click("Custom action")
            val editable = waitForNode { it.isEditable }
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Report UI check")
            }
            assertTrue(editable.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            click("Save")
            waitFor("Report UI check · 1.00h")
            waitFor("Face 2 · 3.00h")
            assertEquals(
                listOf(2, OFF_FACE, 3, OFF_FACE, 4, OFF_FACE),
                store.reportEvents(start, end + 600_000).map { it.face },
            )
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            store.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun waitFor(label: String): AccessibilityNodeInfo = waitForNode {
        it.text?.toString() == label || it.contentDescription?.toString() == label
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = waitFor(label)
        while (node != null && !node.isClickable) node = node.parent
        assertNotNull("No clickable control for $label", node)
        assertTrue("Could not click $label", node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun tap(node: AccessibilityNodeInfo) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val time = SystemClock.uptimeMillis()
        instrumentation.sendPointerSync(MotionEvent.obtain(time, time, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY(), 0))
        instrumentation.sendPointerSync(MotionEvent.obtain(time, time + 20, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY(), 0))
        instrumentation.waitForIdleSync()
    }

    private fun waitForNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            val found = root?.let { findNode(it, predicate) }
            if (found != null) return found
            Thread.sleep(100)
        }
        throw AssertionError("Could not find expected report control")
    }

    private fun findNode(
        node: AccessibilityNodeInfo,
        predicate: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        if (predicate(node)) return node
        for (index in 0 until node.childCount) {
            val child = node.getChild(index) ?: continue
            findNode(child, predicate)?.let { return it }
        }
        return null
    }
}
