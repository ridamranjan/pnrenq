package com.first.pnrenq.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/**
 * Lifecycle metadata for a saved reservation.
 *
 * No row:
 *     Active reservation.
 *
 * archivedAtMillis only:
 *     Archived reservation.
 *
 * trashedAtMillis only:
 *     Trashed reservation originally from Home.
 *
 * Both timestamps:
 *     Trashed reservation originally from Archive.
 *
 * Keeping lifecycle information separate from the saved snapshot
 * prevents ordinary snapshot updates from overwriting its location.
 */
@Entity(
    tableName = "pnr_lifecycle",
    foreignKeys = [
        ForeignKey(
            entity = SavedPnrEntity::class,
            parentColumns = ["pnrNumber"],
            childColumns = ["pnrNumber"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class PnrLifecycleEntity(
    @PrimaryKey
    val pnrNumber: String,
    val archivedAtMillis: Long? = null,
    val trashedAtMillis: Long? = null
)

/**
 * Lightweight projection used by the Archive and Bin screens.
 *
 * Passenger data, reservation statuses and fare information are
 * intentionally excluded from this projection.
 */
data class StoredPnrSummary(
    val pnrNumber: String,
    val trainNumber: String,
    val trainName: String,
    val journeyDate: String,
    val fromStation: String,
    val toStation: String,
    val archivedAtMillis: Long?,
    val trashedAtMillis: Long?
)