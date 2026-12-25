package dev.trackerdice

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.test.platform.app.InstrumentationRegistry
import java.text.DateFormat
import java.util.Date
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHistoryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun showsCurrentFaceNamesAndOverlaysHistoricalEvents() {
        val context = instrumentation.targetContext
        val databaseName = "home-history-ui-test.db"
        context.deleteDatabase(databaseName)
        val store = DiceEventStore(context, databaseName)
        val timestamp = System.currentTimeMillis() - 10_000
        store.setFaceName(2, "Old task", timestamp - 1)
        store.save(DiceEvent(1, 2, timestamp))
        store.save(DiceEvent(2, OFF_FACE, timestamp + 1))
        store.setFaceName(2, "Current task", timestamp + 2)
        val connection = DiceConnection(context, store)
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent {
                    MaterialTheme {
                        FaceEventsPage(connection, onOpenConnection = {}, onRenameFaces = {}, onOpenReport = {})
                    }
                }
            }
            waitFor("Face 1")
            waitFor("Face 2: Current task")
            waitFor("Face 12")
            val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(timestamp))
            val eventText = "Old task · $date"
            assertNull(find(eventText))

            click("History")
            waitFor(eventText)
            val offDate = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(Date(timestamp + 1))
            val offEventText = "Face 12 · $offDate"
            waitFor(offEventText)
            click("Close history")
            waitFor("Face 2: Current task")
            assertNull(find(eventText))

            instrumentation.runOnMainSync {
                assertTrue(connection.saveFaceName(2, "Renamed task"))
                assertTrue(connection.saveFaceName(12, "Away"))
                connection.recentEvents.removeAll { it.face != OFF_FACE }
            }
            waitFor("Face 2: Renamed task")
            waitFor("Face 12: Away")
            click("History")
            waitFor(offEventText)
            assertNull(find("No recent face changes."))
            instrumentation.runOnMainSync { connection.recentEvents.clear() }
            waitFor("No recent face changes.")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            store.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun click(label: String) {
        var node: AccessibilityNodeInfo? = waitFor(label)
        while (node != null && !node.isClickable) node = node.parent
        assertNotNull("No clickable control for $label", node)
        assertTrue("Could not click $label", node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun waitFor(label: String): AccessibilityNodeInfo {
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline) {
            find(label)?.let { return it }
            Thread.sleep(100)
        }
        throw AssertionError("Could not find $label")
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (index in 0 until node.childCount) {
                node.getChild(index)?.let { child -> search(child)?.let { return it } }
            }
            return null
        }
        return instrumentation.uiAutomation.rootInActiveWindow?.let { search(it) }
    }
}
