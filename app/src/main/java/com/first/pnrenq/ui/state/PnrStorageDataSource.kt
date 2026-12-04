package com.first.pnrenq.ui.state

import com.first.pnrenq.data.local.BinRetentionPreferences
import com.first.pnrenq.data.local.PnrLifecycleDao
import com.first.pnrenq.data.local.StoredPnrSummary
import com.first.pnrenq.domain.time.BinRetention
import kotlinx.coroutines.flow.Flow

internal interface PnrStorageDataSource {

    fun observeArchived():
            Flow<List<StoredPnrSummary>>

    fun observeBin():
            Flow<List<StoredPnrSummary>>

    fun observeOldestTrashTime():
            Flow<Long?>

    suspend fun readRetention():
            BinRetention

    suspend fun writeRetention(
        value: BinRetention
    ): Boolean

    suspend fun matches(
        item: StoredPnrSummary
    ): Boolean

    suspend fun archive(
        pnr: String,
        nowMillis: Long
    ): Boolean

    suspend fun moveToBin(
        pnr: String,
        nowMillis: Long,
        fromArchive: Boolean
    ): Boolean

    suspend fun recoverArchived(
        pnr: String
    ): Boolean

    suspend fun recoverFromBin(
        pnr: String,
        toArchive: Boolean,
        nowMillis: Long
    ): Boolean

    suspend fun deletePermanently(
        pnr: String
    ): Boolean

    suspend fun clearBin(): Int

    suspend fun purgeExpired(
        cutoffMillis: Long
    ): Int
}

internal class LocalPnrStorageDataSource(
    private val dao: PnrLifecycleDao,
    private val preferences: BinRetentionPreferences
) : PnrStorageDataSource {

    override fun observeArchived() =
        dao.observeArchived()

    override fun observeBin() =
        dao.observeBin()

    override fun observeOldestTrashTime() =
        dao.observeOldestTrashTime()

    override suspend fun readRetention() =
        preferences.read()

    override suspend fun writeRetention(
        value: BinRetention
    ) = preferences.write(value)

    /**
     * Check the lifecycle timestamps associated with
     * the card or confirmation dialog.
     *
     * This protects against ordinary stale actions
     * within the shared storage controller.
     */
    override suspend fun matches(
        item: StoredPnrSummary
    ): Boolean {
        val current =
            dao.getLifecycle(item.pnrNumber)
                ?: return false

        return current.archivedAtMillis ==
                item.archivedAtMillis &&
                current.trashedAtMillis ==
                item.trashedAtMillis
    }

    override suspend fun archive(
        pnr: String,
        nowMillis: Long
    ) = dao.archive(
        pnr,
        nowMillis
    )

    override suspend fun moveToBin(
        pnr: String,
        nowMillis: Long,
        fromArchive: Boolean
    ) = dao.moveToBin(
        pnr,
        nowMillis,
        fromArchive
    )

    override suspend fun recoverArchived(
        pnr: String
    ) = dao.recoverArchived(pnr)

    override suspend fun recoverFromBin(
        pnr: String,
        toArchive: Boolean,
        nowMillis: Long
    ) = dao.recoverFromBin(pnr, toArchive, nowMillis)

    override suspend fun deletePermanently(
        pnr: String
    ) = dao.deletePermanently(pnr)

    override suspend fun clearBin() =
        dao.clearBin()

    override suspend fun purgeExpired(
        cutoffMillis: Long
    ) = dao.purgeExpired(cutoffMillis)
}
