
package com.first.pnrenq.ui.state

import com.first.pnrenq.data.local.LocalPnrRepository
import com.first.pnrenq.data.local.SavedPnrReadResult
import com.first.pnrenq.data.remote.PnrCheckException
import com.first.pnrenq.domain.model.PnrInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * Small boundary for testing ViewModel workflows
 * without a database or backend.
 */
internal interface PnrViewModelDataSource {

    fun observeAll(): Flow<SavedPnrReadResult>

    suspend fun getByPnr(
        pnr: String
    ): PnrInfo?

    suspend fun save(
        pnr: PnrInfo
    )

    suspend fun saveIfExists(
        pnr: PnrInfo
    ): Boolean

    suspend fun delete(
        pnr: String
    )

    /**
     * Production storage checks lifecycle metadata before
     * starting a refresh.
     *
     * The default preserves existing test doubles that
     * represent active-only storage.
     */
    suspend fun ensureRefreshAllowed(
        pnr: String
    ) = Unit
}

internal class LocalPnrViewModelDataSource(
    private val repository: LocalPnrRepository
) : PnrViewModelDataSource {

    override fun observeAll():
            Flow<SavedPnrReadResult> =
        repository.observeActiveWithIssues()

    override suspend fun getByPnr(
        pnr: String
    ): PnrInfo? {
        val existing =
            repository.getActiveByPnr(pnr)

        if (existing != null) {
            return existing
        }

        // Do not treat a hidden reservation as a new PNR.
        ensureActiveLocation(pnr)

        return null
    }

    override suspend fun save(
        pnr: PnrInfo
    ) {
        withContext(Dispatchers.IO) {
            if (!repository.saveActive(pnr)) {
                ensureActiveLocation(pnr.pnrNumber)

                throw PnrCheckException(
                    "The saved PNR has changed. Please try again."
                )
            }
        }
    }

    override suspend fun saveIfExists(
        pnr: PnrInfo
    ): Boolean =
        withContext(Dispatchers.IO) {
            val saved =
                repository.saveActiveIfExists(pnr)

            if (!saved) {
                ensureActiveLocation(pnr.pnrNumber)
            }

            saved
        }

    override suspend fun ensureRefreshAllowed(
        pnr: String
    ) {
        ensureActiveLocation(pnr)
    }

    override suspend fun delete(
        pnr: String
    ) {
        withContext(Dispatchers.IO) {
            if (!repository.deleteActive(pnr)) {
                // Preserve the existing idempotent behavior
                // for missing records while rejecting
                // outdated actions against hidden records.
                ensureActiveLocation(pnr)
            }
        }
    }

    /**
     * Lifecycle errors never include the full PNR.
     *
     * Trash takes precedence because a reservation in
     * the Bin may also retain its archive timestamp.
     */
    private suspend fun ensureActiveLocation(
        pnr: String
    ) {
        val lifecycle =
            repository.getLifecycle(pnr) ?: return

        val message = if (
            lifecycle.trashedAtMillis != null
        ) {
            "This PNR is in the Bin. Recover it from Settings first."
        } else {
            "This PNR is archived. Recover it from Settings first."
        }

        throw PnrCheckException(message)
    }
}
