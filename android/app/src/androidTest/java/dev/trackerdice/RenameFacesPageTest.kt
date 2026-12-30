package dev.trackerdice

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RenameFacesPageTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun savesTheColorPickedForAFace() {
        val context = instrumentation.targetContext
        val databaseName = "rename-color-ui-test.db"
        context.deleteDatabase(databaseName)
        val store = DiceEventStore(context, databaseName)
        val connection = DiceConnection(context, store)
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as MainActivity
        try {
            instrumentation.runOnMainSync {
                activity.setContent { MaterialTheme { RenameFacesPage(connection, onBack = {}) } }
            }
            click("Rename face 1")
            click("Red")
            click("Save")
            instrumentation.waitForIdleSync()

            val red = Color(0xFFD32F2F).toArgb()
            assertEquals(mapOf(1 to red), store.faceColors())
            assertEquals(mapOf(1 to red), connection.faceColors.toMap())
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            store.close()
            context.deleteDatabase(databaseName)
        }
    }

    private fun click(label: String) {
        val deadline = System.currentTimeMillis() + 8_000
        var node: AccessibilityNodeInfo? = null
        while (node == null && System.currentTimeMillis() < deadline) {
            node = instrumentation.uiAutomation.rootInActiveWindow?.let { find(it, label) }
            if (node == null) Thread.sleep(100)
        }
        while (node != null && !node.isClickable) node = node.parent
        assertNotNull("No clickable control for $label", node)
        assertTrue("Could not click $label", node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun find(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
        for (index in 0 until node.childCount) {
            node.getChild(index)?.let { child -> find(child, label)?.let { return it } }
        }
        return null
    }
}
