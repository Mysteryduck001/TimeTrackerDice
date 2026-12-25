package dev.trackerdice

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppTurnTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun recordsOnlyTheLastFaceAfterItRestsOrWhenLeaving() {
        val context = instrumentation.targetContext
        val databaseName = "app-turn-test.db"
        context.deleteDatabase(databaseName)
        val store = DiceEventStore(context, databaseName)
        lateinit var connection: DiceConnection
        try {
            instrumentation.runOnMainSync {
                connection = DiceConnection(context, store)
                connection.turnDie(3)
                connection.turnDie(4)
            }
            Thread.sleep(1_000)
            assertNull(store.latestRecordedFace())

            Thread.sleep(2_500)
            instrumentation.runOnMainSync {
                assertNull(connection.pendingFace)
                assertEquals(4, connection.lastKnownFace)
                connection.turnDie(4)
                assertNull(connection.pendingFace)

                connection.turnDie(5)
                connection.cancelTurn()
                connection.turnDie(6)
                connection.stop()
            }
            assertEquals(listOf(6, 4), store.recent().map { it.face })
        } finally {
            store.close()
            context.deleteDatabase(databaseName)
        }
    }
}
