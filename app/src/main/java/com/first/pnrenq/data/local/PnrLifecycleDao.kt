package com.first.pnrenq.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.first.pnrenq.domain.validation.isValidPnr
import kotlinx.coroutines.flow.Flow

@Dao
abstract class PnrLifecycleDao {

    /**
     * Observe archived reservations without loading passenger data.
     *
     * Reservations currently in the Bin are excluded even if they
     * were previously archived.
     */
    @Query("""
        SELECT
            s.pnrNumber,
            s.trainNumber,
            s.trainName,
            s.journeyDate,
            s.fromStation,
            s.toStation,
            l.archivedAtMillis,
            l.trashedAtMillis
        FROM pnr_lifecycle AS l
        INNER JOIN saved_pnrs AS s
            ON s.pnrNumber = l.pnrNumber
        WHERE l.trashedAtMillis IS NULL
            AND l.archivedAtMillis IS NOT NULL
        ORDER BY
            l.archivedAtMillis DESC,
            s.pnrNumber
    """)
    abstract fun observeArchived():
            Flow<List<StoredPnrSummary>>

    /**
     * Observe trashed reservations without loading passenger data.
     */
    @Query("""
        SELECT
            s.pnrNumber,
            s.trainNumber,
            s.trainName,
            s.journeyDate,
            s.fromStation,
            s.toStation,
            l.archivedAtMillis,
            l.trashedAtMillis
        FROM pnr_lifecycle AS l
        INNER JOIN saved_pnrs AS s
            ON s.pnrNumber = l.pnrNumber
        WHERE l.trashedAtMillis IS NOT NULL
        ORDER BY
            l.trashedAtMillis DESC,
            s.pnrNumber
    """)
    abstract fun observeBin():
            Flow<List<StoredPnrSummary>>

    @Query("""
        SELECT COUNT(*)
        FROM pnr_lifecycle
        WHERE archivedAtMillis IS NOT NULL
            AND trashedAtMillis IS NULL
    """)
    abstract fun observeArchiveCount(): Flow<Int>

    @Query("""
        SELECT COUNT(*)
        FROM pnr_lifecycle
        WHERE trashedAtMillis IS NOT NULL
    """)
    abstract fun observeBinCount(): Flow<Int>

    /**
     * The earliest trash timestamp is used by the future retention
     * scheduler to determine the next cleanup boundary.
     */
    @Query("""
        SELECT MIN(trashedAtMillis)
        FROM pnr_lifecycle
        WHERE trashedAtMillis IS NOT NULL
    """)
    abstract fun observeOldestTrashTime(): Flow<Long?>

    @Query("""
        SELECT *
        FROM pnr_lifecycle
        WHERE pnrNumber = :pnr
        LIMIT 1
    """)
    abstract suspend fun getLifecycle(
        pnr: String
    ): PnrLifecycleEntity?

    @Query("""
        SELECT EXISTS(
            SELECT 1
            FROM saved_pnrs
            WHERE pnrNumber = :pnr
        )
    """)
    protected abstract suspend fun savedPnrExists(
        pnr: String
    ): Boolean

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertLifecycle(
        lifecycle: PnrLifecycleEntity
    )

    @Query("""
        UPDATE pnr_lifecycle
        SET trashedAtMillis = :nowMillis
        WHERE pnrNumber = :pnr
            AND archivedAtMillis IS NOT NULL
            AND trashedAtMillis IS NULL
    """)
    protected abstract suspend fun trashArchivedRecord(
        pnr: String,
        nowMillis: Long
    ): Int

    @Query("""
        DELETE FROM pnr_lifecycle
        WHERE pnrNumber = :pnr
            AND archivedAtMillis IS NOT NULL
            AND trashedAtMillis IS NULL
    """)
    protected abstract suspend fun removeArchiveMarker(
        pnr: String
    ): Int

    @Query("""
        DELETE FROM pnr_lifecycle
        WHERE pnrNumber = :pnr
            AND trashedAtMillis IS NOT NULL
    """)
    protected abstract suspend fun removeTrashMarker(
        pnr: String
    ): Int

    @Query("""
        UPDATE pnr_lifecycle
        SET archivedAtMillis = COALESCE(archivedAtMillis, :nowMillis),
            trashedAtMillis = NULL
        WHERE pnrNumber = :pnr
            AND trashedAtMillis IS NOT NULL
    """)
    protected abstract suspend fun restoreTrashToArchive(
        pnr: String,
        nowMillis: Long
    ): Int

    /**
     * Move an active reservation into Archive.
     *
     * Existing archived or trashed reservations are not modified.
     * Returns false for a missing reservation or an invalid transition.
     */
    @Transaction
    open suspend fun archive(
        pnr: String,
        nowMillis: Long
    ): Boolean {
        validatePnr(pnr)
        validateTimestamp(nowMillis)

        if (!savedPnrExists(pnr)) {
            return false
        }

        if (getLifecycle(pnr) != null) {
            return false
        }

        insertLifecycle(
            PnrLifecycleEntity(
                pnrNumber = pnr,
                archivedAtMillis = nowMillis
            )
        )

        return true
    }

    /**
     * Move a reservation into the Bin.
     *
     * The caller must identify whether the operation originated
     * from Archive or from the active reservation list.
     *
     * This prevents an outdated screen action from deleting a
     * reservation that has already moved to another location.
     *
     * Repeated delete operations do not reset the trash timestamp.
     */
    @Transaction
    open suspend fun moveToBin(
        pnr: String,
        nowMillis: Long,
        fromArchive: Boolean = false
    ): Boolean {
        validatePnr(pnr)
        validateTimestamp(nowMillis)

        if (!savedPnrExists(pnr)) {
            return false
        }

        val lifecycle = getLifecycle(pnr)

        if (fromArchive) {
            if (
                lifecycle?.archivedAtMillis == null ||
                lifecycle.trashedAtMillis != null
            ) {
                return false
            }

            return trashArchivedRecord(
                pnr = pnr,
                nowMillis = nowMillis
            ) == 1
        }

        // Only a genuinely active reservation can be trashed
        // through an action originating from Home or Details.
        if (lifecycle != null) {
            return false
        }

        insertLifecycle(
            PnrLifecycleEntity(
                pnrNumber = pnr,
                trashedAtMillis = nowMillis
            )
        )

        return true
    }

    /**
     * Restore an archived reservation to the active list.
     *
     * A reservation currently in the Bin cannot be recovered
     * through an outdated Archive action.
     */
    @Transaction
    open suspend fun recoverArchived(
        pnr: String
    ): Boolean {
        validatePnr(pnr)

        return removeArchiveMarker(pnr) == 1
    }

    /**
     * Restore a trashed reservation to the chosen destination.
     * If no destination is specified, restore its previous location.
     */
    @Transaction
    open suspend fun recoverFromBin(
        pnr: String,
        toArchive: Boolean? = null,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        validatePnr(pnr)

        val lifecycle =
            getLifecycle(pnr) ?: return false

        if (lifecycle.trashedAtMillis == null) {
            return false
        }

        val archive = toArchive ?: (lifecycle.archivedAtMillis != null)
        return if (archive) {
            restoreTrashToArchive(pnr, nowMillis) == 1
        } else {
            removeTrashMarker(pnr) == 1
        }
    }

    /**
     * Permanently delete one reservation only if it remains in Bin.
     *
     * Foreign-key cascades remove its passengers and lifecycle row.
     * Active and archived reservations cannot be removed by this query.
     */
    @Query("""
        DELETE FROM saved_pnrs
        WHERE pnrNumber = :pnr
            AND pnrNumber IN (
                SELECT pnrNumber
                FROM pnr_lifecycle
                WHERE trashedAtMillis IS NOT NULL
            )
    """)
    protected abstract suspend fun deleteTrashedRecord(
        pnr: String
    ): Int

    @Transaction
    open suspend fun deletePermanently(
        pnr: String
    ): Boolean {
        validatePnr(pnr)

        return deleteTrashedRecord(pnr) == 1
    }

    /**
     * Permanently remove every reservation currently in Bin.
     *
     * The returned value is the number of deleted reservations,
     * not the number of cascaded passenger rows.
     *
     * The caller must obtain explicit user confirmation.
     */
    @Query("""
        DELETE FROM saved_pnrs
        WHERE pnrNumber IN (
            SELECT pnrNumber
            FROM pnr_lifecycle
            WHERE trashedAtMillis IS NOT NULL
        )
    """)
    abstract suspend fun clearBin(): Int

    /**
     * Remove only trashed reservations at or before the supplied
     * retention cutoff.
     *
     * An item becomes eligible at the exact expiration boundary.
     *
     * The retention policy and cutoff calculation are deliberately
     * handled outside the DAO.
     */
    @Query("""
        DELETE FROM saved_pnrs
        WHERE pnrNumber IN (
            SELECT pnrNumber
            FROM pnr_lifecycle
            WHERE trashedAtMillis IS NOT NULL
                AND trashedAtMillis <= :cutoffMillis
        )
    """)
    abstract suspend fun purgeExpired(
        cutoffMillis: Long
    ): Int

    /**
     * Count reservations that would become eligible for deletion
     * under a proposed retention setting.
     *
     * This supports confirmation before shortening retention.
     */
    @Query("""
        SELECT COUNT(*)
        FROM pnr_lifecycle
        WHERE trashedAtMillis IS NOT NULL
            AND trashedAtMillis <= :cutoffMillis
    """)
    abstract suspend fun countExpired(
        cutoffMillis: Long
    ): Int

    private fun validatePnr(
        pnr: String
    ) {
        require(isValidPnr(pnr)) {
            "Invalid PNR number"
        }
    }

    private fun validateTimestamp(
        millis: Long
    ) {
        require(millis >= 0L) {
            "Lifecycle timestamp must not be negative"
        }
    }
}
