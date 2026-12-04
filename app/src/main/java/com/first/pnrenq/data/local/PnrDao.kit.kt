
package com.first.pnrenq.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.first.pnrenq.domain.validation.isValidPnr
import kotlinx.coroutines.flow.Flow

data class PnrWithPassengers(
    @androidx.room.Embedded
    val pnr: SavedPnrEntity,

    @androidx.room.Relation(
        parentColumn = "pnrNumber",
        entityColumn = "pnrNumber"
    )
    val passengers: List<PassengerEntity>
)

@Dao
abstract class PnrDao {

    // Complete snapshot access for persistence and migration operations.

    @Transaction
    @Query("""
        SELECT * FROM saved_pnrs
        ORDER BY lastCheckedAtMillis DESC
    """)
    abstract fun observeAll(): Flow<List<PnrWithPassengers>>

    @Transaction
    @Query("""
        SELECT * FROM saved_pnrs
        WHERE pnrNumber = :pnr
        LIMIT 1
    """)
    abstract fun observeByPnr(
        pnr: String
    ): Flow<PnrWithPassengers?>

    @Transaction
    @Query("""
        SELECT * FROM saved_pnrs
        WHERE pnrNumber = :pnr
        LIMIT 1
    """)
    abstract suspend fun getByPnr(
        pnr: String
    ): PnrWithPassengers?

    // Application-facing access excludes Archive and Bin.

    @Transaction
    @Query("""
        SELECT * FROM saved_pnrs
        WHERE NOT EXISTS (
            SELECT 1
            FROM pnr_lifecycle
            WHERE pnr_lifecycle.pnrNumber =
                saved_pnrs.pnrNumber
        )
        ORDER BY lastCheckedAtMillis DESC
    """)
    abstract fun observeActive():
            Flow<List<PnrWithPassengers>>

    @Transaction
    @Query("""
        SELECT * FROM saved_pnrs
        WHERE pnrNumber = :pnr
            AND NOT EXISTS (
                SELECT 1
                FROM pnr_lifecycle
                WHERE pnr_lifecycle.pnrNumber =
                    saved_pnrs.pnrNumber
            )
        LIMIT 1
    """)
    abstract fun observeActiveByPnr(
        pnr: String
    ): Flow<PnrWithPassengers?>

    @Transaction
    @Query("""
        SELECT * FROM saved_pnrs
        WHERE pnrNumber = :pnr
            AND NOT EXISTS (
                SELECT 1
                FROM pnr_lifecycle
                WHERE pnr_lifecycle.pnrNumber =
                    saved_pnrs.pnrNumber
            )
        LIMIT 1
    """)
    abstract suspend fun getActiveByPnr(
        pnr: String
    ): PnrWithPassengers?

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
        SELECT createdAtMillis FROM saved_pnrs
        WHERE pnrNumber = :pnr
        LIMIT 1
    """)
    abstract suspend fun getCreatedAt(
        pnr: String
    ): Long?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertPnr(
        pnr: SavedPnrEntity
    )

    @Update(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun updatePnr(
        pnr: SavedPnrEntity
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertPassengers(
        passengers: List<PassengerEntity>
    )

    @Query("""
        SELECT * FROM passengers
        WHERE pnrNumber = :pnr
        ORDER BY passengerIndex
    """)
    protected abstract suspend fun getPassengers(pnr: String): List<PassengerEntity>

    @Query("""
        DELETE FROM passengers
        WHERE pnrNumber = :pnr
    """)
    protected abstract suspend fun deletePassengers(
        pnr: String
    )

    @Query("""
        DELETE FROM saved_pnrs
        WHERE pnrNumber = :pnr
    """)
    abstract suspend fun deleteByPnr(
        pnr: String
    )

    /**
     * Temporary compatibility operation for the existing Delete UI.
     *
     * Unlike the raw deletion method, this cannot remove a
     * reservation currently in Archive or Bin.
     *
     * The application will switch to soft deletion when
     * the recovery interface is connected.
     */
    @Query("""
        DELETE FROM saved_pnrs
        WHERE pnrNumber = :pnr
            AND NOT EXISTS (
                SELECT 1
                FROM pnr_lifecycle
                WHERE pnr_lifecycle.pnrNumber =
                    saved_pnrs.pnrNumber
            )
    """)
    abstract suspend fun deleteActiveByPnr(
        pnr: String
    ): Int

    @Transaction
    open suspend fun savePnr(
        pnr: SavedPnrEntity,
        passengers: List<PassengerEntity>
    ) {
        validateSnapshot(pnr, passengers)

        val originalCreatedAt =
            getCreatedAt(pnr.pnrNumber)

        writeSnapshot(
            pnr,
            passengers,
            originalCreatedAt
        )
    }

    /** Never insert a record that was deleted before this transaction. */
    @Transaction
    open suspend fun savePnrIfExists(
        pnr: SavedPnrEntity,
        passengers: List<PassengerEntity>
    ): Boolean {
        validateSnapshot(pnr, passengers)

        val originalCreatedAt =
            getCreatedAt(pnr.pnrNumber) ?: return false

        writeSnapshot(
            pnr,
            passengers,
            originalCreatedAt
        )

        return true
    }

    /**
     * Application-facing save operation.
     *
     * A new reservation can be inserted, and an existing
     * active reservation can be updated.
     *
     * Archived and trashed reservations must be recovered
     * explicitly before an application-facing save.
     */
    @Transaction
    open suspend fun saveActivePnr(
        pnr: SavedPnrEntity,
        passengers: List<PassengerEntity>
    ): Boolean {
        validateSnapshot(pnr, passengers)

        if (getLifecycle(pnr.pnrNumber) != null) {
            return false
        }

        val originalCreatedAt =
            getCreatedAt(pnr.pnrNumber)

        writeSnapshot(
            pnr,
            passengers,
            originalCreatedAt
        )

        return true
    }

    /**
     * Refresh only an existing active reservation.
     *
     * The lifecycle check and complete snapshot update
     * run inside the same Room transaction.
     */
    @Transaction
    open suspend fun saveActivePnrIfExists(
        pnr: SavedPnrEntity,
        passengers: List<PassengerEntity>
    ): Boolean {
        validateSnapshot(pnr, passengers)

        if (getLifecycle(pnr.pnrNumber) != null) {
            return false
        }

        val originalCreatedAt =
            getCreatedAt(pnr.pnrNumber) ?: return false

        writeSnapshot(
            pnr,
            passengers,
            originalCreatedAt
        )

        return true
    }

    private fun validateSnapshot(
        pnr: SavedPnrEntity,
        passengers: List<PassengerEntity>
    ) {
        require(isValidPnr(pnr.pnrNumber)) {
            "Invalid PNR number"
        }

        require(
            passengers.all {
                it.pnrNumber == pnr.pnrNumber
            }
        ) {
            "All passengers must belong to the supplied PNR"
        }

        require(
            passengers.all {
                it.passengerIndex > 0
            }
        ) {
            "Passenger indices must be positive"
        }

        require(
            passengers.map { it.passengerIndex }
                .distinct().size == passengers.size
        ) {
            "Duplicate passenger indices are not allowed"
        }
    }

    // Called only within transactional save operations.
    private suspend fun writeSnapshot(
        pnr: SavedPnrEntity,
        passengers: List<PassengerEntity>,
        originalCreatedAt: Long?
    ) {
        if (originalCreatedAt == null) {
            insertPnr(pnr)
        } else {
            check(
                updatePnr(
                    pnr.copy(
                        createdAtMillis = originalCreatedAt
                    )
                ) == 1
            )
            // Callers supplying explicit IDs keep the original insert semantics.
            if (passengers.none { it.passengerId != 0L }) {
                val existing = getPassengers(pnr.pnrNumber)
                if (existing.map { it.copy(passengerId = 0) } == passengers.sortedBy { it.passengerIndex }) {
                    return
                }
            }
            deletePassengers(pnr.pnrNumber)
        }

        if (passengers.isNotEmpty()) {
            insertPassengers(passengers)
        }
    }
}
