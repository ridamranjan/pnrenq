
package com.first.pnrenq.data.local

import com.first.pnrenq.domain.model.PnrInfo
import com.first.pnrenq.domain.validation.isValidPnr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal data class SavedPnrReadResult(
    val pnrs: List<PnrInfo>,
    val unreadablePnrs: List<String>
)

class LocalPnrRepository(
    private val dao: PnrDao
) {

    // Complete storage access retained for persistence operations.

    fun observeAll(): Flow<List<PnrInfo>> =
        observeAllWithIssues()
            .map { it.pnrs }
            .distinctUntilChanged()

    internal fun observeAllWithIssues():
            Flow<SavedPnrReadResult> =
        mapReadResults(dao.observeAll())

    // Application-facing access.

    fun observeActive(): Flow<List<PnrInfo>> =
        observeActiveWithIssues()
            .map { it.pnrs }
            .distinctUntilChanged()

    internal fun observeActiveWithIssues():
            Flow<SavedPnrReadResult> =
        mapReadResults(dao.observeActive())

    /**
     * Preserve the existing bounded snapshot mapping,
     * unreadable-record isolation and equivalent-result
     * suppression for both query types.
     */
    private fun mapReadResults(
        source: Flow<List<PnrWithPassengers>>
    ): Flow<SavedPnrReadResult> =
        source.mapSavedSnapshots(
            keyOf = { it.pnr.pnrNumber },

            mapRow = { record ->
                record.pnr.pnrNumber to
                        record.toDomainOrNull()
            },

            assemble = { rows ->
                val readable =
                    ArrayList<PnrInfo>(rows.size)

                val unreadable =
                    mutableListOf<String>()

                for ((number, pnr) in rows) {
                    if (pnr == null) {
                        unreadable.add(number)
                    } else {
                        readable.add(pnr)
                    }
                }

                SavedPnrReadResult(
                    readable,
                    unreadable
                )
            }
        ).flowOn(Dispatchers.Default)

    fun observeByPnr(
        pnr: String
    ): Flow<PnrInfo?> {
        validatePnrNumber(pnr)

        return mapSingleRecord(
            dao.observeByPnr(pnr)
        )
    }

    fun observeActiveByPnr(
        pnr: String
    ): Flow<PnrInfo?> {
        validatePnrNumber(pnr)

        return mapSingleRecord(
            dao.observeActiveByPnr(pnr)
        )
    }

    private fun mapSingleRecord(
        source: Flow<PnrWithPassengers?>
    ): Flow<PnrInfo?> =
        source
            .distinctUntilChanged()
            .map { it?.toDomainOrNull() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    /**
     * Complete snapshot access.
     *
     * Null means absent or unreadable.
     */
    suspend fun getByPnr(
        pnr: String
    ): PnrInfo? {
        validatePnrNumber(pnr)

        val record =
            dao.getByPnr(pnr) ?: return null

        return withContext(Dispatchers.Default) {
            record.toDomainOrNull()
        }
    }

    /**
     * Active-only snapshot access.
     *
     * Null may represent a missing, unreadable,
     * archived or trashed reservation.
     */
    suspend fun getActiveByPnr(
        pnr: String
    ): PnrInfo? {
        validatePnrNumber(pnr)

        val record =
            dao.getActiveByPnr(pnr) ?: return null

        return withContext(Dispatchers.Default) {
            record.toDomainOrNull()
        }
    }

    suspend fun getLifecycle(
        pnr: String
    ): PnrLifecycleEntity? {
        validatePnrNumber(pnr)

        return dao.getLifecycle(pnr)
    }

    suspend fun save(pnr: PnrInfo) {
        validate(pnr)

        dao.savePnr(
            pnr = pnr.toSavedEntity(),
            passengers = pnr.toPassengerEntities()
        )
    }

    suspend fun saveIfExists(
        pnr: PnrInfo
    ): Boolean {
        validate(pnr)

        return dao.savePnrIfExists(
            pnr = pnr.toSavedEntity(),
            passengers = pnr.toPassengerEntities()
        )
    }

    /**
     * Save a new or existing active reservation.
     *
     * False indicates that lifecycle metadata
     * prevents this write.
     */
    suspend fun saveActive(
        pnr: PnrInfo
    ): Boolean {
        validate(pnr)

        return dao.saveActivePnr(
            pnr = pnr.toSavedEntity(),
            passengers = pnr.toPassengerEntities()
        )
    }

    /**
     * Update an existing active reservation only.
     *
     * False indicates a missing or non-active record.
     */
    suspend fun saveActiveIfExists(
        pnr: PnrInfo
    ): Boolean {
        validate(pnr)

        return dao.saveActivePnrIfExists(
            pnr = pnr.toSavedEntity(),
            passengers = pnr.toPassengerEntities()
        )
    }

    private fun validatePnrNumber(
        pnr: String
    ) {
        require(isValidPnr(pnr)) {
            "Invalid PNR number"
        }
    }

    private fun validate(pnr: PnrInfo) {
        require(isValidPnr(pnr.pnrNumber)) {
            "PNR must contain exactly 10 digits"
        }

        val passengerIndices = pnr.passengers.map {
            it.index
        }

        require(passengerIndices.all { it > 0 }) {
            "Passenger indices must be positive"
        }

        require(
            passengerIndices.distinct().size ==
                    passengerIndices.size
        ) {
            "Duplicate passenger indices are not allowed"
        }
    }

    /**
     * Existing low-level storage deletion.
     *
     * Application-facing deletion uses a separate guard.
     */
    suspend fun delete(pnr: String) {
        validatePnrNumber(pnr)

        dao.deleteByPnr(pnr)
    }

    /**
     * Compatibility operation until the Bin UI is ready.
     *
     * Never deletes an archived or trashed reservation.
     */
    suspend fun deleteActive(
        pnr: String
    ): Boolean {
        validatePnrNumber(pnr)

        return dao.deleteActiveByPnr(pnr) == 1
    }
}
