
package com.first.pnrenq.ui.state

import androidx.annotation.MainThread
import com.first.pnrenq.data.local.StoredPnrSummary
import com.first.pnrenq.domain.operation.PnrOperationCoordinator
import com.first.pnrenq.domain.time.BinRetention
import com.first.pnrenq.domain.validation.isValidPnr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class StorageSurface {
    ACTIVE,
    ARCHIVE,
    BIN,
    BIN_RETENTION
}

data class StorageFeedbackKey(
    val surface: StorageSurface,
    val pnr: String? = null
)

data class StorageFeedback(
    val id: Long,
    val text: String,
    val isError: Boolean
)

data class PnrStorageState(
    val archived: List<StoredPnrSummary> = emptyList(),
    val bin: List<StoredPnrSummary> = emptyList(),
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val retention: BinRetention = BinRetention.DEFAULT,
    val retentionReady: Boolean = false,
    val retentionError: String? = null,
    val cleanupError: String? = null,
    val busyPnrs: Set<String> = emptySet(),
    val isClearingBin: Boolean = false,
    val isChangingRetention: Boolean = false,
    val feedback: Map<StorageFeedbackKey, StorageFeedback> =
        emptyMap()
)

/**
 * One controller per application navigation ViewModel.
 *
 * All public actions and state mutations are confined
 * to the main thread.
 */
class PnrStorageController internal constructor(
    private val scope: CoroutineScope,
    private val source: PnrStorageDataSource,
    private val coordinator: PnrOperationCoordinator,
    private val onActiveRemoved: (String, String?) -> Unit,
    private val nowMillis: () -> Long = System::currentTimeMillis
) {
    private val mutex = Mutex()

    private val cleanupOwner = Mutex()

    private val _state =
        MutableStateFlow(PnrStorageState())

    val state = _state.asStateFlow()

    private var loadJob: Job? = null

    private var nextFeedbackId = 0L

    private fun updateState(
        transform: (PnrStorageState) -> PnrStorageState
    ) {
        _state.value = transform(_state.value)
    }

    init {
        reload()

        scope.launch {
            mutex.withLock {
                try {
                    val retention =
                        source.readRetention()

                    updateState {
                        it.copy(
                            retention = retention,
                            retentionReady = true,
                            retentionError = null
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    updateState {
                        it.copy(
                            retentionReady = true,
                            retentionError =
                                "Unable to load Bin retention. Automatic cleanup is paused."
                        )
                    }
                }
            }
        }
    }

    @MainThread
    fun reload() {
        loadJob?.cancel()

        updateState {
            it.copy(
                isLoading = true,
                loadError = null
            )
        }

        loadJob = scope.launch {
            try {
                combine(
                    source.observeArchived(),
                    source.observeBin()
                ) { archive, bin ->

                    // Independent Room queries can briefly
                    // report different revisions.
                    val hidden = bin.mapTo(HashSet()) {
                        it.pnrNumber
                    }

                    archive.filterNot {
                        it.pnrNumber in hidden
                    } to bin

                }.collect { (archive, bin) ->

                    currentCoroutineContext()
                        .ensureActive()

                    updateState {
                        it.copy(
                            archived = archive,
                            bin = bin,
                            isLoading = false,
                            loadError = null
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext()
                    .ensureActive()

                updateState {
                    it.copy(
                        isLoading = false,
                        loadError =
                            "Unable to load Archive and Bin. Please retry."
                    )
                }
            }
        }
    }

    /**
     * A late acknowledgement cannot remove a newer
     * message for the same operation owner.
     */
    @MainThread
    fun acknowledge(
        key: StorageFeedbackKey,
        id: Long
    ) {
        updateState {
            if (it.feedback[key]?.id == id) {
                it.copy(
                    feedback = it.feedback - key
                )
            } else {
                it
            }
        }
    }

    private fun report(
        key: StorageFeedbackKey,
        text: String,
        error: Boolean
    ) {
        val message = StorageFeedback(
            id = ++nextFeedbackId,
            text = text,
            isError = error
        )

        updateState {
            it.copy(
                feedback = it.feedback + (key to message)
            )
        }
    }

    @MainThread
    fun archive(
        pnr: String,
        originEntryId: String? = null
    ) = itemAction(
        StorageFeedbackKey(
            StorageSurface.ACTIVE,
            pnr
        ),
        "PNR archived.",
        "Unable to archive PNR. Please retry.",
        onSuccess = {
            onActiveRemoved(pnr, originEntryId)
        }
    ) {
        source.archive(
            pnr,
            nowMillis()
        )
    }

    @MainThread
    fun moveToBin(
        pnr: String,
        originEntryId: String? = null
    ) = itemAction(
        StorageFeedbackKey(
            StorageSurface.ACTIVE,
            pnr
        ),
        "PNR moved to Bin.",
        "Unable to move PNR to Bin. Please retry.",
        onSuccess = {
            onActiveRemoved(pnr, originEntryId)
        }
    ) {
        source.moveToBin(
            pnr,
            nowMillis(),
            false
        )
    }

    @MainThread
    fun moveArchivedToBin(
        item: StoredPnrSummary
    ) = itemAction(
        StorageFeedbackKey(
            StorageSurface.ARCHIVE,
            item.pnrNumber
        ),
        "PNR moved to Bin.",
        "Unable to move PNR to Bin. Please retry."
    ) {
        item.trashedAtMillis == null &&
                item.archivedAtMillis != null &&
                source.matches(item) &&
                source.moveToBin(
                    item.pnrNumber,
                    nowMillis(),
                    true
                )
    }

    @MainThread
    fun recoverArchived(
        item: StoredPnrSummary
    ) = itemAction(
        StorageFeedbackKey(
            StorageSurface.ARCHIVE,
            item.pnrNumber
        ),
        "PNR recovered to Home.",
        "Unable to recover PNR. Please retry."
    ) {
        item.trashedAtMillis == null &&
                item.archivedAtMillis != null &&
                source.matches(item) &&
                source.recoverArchived(
                    item.pnrNumber
                )
    }

    @MainThread
    fun recoverFromBin(
        item: StoredPnrSummary,
        toArchive: Boolean = item.archivedAtMillis != null,
        onRecovered: () -> Unit = {}
    ) = itemAction(
        StorageFeedbackKey(
            StorageSurface.BIN,
            item.pnrNumber
        ),
        if (toArchive) {
            "PNR recovered to Archive."
        } else {
            "PNR recovered to Home."
        },
        "Unable to recover PNR. Please retry.",
        onSuccess = onRecovered
    ) {
        item.trashedAtMillis != null &&
                source.matches(item) &&
                source.recoverFromBin(
                    item.pnrNumber,
                    toArchive,
                    nowMillis()
                )
    }

    /**
     * Permanent deletion is permitted only after
     * explicit user confirmation.
     */
    @MainThread
    fun deletePermanently(
        item: StoredPnrSummary,
        confirmed: Boolean
    ) {
        if (!confirmed) return

        itemAction(
            StorageFeedbackKey(
                StorageSurface.BIN,
                item.pnrNumber
            ),
            "PNR permanently deleted.",
            "Unable to delete PNR. Please retry."
        ) {
            item.trashedAtMillis != null &&
                    source.matches(item) &&
                    source.deletePermanently(
                        item.pnrNumber
                    )
        }
    }

    private fun itemAction(
        key: StorageFeedbackKey,
        success: String,
        failure: String,
        onSuccess: () -> Unit = {},
        operation: suspend () -> Boolean
    ) {
        val pnr = key.pnr ?: return

        if (!isValidPnr(pnr)) return

        scope.launch {
            // Share the existing Add, Refresh and Delete
            // operation coordinator.
            if (!coordinator.tryAcquire(pnr)) {
                return@launch
            }

            try {
                updateState {
                    it.copy(
                        busyPnrs = it.busyPnrs + pnr,
                        feedback = it.feedback - key
                    )
                }

                val changed = mutex.withLock {
                    operation()
                }

                currentCoroutineContext()
                    .ensureActive()

                if (changed) {
                    report(
                        key,
                        success,
                        false
                    )

                    onSuccess()
                } else {
                    report(
                        key,
                        "This PNR has changed location or no longer exists. Please refresh the list.",
                        true
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                report(
                    key,
                    failure,
                    true
                )
            } finally {
                coordinator.release(pnr)

                updateState {
                    it.copy(
                        busyPnrs = it.busyPnrs - pnr
                    )
                }
            }
        }
    }

    /**
     * Delete every reservation in Bin at execution time.
     *
     * The confirmation dialog must explain that this
     * action is permanent and cannot be undone.
     */
    @MainThread
    fun clearBin(
        confirmed: Boolean
    ) {
        if (!confirmed) return

        scope.launch {
            if (_state.value.isClearingBin) {
                return@launch
            }

            val key = StorageFeedbackKey(
                StorageSurface.BIN
            )

            updateState {
                it.copy(
                    isClearingBin = true,
                    feedback = it.feedback - key
                )
            }

            try {
                val count = mutex.withLock {
                    source.clearBin()
                }

                currentCoroutineContext()
                    .ensureActive()

                report(
                    key,
                    if (count == 0) {
                        "Bin is empty."
                    } else {
                        "Permanently deleted $count PNR(s)."
                    },
                    false
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                report(
                    key,
                    "Unable to clear Bin. Please retry.",
                    true
                )
            } finally {
                updateState {
                    it.copy(
                        isClearingBin = false
                    )
                }
            }
        }
    }

    /**
     * Every shortening requires confirmation,
     * even if Bin is currently empty.
     */
    @MainThread
    fun setRetention(
        value: BinRetention,
        confirmedShorter: Boolean = false
    ) {
        scope.launch {
            if (
                _state.value.isChangingRetention ||
                !_state.value.retentionReady
            ) {
                return@launch
            }

            val key = StorageFeedbackKey(
                StorageSurface.BIN_RETENTION
            )

            updateState {
                it.copy(
                    isChangingRetention = true,
                    feedback = it.feedback - key
                )
            }

            try {
                mutex.withLock {
                    val old = _state.value

                    // Unknown persisted state is treated
                    // as Never for confirmation.
                    val previous =
                        if (old.retentionError != null) {
                            BinRetention.NEVER
                        } else {
                            old.retention
                        }

                    if (
                        shortens(previous, value) &&
                        !confirmedShorter
                    ) {
                        report(
                            key,
                            "Shorter retention may permanently delete existing Bin items. Confirm the change first.",
                            true
                        )

                        return@withLock
                    }

                    if (
                        value == old.retention &&
                        old.retentionError == null
                    ) {
                        return@withLock
                    }

                    // Once persistence starts, complete
                    // the state update under the same lock.
                    withContext(NonCancellable) {
                        try {
                            check(
                                source.writeRetention(value)
                            )

                            updateState {
                                it.copy(
                                    retention = value,
                                    retentionError = null,
                                    cleanupError = null
                                )
                            }

                            report(
                                key,
                                "Bin retention updated.",
                                false
                            )
                        } catch (_: Exception) {
                            updateState {
                                it.copy(
                                    retentionError =
                                        "Unable to save Bin retention. Automatic cleanup is paused."
                                )
                            }

                            report(
                                key,
                                "Unable to save Bin retention. Please retry.",
                                true
                            )
                        }
                    }
                }
            } finally {
                updateState {
                    it.copy(
                        isChangingRetention = false
                    )
                }
            }
        }
    }

    private fun effectiveRetention(
        state: PnrStorageState
    ): BinRetention? =
        state.retention.takeIf {
            state.retentionReady &&
                    state.retentionError == null
        }

    /**
     * Run inside repeatOnLifecycle(STARTED).
     *
     * The caller owns the foreground lifecycle and
     * cancels this function when the app stops.
     *
     * No cleanup is attempted while retention is
     * unknown, paused or set to Never.
     */
    @MainThread
    suspend fun runForegroundCleanup(): Unit =
        cleanupOwner.withLock {
            while (
                currentCoroutineContext().isActive
            ) {
                try {
                    combine(
                        source.observeOldestTrashTime(),
                        state.map(::effectiveRetention)
                            .distinctUntilChanged()
                    ) { oldest, policy ->
                        oldest to policy

                    }.collectLatest { (oldest, policy) ->

                        if (
                            oldest == null ||
                            policy?.durationMillis == null
                        ) {
                            updateState {
                                it.copy(
                                    cleanupError = null
                                )
                            }

                            return@collectLatest
                        }

                        while (
                            currentCoroutineContext().isActive
                        ) {
                            // Never trust an old retention
                            // value from a Flow emission.
                            val wait = mutex.withLock {
                                cleanupStep(oldest)
                            }

                            delay(wait)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    updateState {
                        it.copy(
                            cleanupError =
                                "Unable to check Bin expiration. Cleanup will retry."
                        )
                    }

                    delay(RECHECK_MILLIS)
                }
            }
        }

    private suspend fun cleanupStep(
        oldest: Long
    ): Long {
        val policy =
            effectiveRetention(_state.value)
                ?: return RECHECK_MILLIS

        val now = nowMillis()

        val cutoff =
            policy.cutoffMillis(now)
                ?: return RECHECK_MILLIS

        if (oldest <= cutoff) {
            source.purgeExpired(cutoff)

            updateState {
                it.copy(
                    cleanupError = null
                )
            }

            // Avoid a hot loop while Room delivers
            // the next oldest trash timestamp.
            return RECHECK_MILLIS
        }

        updateState {
            it.copy(
                cleanupError = null
            )
        }

        val expiry =
            policy.expiresAtMillis(oldest)
                ?: return RECHECK_MILLIS

        return (expiry - now)
            .coerceIn(
                1L,
                RECHECK_MILLIS
            )
    }

    companion object {
        private const val RECHECK_MILLIS =
            60_000L

        internal fun shortens(
            old: BinRetention,
            new: BinRetention
        ): Boolean =
            (new.durationMillis ?: Long.MAX_VALUE) <
                    (old.durationMillis ?: Long.MAX_VALUE)
    }
}
