
package com.first.pnrenq.ui.state

import com.first.pnrenq.data.local.StoredPnrSummary
import com.first.pnrenq.domain.operation.PnrOperationCoordinator
import com.first.pnrenq.domain.time.BinRetention
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class PnrStorageControllerTest {

    private val a = "1234567890"

    private val b = "1234567891"

    private val day =
        BinRetention.MILLIS_PER_DAY

    @Test
    fun sharedCoordinatorBlocksConflictsAndCancellationReleasesLock() =
        runBlocking {
            val source = FakeStorage(
                active = mutableSetOf(a, b)
            )

            val gate =
                CompletableDeferred<Unit>()

            source.archiveGate = gate

            withFixture(source) { f ->
                assertTrue(
                    f.coordinator.tryAcquire(a)
                )

                f.controller.archive(a)

                yield()

                assertEquals(
                    0,
                    source.archiveCalls
                )

                f.coordinator.release(a)

                f.controller.archive(
                    a,
                    "details-entry"
                )

                f.await {
                    a in it.busyPnrs
                }

                withTimeout(5000L) {
                    source.archiveEntered.await()
                }

                f.controller.moveToBin(a)

                yield()

                assertEquals(
                    1,
                    source.archiveCalls
                )

                assertEquals(
                    0,
                    source.moveCalls
                )

                assertTrue(
                    f.coordinator.isActive(a)
                )

                f.job.cancelAndJoin()

                assertFalse(
                    f.coordinator.isActive(a)
                )

                assertTrue(
                    f.controller.state.value
                        .busyPnrs.isEmpty()
                )

                assertTrue(
                    f.removed.isEmpty()
                )

                assertTrue(
                    f.controller.state.value
                        .feedback.isEmpty()
                )
            }
        }

    @Test
    fun archiveAndBinRecoveryKeepOriginAndRejectStaleActions() =
        runBlocking {
            val source = FakeStorage(
                active = mutableSetOf(a, b)
            )

            var now = 1000L

            withFixture(
                source,
                clock = { now }
            ) { f ->

                f.controller.archive(
                    a,
                    "entry-a"
                )

                val archived = f.await {
                    it.archived.size == 1 &&
                            it.busyPnrs.isEmpty()
                }.archived.single()

                assertEquals(
                    listOf(a to "entry-a"),
                    f.removed
                )

                now = 2000L

                f.controller.moveArchivedToBin(
                    archived
                )

                val trashed = f.await {
                    it.bin.size == 1 &&
                            it.busyPnrs.isEmpty()
                }.bin.single()

                assertEquals(
                    1000L,
                    trashed.archivedAtMillis
                )

                assertEquals(
                    2000L,
                    trashed.trashedAtMillis
                )

                f.controller.recoverFromBin(
                    trashed
                )

                f.await {
                    it.archived.size == 1 &&
                            it.bin.isEmpty() &&
                            it.busyPnrs.isEmpty()
                }

                assertEquals(
                    1000L,
                    source.rows.value
                        .getValue(a)
                        .archivedAtMillis
                )

                now = 3000L

                f.controller.moveArchivedToBin(
                    archived
                )

                f.await {
                    it.bin.singleOrNull()
                        ?.trashedAtMillis == 3000L &&
                            it.busyPnrs.isEmpty()
                }

                // Confirmation from the previous Bin
                // visit must not delete this newer entry.
                f.controller.deletePermanently(
                    trashed,
                    confirmed = true
                )

                val key = StorageFeedbackKey(
                    StorageSurface.BIN,
                    a
                )

                f.await {
                    it.feedback[key]?.isError == true &&
                            it.busyPnrs.isEmpty()
                }

                assertEquals(
                    3000L,
                    source.rows.value
                        .getValue(a)
                        .trashedAtMillis
                )

                val latest =
                    source.rows.value.getValue(a)

                f.controller.recoverFromBin(latest)

                f.await {
                    it.archived.size == 1 &&
                            it.bin.isEmpty() &&
                            it.busyPnrs.isEmpty()
                }

                f.controller.recoverArchived(
                    archived
                )

                f.await {
                    it.archived.isEmpty() &&
                            it.busyPnrs.isEmpty()
                }

                assertTrue(
                    source.active.contains(a)
                )

                f.controller.moveToBin(
                    b,
                    "entry-b"
                )

                val fromHome = f.await {
                    it.bin.size == 1 &&
                            it.busyPnrs.isEmpty()
                }.bin.single()

                assertNull(
                    fromHome.archivedAtMillis
                )

                f.controller.recoverFromBin(
                    fromHome
                )

                f.await {
                    it.bin.isEmpty() &&
                            it.busyPnrs.isEmpty()
                }

                assertEquals(
                    setOf(a, b),
                    source.active
                )
            }
        }

    @Test
    fun shorterRetentionRequiresConfirmationAndWriteFailurePausesCleanup() =
        runBlocking {
            val source = FakeStorage()

            val key = StorageFeedbackKey(
                StorageSurface.BIN_RETENTION
            )

            withFixture(source) { f ->
                f.controller.setRetention(
                    BinRetention.DAYS_7
                )

                val rejected = f.await {
                    it.feedback[key]?.isError == true &&
                            !it.isChangingRetention
                }

                assertEquals(
                    BinRetention.DAYS_30,
                    rejected.retention
                )

                assertEquals(
                    0,
                    source.writeCalls
                )

                source.writeSucceeds = false

                f.controller.setRetention(
                    BinRetention.DAYS_7,
                    confirmedShorter = true
                )

                val failed = f.await {
                    it.retentionError != null &&
                            !it.isChangingRetention
                }

                assertEquals(
                    BinRetention.DAYS_30,
                    failed.retention
                )

                source.writeSucceeds = true

                f.controller.setRetention(
                    BinRetention.NEVER
                )

                val saved = f.await {
                    it.retention == BinRetention.NEVER &&
                            it.retentionError == null &&
                            !it.isChangingRetention
                }

                assertEquals(
                    BinRetention.NEVER,
                    source.persisted
                )

                assertEquals(
                    2,
                    source.writeCalls
                )

                assertFalse(
                    saved.feedback
                        .getValue(key)
                        .isError
                )

                f.controller.acknowledge(
                    key,
                    rejected.feedback
                        .getValue(key)
                        .id
                )

                assertEquals(
                    saved.feedback[key],
                    f.controller.state.value.feedback[key]
                )

                f.controller.acknowledge(
                    key,
                    saved.feedback.getValue(key).id
                )

                assertNull(
                    f.controller.state.value.feedback[key]
                )
            }
        }

    @Test
    fun foregroundCleanupUsesExactCutoffAndPreservesNewerItems() =
        runBlocking {
            val source = FakeStorage(
                seed = listOf(
                    summary(
                        a,
                        trash = 1000L
                    ),
                    summary(
                        b,
                        trash = 1001L
                    )
                )
            )

            withFixture(
                source,
                clock = {
                    1000L + 30L * day
                }
            ) { f ->

                val cleanup = f.scope.launch {
                    f.controller.runForegroundCleanup()
                }

                f.await {
                    it.bin.map { row ->
                        row.pnrNumber
                    } == listOf(b)
                }

                assertEquals(
                    listOf(1000L),
                    source.purgeCutoffs
                )

                assertEquals(
                    setOf(b),
                    source.rows.value.keys
                )

                cleanup.cancelAndJoin()
            }
        }

    @Test
    fun cleanupUsesNewPolicyAfterConcurrentRetentionChange() =
        runBlocking {
            val source = FakeStorage(
                seed = listOf(
                    summary(
                        a,
                        trash = 1000L
                    )
                )
            )

            source.writeGate =
                CompletableDeferred()

            withFixture(
                source,
                clock = {
                    1000L + 30L * day
                }
            ) { f ->

                f.controller.setRetention(
                    BinRetention.NEVER
                )

                withTimeout(5000L) {
                    source.writeEntered.await()
                }

                val cleanup = f.scope.launch {
                    f.controller.runForegroundCleanup()
                }

                withTimeout(5000L) {
                    source.oldestObserved.await()
                }

                source.writeGate!!.complete(Unit)

                f.await {
                    it.retention == BinRetention.NEVER &&
                            !it.isChangingRetention
                }

                yield()

                assertTrue(
                    source.purgeCutoffs.isEmpty()
                )

                assertEquals(
                    setOf(a),
                    source.rows.value.keys
                )

                cleanup.cancelAndJoin()
            }
        }

    @Test
    fun confirmedClearSerializesWithRecoveryAndCannotRecreateDeletedRecord() =
        runBlocking {
            val row = summary(
                a,
                trash = 1000L
            )

            val source = FakeStorage(
                seed = listOf(
                    row,
                    summary(
                        b,
                        archive = 500L
                    )
                )
            )

            source.clearGate =
                CompletableDeferred()

            withFixture(source) { f ->
                f.controller.clearBin(
                    confirmed = false
                )

                f.controller.deletePermanently(
                    row,
                    confirmed = false
                )

                yield()

                assertEquals(
                    0,
                    source.clearCalls
                )

                assertEquals(
                    0,
                    source.permanentCalls
                )

                f.controller.clearBin(
                    confirmed = true
                )

                withTimeout(5000L) {
                    source.clearEntered.await()
                }

                f.controller.recoverFromBin(row)

                f.await {
                    a in it.busyPnrs &&
                            it.isClearingBin
                }

                source.clearGate!!.complete(Unit)

                val key = StorageFeedbackKey(
                    StorageSurface.BIN,
                    a
                )

                f.await {
                    it.feedback[key]?.isError == true &&
                            !it.isClearingBin &&
                            it.busyPnrs.isEmpty()
                }

                assertEquals(
                    setOf(b),
                    source.rows.value.keys
                )

                assertFalse(
                    a in source.active
                )

                assertEquals(
                    1,
                    source.clearCalls
                )

                assertEquals(
                    0,
                    source.recoverCalls
                )
            }
        }

    private class Fixture(
        val controller: PnrStorageController,
        val coordinator: PnrOperationCoordinator,
        val scope: CoroutineScope,
        val job: Job,
        val removed: List<Pair<String, String?>>
    ) {
        suspend fun await(
            predicate: (PnrStorageState) -> Boolean
        ): PnrStorageState =
            withTimeout(5000L) {
                controller.state.first(predicate)
            }
    }

    private suspend fun withFixture(
        source: FakeStorage,
        clock: () -> Long = { 1000L },
        block: suspend (Fixture) -> Unit
    ) {
        val job = SupervisorJob(
            currentCoroutineContext()[Job]
        )

        val scope = CoroutineScope(
            currentCoroutineContext() + job
        )

        val coordinator =
            PnrOperationCoordinator()

        val removed =
            mutableListOf<Pair<String, String?>>()

        val controller = PnrStorageController(
            scope = scope,
            source = source,
            coordinator = coordinator,

            onActiveRemoved = { pnr, entry ->
                removed.add(pnr to entry)
            },

            nowMillis = clock
        )

        val fixture = Fixture(
            controller,
            coordinator,
            scope,
            job,
            removed
        )

        try {
            fixture.await {
                it.retentionReady &&
                        !it.isLoading
            }

            block(fixture)

        } finally {
            job.cancelAndJoin()
        }
    }

    private fun summary(
        pnr: String,
        archive: Long? = null,
        trash: Long? = null
    ) = StoredPnrSummary(
        pnrNumber = pnr,
        trainNumber = "12345",
        trainName = "Test Express",
        journeyDate = "2026-12-25",
        fromStation = "NDLS",
        toStation = "HWH",
        archivedAtMillis = archive,
        trashedAtMillis = trash
    )

    private inner class FakeStorage(
        val active: MutableSet<String> =
            mutableSetOf(),

        seed: List<StoredPnrSummary> =
            emptyList()

    ) : PnrStorageDataSource {

        val rows = MutableStateFlow(
            seed.associateBy {
                it.pnrNumber
            }
        )

        var persisted =
            BinRetention.DEFAULT

        var writeSucceeds = true

        var writeCalls = 0

        var archiveCalls = 0

        var moveCalls = 0

        var clearCalls = 0

        var permanentCalls = 0

        var recoverCalls = 0

        val purgeCutoffs =
            mutableListOf<Long>()

        var archiveGate:
                CompletableDeferred<Unit>? = null

        var clearGate:
                CompletableDeferred<Unit>? = null

        var writeGate:
                CompletableDeferred<Unit>? = null

        val archiveEntered =
            CompletableDeferred<Unit>()

        val clearEntered =
            CompletableDeferred<Unit>()

        val writeEntered =
            CompletableDeferred<Unit>()

        val oldestObserved =
            CompletableDeferred<Unit>()

        override fun observeArchived() =
            rows.map { map ->
                map.values.filter {
                    it.trashedAtMillis == null
                }.sortedBy {
                    it.pnrNumber
                }
            }.distinctUntilChanged()

        override fun observeBin() =
            rows.map { map ->
                map.values.filter {
                    it.trashedAtMillis != null
                }.sortedBy {
                    it.pnrNumber
                }
            }.distinctUntilChanged()

        override fun observeOldestTrashTime() =
            rows.map { map ->
                oldestObserved.complete(Unit)

                map.values.mapNotNull {
                    it.trashedAtMillis
                }.minOrNull()
            }.distinctUntilChanged()

        override suspend fun readRetention() =
            persisted

        override suspend fun writeRetention(
            value: BinRetention
        ): Boolean {
            writeCalls++

            writeEntered.complete(Unit)

            writeGate?.await()

            if (writeSucceeds) {
                persisted = value
            }

            return writeSucceeds
        }

        override suspend fun matches(
            item: StoredPnrSummary
        ) =
            rows.value[item.pnrNumber] == item

        override suspend fun archive(
            pnr: String,
            nowMillis: Long
        ): Boolean {
            archiveCalls++

            archiveEntered.complete(Unit)

            archiveGate?.await()

            if (!active.remove(pnr)) {
                return false
            }

            rows.value = rows.value + (
                    pnr to summary(
                        pnr,
                        archive = nowMillis
                    )
                    )

            return true
        }

        override suspend fun moveToBin(
            pnr: String,
            nowMillis: Long,
            fromArchive: Boolean
        ): Boolean {
            moveCalls++

            val row = if (fromArchive) {
                rows.value[pnr]?.takeIf {
                    it.archivedAtMillis != null &&
                            it.trashedAtMillis == null
                } ?: return false

            } else {
                if (!active.remove(pnr)) {
                    return false
                }

                summary(pnr)
            }

            rows.value = rows.value + (
                    pnr to row.copy(
                        trashedAtMillis = nowMillis
                    )
                    )

            return true
        }

        override suspend fun recoverArchived(
            pnr: String
        ): Boolean {
            val row =
                rows.value[pnr] ?: return false

            if (
                row.archivedAtMillis == null ||
                row.trashedAtMillis != null
            ) {
                return false
            }

            rows.value = rows.value - pnr

            active.add(pnr)

            return true
        }

        override suspend fun recoverFromBin(
            pnr: String,
            toArchive: Boolean,
            nowMillis: Long
        ): Boolean {
            recoverCalls++

            val row =
                rows.value[pnr] ?: return false

            if (row.trashedAtMillis == null) {
                return false
            }

            if (toArchive) {
                rows.value = rows.value + (
                        pnr to row.copy(
                            archivedAtMillis = row.archivedAtMillis ?: nowMillis,
                            trashedAtMillis = null
                        )
                        )
            } else {
                rows.value = rows.value - pnr

                active.add(pnr)
            }

            return true
        }

        override suspend fun deletePermanently(
            pnr: String
        ): Boolean {
            permanentCalls++

            if (
                rows.value[pnr]?.trashedAtMillis == null
            ) {
                return false
            }

            rows.value = rows.value - pnr

            return true
        }

        override suspend fun clearBin(): Int {
            clearCalls++

            clearEntered.complete(Unit)

            clearGate?.await()

            return removeMatching {
                it.trashedAtMillis != null
            }
        }

        override suspend fun purgeExpired(
            cutoffMillis: Long
        ): Int {
            purgeCutoffs.add(cutoffMillis)

            return removeMatching {
                it.trashedAtMillis?.let { time ->
                    time <= cutoffMillis
                } == true
            }
        }

        private fun removeMatching(
            predicate: (StoredPnrSummary) -> Boolean
        ): Int {
            val before = rows.value

            rows.value = before.filterValues {
                !predicate(it)
            }

            return before.size - rows.value.size
        }
    }
}
