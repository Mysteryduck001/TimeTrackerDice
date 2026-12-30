package dev.trackerdice

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteException

class DiceEventStore(context: Context, databaseName: String = "dice-events.db") :
    SQLiteOpenHelper(context, databaseName, null, 7) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE events (" +
                "sequence INTEGER PRIMARY KEY, " +
                "face INTEGER NOT NULL, " +
                "timestamp_ms INTEGER NOT NULL, " +
                "face_name TEXT, " +
                "deleted INTEGER NOT NULL DEFAULT 0, " +
                "physical_face INTEGER)",
        )
        db.execSQL("CREATE INDEX events_time ON events(timestamp_ms, sequence)")
        createFaceNamesTable(db)
        createManualEntriesTable(db)
        createReplacedRangesTable(db)
        createFaceColorsTable(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE events ADD COLUMN face_name TEXT")
            createFaceNamesTable(db)
        }
        if (oldVersion < 3) {
            db.execSQL("CREATE INDEX events_time ON events(timestamp_ms, sequence)")
            createManualEntriesTable(db)
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE events ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 5) {
            db.execSQL("ALTER TABLE events ADD COLUMN physical_face INTEGER")
            db.execSQL("UPDATE events SET physical_face = face")
            if (oldVersion >= 3) {
                db.execSQL("ALTER TABLE manual_entries ADD COLUMN priority INTEGER")
                db.execSQL("ALTER TABLE manual_entries ADD COLUMN group_id INTEGER")
            }
        }
        if (oldVersion < 6) createReplacedRangesTable(db)
        if (oldVersion < 7) createFaceColorsTable(db)
    }

    private fun createFaceColorsTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE face_colors (face INTEGER PRIMARY KEY, color INTEGER NOT NULL)")
    }

    private fun createReplacedRangesTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE report_replaced_ranges (start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX report_replaced_ranges_time ON report_replaced_ranges(start_ms, end_ms)")
    }

    private fun createManualEntriesTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE manual_entries (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "start_ms INTEGER NOT NULL, " +
                "end_ms INTEGER NOT NULL, " +
                "face INTEGER, " +
                "name TEXT, " +
                "priority INTEGER, " +
                "group_id INTEGER, " +
                "CHECK(start_ms < end_ms), " +
                "CHECK(face IS NULL OR face BETWEEN 1 AND 11), " +
                "CHECK(face IS NOT NULL OR (name IS NOT NULL AND length(trim(name)) > 0)))",
        )
        db.execSQL("CREATE INDEX manual_entries_time ON manual_entries(start_ms, end_ms)")
    }

    private fun createFaceNamesTable(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE face_names (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "face INTEGER NOT NULL, " +
                "effective_ms INTEGER NOT NULL, " +
                "name TEXT)",
        )
        db.execSQL("CREATE INDEX face_names_lookup ON face_names(face, effective_ms DESC, id DESC)")
    }

    fun setFaceName(face: Int, name: String?, effectiveMillis: Long) {
        require(face in 1..12)
        val values = ContentValues().apply {
            put("face", face)
            put("effective_ms", effectiveMillis)
            put("name", name)
        }
        writableDatabase.insertOrThrow("face_names", null, values)
    }

    fun faceName(face: Int, atMillis: Long = Long.MAX_VALUE): String? {
        readableDatabase.query(
            "face_names",
            arrayOf("name"),
            "face = ? AND effective_ms <= ?",
            arrayOf(face.toString(), atMillis.toString()),
            null,
            null,
            "effective_ms DESC, id DESC",
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    // Unlike names, a color is not kept per period: it also applies to earlier history.
    fun setFaceColor(face: Int, color: Int) {
        require(face in 1..12)
        val values = ContentValues().apply {
            put("face", face)
            put("color", color)
        }
        writableDatabase.replaceOrThrow("face_colors", null, values)
    }

    fun faceColors(): Map<Int, Int> =
        readableDatabase.query("face_colors", arrayOf("face", "color"), null, null, null, null, null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getInt(0), cursor.getInt(1))
            }
        }

    fun save(event: DiceEvent) {
        val replaced = readableDatabase.query(
            "report_replaced_ranges", arrayOf("start_ms"), "start_ms <= ? AND end_ms > ?",
            arrayOf(event.timestampMillis.toString(), event.timestampMillis.toString()),
            null, null, null, "1",
        ).use { it.moveToFirst() }
        val values = ContentValues().apply {
            put("sequence", event.sequence)
            put("face", event.face)
            put("timestamp_ms", event.timestampMillis)
            put("face_name", faceName(event.face, event.timestampMillis))
            put("physical_face", event.face)
            if (replaced) put("deleted", 1)
        }
        val inserted = writableDatabase.insertWithOnConflict(
            "events",
            null,
            values,
            SQLiteDatabase.CONFLICT_IGNORE,
        )
        if (inserted == -1L) {
            readableDatabase.query(
                "events",
                arrayOf("sequence"),
                "sequence = ?",
                arrayOf(event.sequence.toString()),
                null,
                null,
                null,
            ).use { cursor ->
                if (!cursor.moveToFirst()) throw SQLiteException("Could not store die event")
            }
        }
    }

    fun recent(limit: Int = 20): List<DiceEvent> {
        val events = mutableListOf<DiceEvent>()
        readableDatabase.query(
            "events",
            arrayOf("sequence", "face", "timestamp_ms", "face_name"),
            "deleted = 0 AND (face != 0 OR face_name IS NOT NULL)",
            null,
            null,
            null,
            "timestamp_ms DESC, sequence DESC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                events += DiceEvent(
                    sequence = cursor.getLong(0),
                    face = cursor.getInt(1),
                    timestampMillis = cursor.getLong(2),
                    faceName = cursor.getString(3),
                )
            }
        }
        return events
    }

    // Die events are ordered by their sequence; app events (negative sequence) compete with the last one by time.
    internal fun latestRecordedFace(): Int? = readableDatabase.rawQuery(
        "SELECT physical_face FROM (" +
            "SELECT * FROM (SELECT physical_face, timestamp_ms FROM events " +
            "WHERE physical_face IS NOT NULL AND sequence >= 0 ORDER BY sequence DESC LIMIT 1) " +
            "UNION ALL " +
            "SELECT * FROM (SELECT physical_face, timestamp_ms FROM events " +
            "WHERE physical_face IS NOT NULL AND sequence < 0 ORDER BY timestamp_ms DESC, sequence ASC LIMIT 1)" +
            ") ORDER BY timestamp_ms DESC LIMIT 1",
        null,
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else null }

    internal fun saveAppEvent(face: Int, timestampMillis: Long) {
        require(face in 1..OFF_FACE)
        val values = ContentValues().apply {
            put("sequence", nextSyntheticSequence(writableDatabase))
            put("face", face)
            put("timestamp_ms", timestampMillis)
            put("face_name", faceName(face, timestampMillis))
            put("physical_face", face)
        }
        writableDatabase.insertOrThrow("events", null, values)
    }

    // Negative identifiers never collide with the die's sequence numbers.
    private fun nextSyntheticSequence(db: SQLiteDatabase): Long {
        val lowest = db.rawQuery("SELECT MIN(sequence) FROM events WHERE sequence < 0", null).use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else 0L
        }
        if (lowest == Long.MIN_VALUE) throw SQLiteException("No synthetic event identifiers available")
        return lowest - 1
    }

    internal fun reportEvents(startMillis: Long, endMillis: Long): List<DiceEvent> {
        val events = mutableListOf<DiceEvent>()
        val columns = arrayOf("sequence", "face", "timestamp_ms", "face_name")
        fun read(selection: String, arguments: Array<String>, order: String, limit: String? = null) {
            readableDatabase.query("events", columns, selection, arguments, null, null, order, limit).use { cursor ->
                while (cursor.moveToNext()) {
                    events += DiceEvent(cursor.getLong(0), cursor.getInt(1), cursor.getLong(2), cursor.getString(3))
                }
            }
        }
        read("deleted = 0 AND timestamp_ms < ?", arrayOf(startMillis.toString()), "timestamp_ms DESC, sequence DESC", "1")
        read(
            "deleted = 0 AND timestamp_ms >= ? AND timestamp_ms < ?",
            arrayOf(startMillis.toString(), endMillis.toString()),
            "timestamp_ms ASC, sequence ASC",
        )
        return events
    }

    internal fun editableBlock(segment: ReportSegment, now: Long): EditableReportBlock {
        val events = reportEvents(Long.MIN_VALUE, Long.MAX_VALUE)
        val manual = manualEntries(Long.MIN_VALUE, Long.MAX_VALUE)
        val first = minOf(
            events.minOfOrNull { it.timestampMillis } ?: now,
            manual.minOfOrNull { it.startMillis } ?: now,
        )
        val timeline = buildReportTimeline(events, manual, first, now, now)
        val index = timeline.indexOfFirst {
            it.startMillis <= segment.startMillis && it.endMillis > segment.startMillis &&
                it.action == segment.action && it.manualEntryId == segment.manualEntryId
        }
        if (index < 0) throw SQLiteException("Report action has changed")
        val selected = timeline[index]
        return EditableReportBlock(
            selected.startMillis,
            selected.endMillis,
            selected.action,
            timeline.getOrNull(index - 1)?.action ?: ReportAction(NO_FACE, null),
            timeline.getOrNull(index + 1)?.action ?: ReportAction(OFF_FACE, null),
            index == timeline.lastIndex && selected.endMillis == now,
        )
    }

    internal fun editRecordedBlock(
        segment: ReportSegment,
        expected: EditableReportBlock,
        start: Long,
        end: Long,
        action: ReportAction,
        keepOngoing: Boolean,
        now: Long,
    ) {
        require(start < end && end <= now)
        require(action.face in 1..OFF_FACE || (action.face == null && !action.name.isNullOrBlank()))
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = editableBlock(segment, now)
            if (current.startMillis != expected.startMillis || current.action != expected.action ||
                current.previous != expected.previous || current.next != expected.next ||
                current.ongoing != expected.ongoing ||
                (!current.ongoing && current.endMillis != expected.endMillis)
            ) {
                throw SQLiteException("Report action has changed")
            }
            val actualEnd = if (current.ongoing && keepOngoing) now else end
            if (start >= actualEnd) throw SQLiteException("Invalid report interval")
            val windowStart = minOf(current.startMillis, start)
            val windowEnd = maxOf(current.endMillis, actualEnd)
            val originalEvents = reportEvents(Long.MIN_VALUE, Long.MAX_VALUE)
            val restore = originalEvents.lastOrNull { it.timestampMillis <= windowEnd }
            val eventAtEnd = originalEvents.any { it.timestampMillis == windowEnd }
            fun actionOf(event: DiceEvent?): ReportAction =
                if (event == null) ReportAction(NO_FACE, null)
                else if (event.face == NO_FACE && event.faceName != null) ReportAction(null, event.faceName)
                else ReportAction(event.face, event.faceName)
            val beforeWindow = actionOf(originalEvents.lastOrNull { it.timestampMillis < windowStart })
            val redundantEnd = actualEnd < current.endMillis && eventAtEnd &&
                actionOf(restore) == current.next
            val replacedEnd = if (redundantEnd && windowEnd < Long.MAX_VALUE) windowEnd + 1 else windowEnd
            db.insertOrThrow("report_replaced_ranges", null, ContentValues().apply {
                put("start_ms", windowStart)
                put("end_ms", replacedEnd)
            })

            data class StoredManual(
                val id: Long, val start: Long, val end: Long, val face: Int?,
                val name: String?, val priority: Long, val group: Long,
            )
            val overlapping = mutableListOf<StoredManual>()
            db.query(
                "manual_entries",
                arrayOf("id", "start_ms", "end_ms", "face", "name", "COALESCE(priority, id)", "COALESCE(group_id, id)"),
                "start_ms < ? AND end_ms > ?", arrayOf(windowEnd.toString(), windowStart.toString()),
                null, null, null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    overlapping += StoredManual(
                        cursor.getLong(0), cursor.getLong(1), cursor.getLong(2),
                        if (cursor.isNull(3)) null else cursor.getInt(3), cursor.getString(4),
                        cursor.getLong(5), cursor.getLong(6),
                    )
                }
            }
            overlapping.forEach { entry ->
                val left = entry.start < windowStart
                val right = entry.end > windowEnd
                when {
                    left -> {
                        val values = ContentValues().apply { put("end_ms", windowStart) }
                        db.update("manual_entries", values, "id = ?", arrayOf(entry.id.toString()))
                        if (right) {
                            val remainder = ContentValues().apply {
                                put("start_ms", windowEnd)
                                put("end_ms", entry.end)
                                if (entry.face == null) putNull("face") else put("face", entry.face)
                                put("name", entry.name)
                                put("priority", entry.priority)
                                put("group_id", entry.group)
                            }
                            db.insertOrThrow("manual_entries", null, remainder)
                        }
                    }
                    right -> db.update(
                        "manual_entries", ContentValues().apply { put("start_ms", windowEnd) },
                        "id = ?", arrayOf(entry.id.toString()),
                    )
                    else -> db.delete("manual_entries", "id = ?", arrayOf(entry.id.toString()))
                }
            }
            db.update(
                "events", ContentValues().apply { put("deleted", 1) },
                "deleted = 0 AND timestamp_ms >= ? AND timestamp_ms < ?",
                arrayOf(windowStart.toString(), windowEnd.toString()),
            )
            if (redundantEnd) {
                db.update(
                    "events", ContentValues().apply { put("deleted", 1) },
                    "deleted = 0 AND timestamp_ms = ?", arrayOf(windowEnd.toString()),
                )
            }
            fun insert(time: Long, item: ReportAction) {
                val values = ContentValues().apply {
                    put("sequence", nextSyntheticSequence(db))
                    put("face", item.face ?: NO_FACE)
                    put("timestamp_ms", time)
                    put("face_name", item.name)
                    putNull("physical_face")
                }
                db.insertOrThrow("events", null, values)
            }
            var underlying = beforeWindow
            fun changeAt(time: Long, item: ReportAction) {
                if (underlying != item) {
                    insert(time, item)
                    underlying = item
                }
            }
            if (start > current.startMillis) changeAt(current.startMillis, current.previous)
            changeAt(start, action)
            if (actualEnd < current.endMillis) changeAt(actualEnd, current.next)
            if (!current.ongoing && !eventAtEnd) {
                changeAt(windowEnd, actionOf(restore))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    internal fun deleteRecordedAction(sequence: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            fun readEvent(selection: String, args: Array<String>, order: String): DiceEvent? =
                db.query(
                    "events", arrayOf("sequence", "face", "timestamp_ms", "face_name"),
                    "deleted = 0 AND ($selection)", args, null, null, order, "1",
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        DiceEvent(cursor.getLong(0), cursor.getInt(1), cursor.getLong(2), cursor.getString(3))
                    } else {
                        null
                    }
                }

            fun neighbor(event: DiceEvent, forward: Boolean): DiceEvent? {
                val op = if (forward) ">" else "<"
                val order = if (forward) "ASC" else "DESC"
                val time = event.timestampMillis.toString()
                return readEvent(
                    "timestamp_ms $op ? OR (timestamp_ms = ? AND sequence $op ?)",
                    arrayOf(time, time, event.sequence.toString()),
                    "timestamp_ms $order, sequence $order",
                )
            }

            fun markDeleted(event: DiceEvent) {
                val values = ContentValues().apply { put("deleted", 1) }
                if (db.update("events", values, "sequence = ? AND deleted = 0", arrayOf(event.sequence.toString())) != 1) {
                    throw SQLiteException("Could not delete recorded event")
                }
            }

            val selected = readEvent("sequence = ?", arrayOf(sequence.toString()), "sequence ASC")
                ?: throw SQLiteException("Recorded event not found")
            fun sameAction(left: DiceEvent, right: DiceEvent): Boolean =
                left.face == right.face && left.faceName == right.faceName

            var first = selected
            var previous = neighbor(first, forward = false)
            while (previous != null && sameAction(previous, selected)) {
                first = previous
                previous = neighbor(first, forward = false)
            }
            var current: DiceEvent? = first
            while (current != null && sameAction(current, selected)) {
                val next = neighbor(current, forward = true)
                markDeleted(current)
                current = next
            }
            while (current != null && previous != null && current.face == previous.face) {
                val next = neighbor(current, forward = true)
                markDeleted(current)
                current = next
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    internal fun manualEntries(startMillis: Long, endMillis: Long): List<ManualReportEntry> {
        val entries = mutableListOf<ManualReportEntry>()
        readableDatabase.query(
            "manual_entries",
            arrayOf("COALESCE(group_id, id)", "start_ms", "end_ms", "face", "name", "COALESCE(priority, id)"),
            "start_ms < ? AND end_ms > ?",
            arrayOf(endMillis.toString(), startMillis.toString()),
            null,
            null,
            "COALESCE(priority, id) ASC, id ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                entries += ManualReportEntry(
                    id = cursor.getLong(0),
                    startMillis = cursor.getLong(1),
                    endMillis = cursor.getLong(2),
                    action = ReportAction(if (cursor.isNull(3)) null else cursor.getInt(3), cursor.getString(4)),
                    priority = cursor.getLong(5),
                )
            }
        }
        return entries
    }

    internal fun saveManualEntry(startMillis: Long, endMillis: Long, face: Int?, customName: String?) {
        require(startMillis < endMillis)
        require(face == null || face in 1 until OFF_FACE)
        require(face != null || !customName.isNullOrBlank())
        val values = ContentValues().apply {
            put("start_ms", startMillis)
            put("end_ms", endMillis)
            if (face == null) putNull("face") else put("face", face)
            put("name", if (face == null) customName!!.trim() else faceName(face, startMillis))
        }
        writableDatabase.insertOrThrow("manual_entries", null, values)
    }

    internal fun deleteManualEntry(id: Long) {
        if (writableDatabase.delete("manual_entries", "COALESCE(group_id, id) = CAST(? AS INTEGER)", arrayOf(id.toString())) < 1) {
            throw SQLiteException("Could not delete manual entry")
        }
    }
}
