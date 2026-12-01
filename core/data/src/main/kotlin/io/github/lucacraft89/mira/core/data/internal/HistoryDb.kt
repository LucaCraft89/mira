// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.lucacraft89.mira.core.data.internal

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import io.github.lucacraft89.mira.core.data.HistoryEntry
import io.github.lucacraft89.mira.core.data.HistorySource
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "history",
    indices = [Index(value = ["text"], unique = true), Index(value = ["pinned", "lastSeenMs"])],
)
internal data class HistoryRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val format: String,
    val type: String,
    val source: String,
    val title: String?,
    val notes: String?,
    val pinned: Boolean,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val timesSeen: Int,
)

/**
 * Standalone (non external-content) FTS4 table whose rowid equals `history.id`. It is maintained by hand
 * in [HistoryDao.reindex] precisely so that sensitive entries can be indexed differently from what they
 * store: an external-content table would index the raw `text` column of every row, Wi-Fi passwords included.
 */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "history_fts")
internal data class HistoryFts(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val text: String,
    val title: String,
    val notes: String,
)

/** Ledger of pending-log record ids already merged: makes replay after a crash a no-op. */
@Entity(tableName = "pending_applied")
internal data class AppliedPending(@PrimaryKey val id: String)

internal fun HistoryRow.toEntry() = HistoryEntry(
    id = id, text = text, format = format, type = type,
    source = runCatching { HistorySource.valueOf(source) }.getOrDefault(HistorySource.Scanned),
    title = title, notes = notes, pinned = pinned,
    firstSeenMs = firstSeenMs, lastSeenMs = lastSeenMs, timesSeen = timesSeen,
)

internal fun HistoryEntry.toRow() = HistoryRow(
    id = id, text = text, format = format, type = type, source = source.name,
    title = title, notes = notes, pinned = pinned,
    firstSeenMs = firstSeenMs, lastSeenMs = lastSeenMs, timesSeen = timesSeen,
)

internal fun HistoryEntry.toExport() = ExportEntry(
    text = text, format = format, type = type, source = source.name, title = title, notes = notes,
    pinned = pinned, firstSeenMs = firstSeenMs, lastSeenMs = lastSeenMs, timesSeen = timesSeen,
)

internal fun ExportEntry.toEntry() = HistoryEntry(
    id = 0, text = text, format = format, type = type,
    source = runCatching { HistorySource.valueOf(source) }.getOrDefault(HistorySource.Scanned),
    title = title, notes = notes, pinned = pinned,
    firstSeenMs = firstSeenMs, lastSeenMs = lastSeenMs, timesSeen = timesSeen.coerceAtLeast(1),
)

@Dao
internal abstract class HistoryDao {
    @Query("SELECT * FROM history ORDER BY pinned DESC, lastSeenMs DESC, id DESC")
    abstract fun observeAll(): Flow<List<HistoryRow>>

    @Query(
        "SELECT * FROM history WHERE id IN (SELECT rowid FROM history_fts WHERE history_fts MATCH :match) " +
            "ORDER BY pinned DESC, lastSeenMs DESC, id DESC",
    )
    abstract fun observeSearch(match: String): Flow<List<HistoryRow>>

    @Query("SELECT * FROM history ORDER BY pinned DESC, lastSeenMs DESC, id DESC")
    abstract suspend fun all(): List<HistoryRow>

    @Query("SELECT * FROM history WHERE id = :id")
    abstract suspend fun byId(id: Long): HistoryRow?

    @Query("SELECT * FROM history WHERE text = :text LIMIT 1")
    abstract suspend fun byText(text: String): HistoryRow?

    @Insert
    abstract suspend fun insert(row: HistoryRow): Long

    @Update
    abstract suspend fun update(row: HistoryRow)

    @Query("DELETE FROM history WHERE id = :id")
    abstract suspend fun deleteRow(id: Long)

    @Query("DELETE FROM history")
    abstract suspend fun deleteAllRows()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertFts(fts: HistoryFts)

    @Query("DELETE FROM history_fts WHERE rowid = :id")
    abstract suspend fun deleteFts(id: Long)

    @Query("DELETE FROM history_fts")
    abstract suspend fun deleteAllFts()

    @Query("SELECT COUNT(*) FROM pending_applied WHERE id = :id")
    abstract suspend fun appliedCount(id: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun markApplied(a: AppliedPending)

    @Query("DELETE FROM pending_applied WHERE id IN (:ids)")
    abstract suspend fun deleteApplied(ids: List<String>)

    suspend fun reindex(row: HistoryRow) {
        val f = FtsPolicy.indexedFields(row.type, row.text, row.title, row.notes)
        upsertFts(HistoryFts(row.id, f.text, f.title, f.notes))
    }

    @Transaction
    open suspend fun recordScan(text: String, format: String, type: String, source: String, atMs: Long) {
        val existing = byText(text)
        if (existing == null) {
            val row = HistoryRow(
                text = text, format = format, type = type, source = source, title = null, notes = null,
                pinned = false, firstSeenMs = atMs, lastSeenMs = atMs, timesSeen = 1,
            )
            reindex(row.copy(id = insert(row)))
        } else {
            val bumped = HistoryMerge.bumpOnScan(existing.toEntry(), atMs).toRow()
            update(bumped)
        }
    }

    @Transaction
    open suspend fun applyPending(records: List<PendingRecord>) {
        for (r in records) {
            if (appliedCount(r.id) > 0) continue
            recordScan(r.text, r.format, r.type, r.source, r.atMs)
            markApplied(AppliedPending(r.id))
        }
    }

    @Transaction
    open suspend fun mutate(id: Long, change: (HistoryRow) -> HistoryRow) {
        val row = byId(id) ?: return
        val updated = change(row)
        update(updated)
        reindex(updated)
    }

    @Transaction
    open suspend fun delete(id: Long) {
        deleteRow(id)
        deleteFts(id)
    }

    @Transaction
    open suspend fun clear() {
        deleteAllRows()
        deleteAllFts()
    }

    /** Returns (added, merged). */
    @Transaction
    open suspend fun importEntries(entries: List<ExportEntry>): Pair<Int, Int> {
        var added = 0
        var merged = 0
        for (e in entries) {
            if (RecordPolicy.isRejected(e.text, e.type)) continue
            val existing = byText(e.text)
            if (existing == null) {
                val row = e.toEntry().toRow()
                reindex(row.copy(id = insert(row)))
                added++
            } else {
                val m = HistoryMerge.mergeImported(existing.toEntry(), e.toEntry().copy(id = existing.id)).toRow()
                update(m)
                reindex(m)
                merged++
            }
        }
        return added to merged
    }
}

@Database(
    entities = [HistoryRow::class, HistoryFts::class, AppliedPending::class],
    version = 1,
    exportSchema = true,
)
internal abstract class HistoryDatabase : RoomDatabase() {
    abstract fun dao(): HistoryDao
}
