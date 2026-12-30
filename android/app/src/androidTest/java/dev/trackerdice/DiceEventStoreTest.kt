package dev.trackerdice

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class DiceEventStoreTest {
    private val databaseName = "dice-events-test.db"
    private lateinit var context: Context
    private var store: DiceEventStore? = null

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(databaseName)
    }

    @After
    fun tearDown() {
        store?.close()
        context.deleteDatabase(databaseName)
    }

    @Test
    fun appTurnsCountAsEventsUntilTheDieReportsANewerChange() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.setFaceName(4, "Home", 1)
        database.save(DiceEvent(7, 2, 100))
        database.saveAppEvent(4, 300)

        assertEquals(4, database.latestRecordedFace())
        database.save(DiceEvent(8, 5, 200))
        assertEquals(4, database.latestRecordedFace())
        database.save(DiceEvent(9, 6, 400))
        assertEquals(6, database.latestRecordedFace())
        assertEquals(listOf(6, 4, 5, 2), database.recent().map { it.face })
        assertEquals("Home", database.recent()[1].faceName)
    }

    @Test
    fun upgradesExistingHistoryWithoutAssigningNewNames() {
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                "CREATE TABLE events (sequence INTEGER PRIMARY KEY, face INTEGER NOT NULL, timestamp_ms INTEGER NOT NULL)",
            )
            db.execSQL("INSERT INTO events VALUES (1, 2, 100)")
            db.version = 1
        }
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.setFaceName(2, "Work", 200)

        assertEquals(DiceEvent(1, 2, 100), database.recent().single())
        assertEquals("Work", database.faceName(2))
    }

    @Test
    fun keepsTheLastChosenColorOfEachFace() {
        var database = DiceEventStore(context, databaseName).also { store = it }
        database.setFaceColor(2, 0x11223344)
        database.setFaceColor(2, -1)
        database.setFaceColor(3, 0x55667788)
        database.close()
        database = DiceEventStore(context, databaseName).also { store = it }

        assertEquals(mapOf(2 to -1, 3 to 0x55667788), database.faceColors())
    }

    @Test
    fun snapshotsNamesAtEventTimeIncludingLateAndRepeatedEvents() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.setFaceName(3, "Work", 100)
        database.setFaceName(3, "Break", 200)
        database.setFaceName(3, null, 300)
        database.save(DiceEvent(1, 3, 99))
        database.save(DiceEvent(2, 3, 150))
        database.save(DiceEvent(3, 3, 250))
        database.save(DiceEvent(4, 3, 350))
        database.setFaceName(3, "Later", 400)
        database.save(DiceEvent(2, 3, 450))

        assertEquals(
            listOf(null, "Break", "Work", null),
            database.recent().map { it.faceName },
        )
        assertEquals("Later", database.faceName(3))
        assertNull(database.faceName(2))
        database.close()
        store = DiceEventStore(context, databaseName)
        assertEquals("Later", store!!.faceName(3))
        assertEquals("Work", store!!.recent().first { it.sequence == 2L }.faceName)
    }

    @Test
    fun upgradesVersionTwoAndKeepsExistingEventsAndNames() {
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                "CREATE TABLE events (sequence INTEGER PRIMARY KEY, face INTEGER NOT NULL, timestamp_ms INTEGER NOT NULL, face_name TEXT)",
            )
            db.execSQL("CREATE TABLE face_names (id INTEGER PRIMARY KEY AUTOINCREMENT, face INTEGER NOT NULL, effective_ms INTEGER NOT NULL, name TEXT)")
            db.execSQL("INSERT INTO events VALUES (1, 2, 100, 'Original')")
            db.execSQL("INSERT INTO face_names (face, effective_ms, name) VALUES (2, 50, 'Original')")
            db.version = 2
        }
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.saveManualEntry(110, 150, 2, null)

        assertEquals(DiceEvent(1, 2, 100, "Original"), database.recent().single())
        assertEquals(ReportAction(2, "Original"), database.manualEntries(100, 200).single().action)
    }

    @Test
    fun upgradesVersionThreeWithoutLosingEventsOrManualEntries() {
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE events (sequence INTEGER PRIMARY KEY, face INTEGER NOT NULL, timestamp_ms INTEGER NOT NULL, face_name TEXT)")
            db.execSQL("CREATE INDEX events_time ON events(timestamp_ms, sequence)")
            db.execSQL("CREATE TABLE face_names (id INTEGER PRIMARY KEY AUTOINCREMENT, face INTEGER NOT NULL, effective_ms INTEGER NOT NULL, name TEXT)")
            db.execSQL("CREATE TABLE manual_entries (id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, face INTEGER, name TEXT)")
            db.execSQL("INSERT INTO events VALUES (1, 2, 100, 'Original')")
            db.execSQL("INSERT INTO manual_entries (start_ms, end_ms, face, name) VALUES (110, 150, 3, 'Manual')")
            db.version = 3
        }
        val database = DiceEventStore(context, databaseName).also { store = it }
        assertEquals(DiceEvent(1, 2, 100, "Original"), database.recent().single())
        assertEquals(ReportAction(3, "Manual"), database.manualEntries(100, 200).single().action)
    }

    @Test
    fun upgradesVersionFourAndPreservesDeletedPhysicalFace() {
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE events (sequence INTEGER PRIMARY KEY, face INTEGER NOT NULL, timestamp_ms INTEGER NOT NULL, face_name TEXT, deleted INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE INDEX events_time ON events(timestamp_ms, sequence)")
            db.execSQL("CREATE TABLE face_names (id INTEGER PRIMARY KEY AUTOINCREMENT, face INTEGER NOT NULL, effective_ms INTEGER NOT NULL, name TEXT)")
            db.execSQL("CREATE TABLE manual_entries (id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, face INTEGER, name TEXT)")
            db.execSQL("INSERT INTO events VALUES (1, 2, 100, 'Original', 0)")
            db.execSQL("INSERT INTO events VALUES (2, 3, 200, NULL, 1)")
            db.execSQL("INSERT INTO manual_entries (start_ms, end_ms, face, name) VALUES (110, 150, 3, 'Manual')")
            db.version = 4
        }
        val database = DiceEventStore(context, databaseName).also { store = it }
        assertEquals(3, database.latestRecordedFace())
        assertEquals(DiceEvent(1, 2, 100, "Original"), database.recent().single())
        assertEquals(ReportAction(3, "Manual"), database.manualEntries(100, 200).single().action)
    }

    @Test
    fun upgradesVersionFiveAndAcceptsNewEvents() {
        context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE events (sequence INTEGER PRIMARY KEY, face INTEGER NOT NULL, timestamp_ms INTEGER NOT NULL, face_name TEXT, deleted INTEGER NOT NULL DEFAULT 0, physical_face INTEGER)")
            db.execSQL("CREATE INDEX events_time ON events(timestamp_ms, sequence)")
            db.execSQL("CREATE TABLE face_names (id INTEGER PRIMARY KEY AUTOINCREMENT, face INTEGER NOT NULL, effective_ms INTEGER NOT NULL, name TEXT)")
            db.execSQL("CREATE TABLE manual_entries (id INTEGER PRIMARY KEY AUTOINCREMENT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, face INTEGER, name TEXT, priority INTEGER, group_id INTEGER)")
            db.execSQL("INSERT INTO events VALUES (1, 2, 100, NULL, 0, 2)")
            db.version = 5
        }
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.save(DiceEvent(2, 3, 200))
        assertEquals(listOf(3, 2), database.recent().map { it.face })
    }

    @Test
    fun deletingRecordedActionExtendsPreviousAndRemovesRedundantReturn() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        listOf(
            DiceEvent(1, 1, 100),
            DiceEvent(2, 2, 200),
            DiceEvent(3, 2, 250),
            DiceEvent(4, 1, 300),
            DiceEvent(5, 3, 400),
        ).forEach(database::save)
        database.saveManualEntry(220, 240, null, "Manual")
        database.deleteRecordedAction(3)

        assertEquals(listOf(1L, 5L), database.reportEvents(0, 500).map { it.sequence })
        assertEquals(listOf(5L, 1L), database.recent().map { it.sequence })
        assertEquals(1, database.manualEntries(0, 500).size)
        database.save(DiceEvent(2, 2, 600))
        database.save(DiceEvent(4, 1, 600))
        assertEquals(listOf(1L, 5L), database.reportEvents(0, 500).map { it.sequence })
        database.close()
        store = DiceEventStore(context, databaseName)
        assertEquals(listOf(5L, 1L), store!!.recent().map { it.sequence })
    }

    @Test
    fun deletionKeepsDifferentNextEventAndTracksActualLastFace() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        listOf(DiceEvent(1, 1, 100), DiceEvent(2, 2, 200), DiceEvent(3, 3, 300))
            .forEach(database::save)
        database.deleteRecordedAction(2)
        assertEquals(listOf(1L, 3L), database.reportEvents(250, 400).map { it.sequence })
        database.deleteRecordedAction(3)
        assertEquals(listOf(1L), database.reportEvents(0, 400).map { it.sequence })
        assertEquals(3, database.latestRecordedFace())
        database.save(DiceEvent(3, 3, 500))
        assertEquals(listOf(1L), database.recent().map { it.sequence })
        database.save(DiceEvent(4, 4, 400))
        assertEquals(4, database.latestRecordedFace())
        assertEquals(listOf(1L, 4L), database.reportEvents(0, 500).map { it.sequence })
    }

    @Test
    fun deletingFirstRecordedActionLeavesNoEarlierActivity() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.save(DiceEvent(1, 1, 100))
        database.save(DiceEvent(2, 2, 200))
        database.deleteRecordedAction(1)
        assertEquals(listOf(2L), database.reportEvents(0, 300).map { it.sequence })
    }

    @Test
    fun editingABlockConsumesOverlapsAndKeepsThePhysicalFace() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        listOf(
            DiceEvent(1, 1, 100), DiceEvent(2, 2, 200),
            DiceEvent(3, 3, 300), DiceEvent(4, OFF_FACE, 400),
        ).forEach(database::save)
        val segment = buildDayReport(database.reportEvents(0, 500), emptyList(), 0, 500, 500)[1]
        val block = database.editableBlock(segment, 500)
        database.editRecordedBlock(segment, block, 150, 350, ReportAction(4, "Changed"), false, 500)
        val report = buildDayReport(database.reportEvents(0, 500), emptyList(), 0, 500, 500)
        assertEquals(
            listOf(Triple(100L, 150L, 1), Triple(150L, 350L, 4), Triple(350L, 400L, 3)),
            report.map { Triple(it.startMillis, it.endMillis, it.action.face) },
        )
        assertEquals(OFF_FACE, database.latestRecordedFace())
        assertEquals(listOf(OFF_FACE, 3, 4, 1), database.recent().map { it.face })
        database.save(DiceEvent(2, 2, 200))
        assertEquals(listOf(OFF_FACE, 3, 4, 1), database.recent().map { it.face })
        database.save(DiceEvent(5, 9, 260))
        assertEquals(listOf(OFF_FACE, 3, 4, 1), database.recent().map { it.face })
        assertEquals(9, database.latestRecordedFace())
    }

    @Test
    fun editingSplitsManualEntriesWithoutChangingTheirPrecedenceOrDeleteGroup() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.save(DiceEvent(1, 1, 100))
        database.save(DiceEvent(2, OFF_FACE, 500))
        database.saveManualEntry(120, 480, null, "First")
        val firstId = database.manualEntries(0, 600).single().id
        database.saveManualEntry(470, 480, null, "Winner")
        database.saveManualEntry(130, 470, null, "Second")
        val entries = database.manualEntries(0, 600)
        val segment = buildDayReport(database.reportEvents(0, 600), entries, 0, 600, 600)
            .first { it.action.name == "Second" }
        val block = database.editableBlock(segment, 600)
        database.editRecordedBlock(segment, block, 200, 400, ReportAction(2, null), false, 600)
        val remaining = database.manualEntries(0, 600)
        assertEquals(2, remaining.count { it.id == firstId })
        val report = buildDayReport(database.reportEvents(0, 600), remaining, 0, 600, 600)
        assertEquals("First", report.first { it.startMillis <= 150 && it.endMillis > 150 }.action.name)
        assertEquals(2, report.first { it.startMillis <= 250 && it.endMillis > 250 }.action.face)
        assertEquals("Winner", report.first { it.startMillis <= 450 && it.endMillis > 450 }.action.name)
        assertEquals("Winner", report.first { it.startMillis <= 475 && it.endMillis > 475 }.action.name)
        database.deleteManualEntry(firstId)
        assertEquals(0, database.manualEntries(0, 600).count { it.id == firstId })
    }

    @Test
    fun endingAnOngoingBlockStopsItUntilTheNextPhysicalEvent() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.save(DiceEvent(1, 1, 100))
        database.save(DiceEvent(2, 2, 200))
        val segment = buildDayReport(database.reportEvents(0, 400), emptyList(), 0, 400, 400).last()
        val block = database.editableBlock(segment, 400)
        database.editRecordedBlock(segment, block, 200, 250, ReportAction(2, null), false, 400)
        assertEquals(2, database.latestRecordedFace())
        database.save(DiceEvent(3, 3, 450))
        val report = buildDayReport(database.reportEvents(0, 500), emptyList(), 0, 500, 500)
        assertEquals(listOf(100L to 200L, 200L to 250L, 450L to 500L),
            report.map { it.startMillis to it.endMillis })
    }

    @Test
    fun editingTheClippedPartOfABlockChangesItsFullIntervalAndAdjacentBoundaries() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        listOf(DiceEvent(1, 1, 100), DiceEvent(2, 2, 200), DiceEvent(3, 3, 300), DiceEvent(4, OFF_FACE, 400))
            .forEach(database::save)
        val clipped = buildDayReport(database.reportEvents(250, 270), emptyList(), 250, 270, 500).single()
        val block = database.editableBlock(clipped, 500)
        assertEquals(200L, block.startMillis)
        assertEquals(300L, block.endMillis)
        database.editRecordedBlock(clipped, block, 220, 280, block.action, false, 500)
        val report = buildDayReport(database.reportEvents(0, 500), emptyList(), 0, 500, 500)
        assertEquals(
            listOf(Triple(100L, 220L, 1), Triple(220L, 280L, 2), Triple(280L, 400L, 3)),
            report.map { Triple(it.startMillis, it.endMillis, it.action.face) },
        )
    }

    @Test
    fun editingAcrossMidnightUpdatesBothDaysAcrossAClockChange() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        val zone = ZoneId.of("Europe/Brussels")
        val day = LocalDate.of(2026, 3, 29)
        fun at(date: LocalDate, hour: Int, minute: Int): Long =
            date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
        val previous = day.minusDays(1)
        val a = at(previous, 23, 0)
        val b = at(previous, 23, 30)
        val midnight = at(day, 0, 0)
        val c = at(day, 0, 45)
        val stop = at(day, 3, 30)
        val newStart = at(previous, 23, 45)
        val newEnd = at(day, 1, 0)
        listOf(DiceEvent(1, 1, a), DiceEvent(2, 2, b), DiceEvent(3, 3, c), DiceEvent(4, OFF_FACE, stop))
            .forEach(database::save)
        val segment = buildDayReport(database.reportEvents(midnight, stop + 1), emptyList(), midnight, stop + 1, stop + 1).first()
        val block = database.editableBlock(segment, stop + 1)
        assertEquals(b, block.startMillis)
        database.editRecordedBlock(segment, block, newStart, newEnd, block.action, false, stop + 1)
        database.close()
        store = DiceEventStore(context, databaseName)
        val report = buildDayReport(store!!.reportEvents(a, stop + 1), emptyList(), a, stop + 1, stop + 1)
        assertEquals(
            listOf(Triple(a, newStart, 1), Triple(newStart, newEnd, 2), Triple(newEnd, stop, 3)),
            report.map { Triple(it.startMillis, it.endMillis, it.action.face) },
        )
    }

    @Test
    fun changingAnOngoingFaceWithoutEndingItContinuesUntilTheNextEvent() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.save(DiceEvent(1, 1, 100))
        database.save(DiceEvent(2, 2, 200))
        val segment = buildDayReport(database.reportEvents(0, 400), emptyList(), 0, 400, 400).last()
        val block = database.editableBlock(segment, 400)
        database.editRecordedBlock(segment, block, 200, 400, ReportAction(3, null), true, 400)
        val report = buildDayReport(database.reportEvents(0, 500), emptyList(), 0, 500, 500)
        assertEquals(ReportAction(3, null), report.last().action)
        assertEquals(500L, report.last().endMillis)
        assertEquals(2, database.latestRecordedFace())
    }

    @Test
    fun reportsIncludeTheLastEarlierEventAndPersistManualEntries() {
        val database = DiceEventStore(context, databaseName).also { store = it }
        database.setFaceName(3, "Earlier", 1)
        database.setFaceName(3, "Later", 200)
        database.save(DiceEvent(1, 3, 10))
        database.save(DiceEvent(2, 4, 90))
        database.save(DiceEvent(3, 5, 120))
        database.save(DiceEvent(4, 6, 250))
        database.saveManualEntry(110, 160, 3, null)
        database.saveManualEntry(140, 220, null, " Meeting ")

        assertEquals(listOf(2L, 3L), database.reportEvents(100, 200).map { it.sequence })
        val entries = database.manualEntries(100, 200)
        assertEquals(listOf(ReportAction(3, "Earlier"), ReportAction(null, "Meeting")), entries.map { it.action })
        database.deleteManualEntry(entries.last().id)
        database.close()
        store = DiceEventStore(context, databaseName)
        assertEquals(listOf(entries.first()), store!!.manualEntries(100, 200))
        assertEquals(4, store!!.recent().size)
    }
}
