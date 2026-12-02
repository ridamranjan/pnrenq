
package com.first.pnrenq.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.first.pnrenq.data.remote.PnrCheckException
import com.first.pnrenq.domain.model.PassengerStatus
import com.first.pnrenq.domain.model.PnrDetails
import com.first.pnrenq.domain.model.PnrInfo
import com.first.pnrenq.ui.state.LocalPnrViewModelDataSource
import java.time.LocalDate
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ActivePnrRepositoryTest {

    private lateinit var database: PnrDatabase

    private lateinit var repository: LocalPnrRepository

    private lateinit var lifecycleDao: PnrLifecycleDao

    private lateinit var dataSource:
            LocalPnrViewModelDataSource

    private val firstPnr =
        "1234567890"

    private val secondPnr =
        "1234567891"

    private val thirdPnr =
        "1234567892"

    @Before
    fun setup() {
        val context = InstrumentationRegistry
            .getInstrumentation()
            .targetContext

        database = Room.inMemoryDatabaseBuilder(
            context,
            PnrDatabase::class.java
        ).build()

        repository =
            LocalPnrRepository(database.pnrDao())

        lifecycleDao =
            database.lifecycleDao()

        dataSource =
            LocalPnrViewModelDataSource(repository)
    }

    @After
    fun cleanup() {
        database.close()
    }

    private fun sample(
        pnr: String = firstPnr
    ): PnrInfo =
        PnrInfo(
            pnrNumber = pnr,
            trainNumber = "12345",
            trainName = "Test Express",
            journeyDate = LocalDate.of(
                2026,
                12,
                25
            ),
            fromStation = "NDLS",
            toStation = "HWH",
            bookingStatus = "WL 5",
            currentStatus = "CNF",
            chartStatus = "Not Prepared",
            passengers = listOf(
                PassengerStatus(
                    index = 1,
                    bookingStatus = "WL 5",
                    currentStatus = "CNF",
                    coach = "B1",
                    berth = "22"
                )
            ),
            lastCheckedAtMillis = 1000L,
            details = PnrDetails(
                ticketFare = 456.75
            )
        )

    @Test
    fun activeQueriesExcludeArchiveAndBinWithoutRemovingSnapshots() =
        runBlocking {
            val active = sample(firstPnr)

            val archived = sample(secondPnr)

            val trashed = sample(thirdPnr)

            repository.save(active)
            repository.save(archived)
            repository.save(trashed)

            assertTrue(
                lifecycleDao.archive(
                    secondPnr,
                    2000L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    thirdPnr,
                    3000L
                )
            )

            assertEquals(
                listOf(active),
                repository.observeActive().first()
            )

            assertEquals(
                listOf(active),
                dataSource.observeAll().first().pnrs
            )

            assertEquals(
                active,
                repository.getActiveByPnr(firstPnr)
            )

            assertNull(
                repository.getActiveByPnr(secondPnr)
            )

            assertNull(
                repository.getActiveByPnr(thirdPnr)
            )

            assertNull(
                repository.observeActiveByPnr(secondPnr)
                    .first()
            )

            assertNull(
                repository.observeActiveByPnr(thirdPnr)
                    .first()
            )

            assertEquals(
                setOf(active, archived, trashed),
                repository.observeAll().first().toSet()
            )

            assertEquals(
                archived,
                repository.getByPnr(secondPnr)
            )

            assertEquals(
                trashed,
                repository.getByPnr(thirdPnr)
            )

            assertTrue(
                lifecycleDao.recoverArchived(secondPnr)
            )

            assertTrue(
                lifecycleDao.recoverFromBin(thirdPnr)
            )

            assertEquals(
                setOf(active, archived, trashed),
                repository.observeActive()
                    .first()
                    .toSet()
            )
        }

    @Test
    fun lifecycleTransitionsInvalidateActiveObservation() =
        runBlocking {
            val original =
                sample(firstPnr)

            repository.save(original)

            val updates =
                Channel<List<PnrInfo>>(Channel.UNLIMITED)

            val collector = launch {
                repository.observeActive().collect {
                    updates.send(it)
                }
            }

            suspend fun expectActive(
                transition: String,
                expected: List<PnrInfo>
            ) {
                val observed = withTimeoutOrNull(15_000L) {
                    updates.receive()
                }
                assertEquals(
                    "Active reservations after $transition",
                    expected,
                    observed
                )
            }

            try {
                expectActive("initial save", listOf(original))

                assertTrue(
                    lifecycleDao.archive(
                        firstPnr,
                        2000L
                    )
                )

                expectActive("archiving", emptyList())

                assertTrue(
                    lifecycleDao.recoverArchived(firstPnr)
                )

                expectActive("recovery from Archive", listOf(original))

                assertTrue(
                    lifecycleDao.moveToBin(
                        firstPnr,
                        3000L
                    )
                )

                expectActive("moving to Bin", emptyList())

                assertTrue(
                    lifecycleDao.recoverFromBin(firstPnr)
                )

                expectActive("recovery from Bin", listOf(original))
            } finally {
                collector.cancelAndJoin()
                updates.close()
            }
        }

    @Test
    fun guardedWritesRejectHiddenAndMissingReservations() =
        runBlocking {
            val original =
                sample(firstPnr)

            val updated = original.copy(
                lastCheckedAtMillis = 9000L,
                currentStatus = "RAC 1"
            )

            repository.save(original)

            val originalCreatedAt =
                database.pnrDao()
                    .getCreatedAt(firstPnr)

            val originalRow =
                database.pnrDao()
                    .getByPnr(firstPnr)

            assertTrue(
                lifecycleDao.archive(
                    firstPnr,
                    2000L
                )
            )

            assertFalse(
                repository.saveActive(updated)
            )

            assertFalse(
                repository.saveActiveIfExists(updated)
            )

            assertFalse(
                repository.deleteActive(firstPnr)
            )

            assertEquals(
                originalRow,
                database.pnrDao().getByPnr(firstPnr)
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = firstPnr,
                    nowMillis = 3000L,
                    fromArchive = true
                )
            )

            assertFalse(
                repository.saveActive(updated)
            )

            assertFalse(
                repository.saveActiveIfExists(updated)
            )

            assertFalse(
                repository.deleteActive(firstPnr)
            )

            assertEquals(
                originalRow,
                database.pnrDao().getByPnr(firstPnr)
            )

            assertTrue(
                lifecycleDao.recoverFromBin(firstPnr)
            )

            assertFalse(
                repository.saveActiveIfExists(updated)
            )

            assertTrue(
                lifecycleDao.recoverArchived(firstPnr)
            )

            assertTrue(
                repository.saveActiveIfExists(updated)
            )

            assertEquals(
                updated,
                repository.getActiveByPnr(firstPnr)
            )

            assertEquals(
                originalCreatedAt,
                database.pnrDao().getCreatedAt(firstPnr)
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    firstPnr,
                    10_000L
                )
            )

            assertTrue(
                lifecycleDao.deletePermanently(firstPnr)
            )

            // A late refresh cannot recreate a purged record.
            assertFalse(
                repository.saveActiveIfExists(updated)
            )

            assertNull(
                repository.getByPnr(firstPnr)
            )

            val newPnr =
                sample(secondPnr)

            assertFalse(
                repository.saveActiveIfExists(newPnr)
            )

            assertTrue(
                repository.saveActive(newPnr)
            )

            assertEquals(
                newPnr,
                repository.getActiveByPnr(secondPnr)
            )
        }

    @Test
    fun productionDataSourceRejectsHiddenPnrOperations() =
        runBlocking {
            val original =
                sample(firstPnr)

            repository.save(original)

            assertEquals(
                original,
                dataSource.getByPnr(firstPnr)
            )

            dataSource.ensureRefreshAllowed(firstPnr)

            assertTrue(
                lifecycleDao.archive(
                    firstPnr,
                    2000L
                )
            )

            val archiveMessage =
                "This PNR is archived. Recover it from Settings first."

            assertRejected(archiveMessage) {
                dataSource.getByPnr(firstPnr)
            }

            assertRejected(archiveMessage) {
                dataSource.ensureRefreshAllowed(firstPnr)
            }

            assertRejected(archiveMessage) {
                dataSource.save(original)
            }

            assertRejected(archiveMessage) {
                dataSource.saveIfExists(original)
            }

            assertRejected(archiveMessage) {
                dataSource.delete(firstPnr)
            }

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = firstPnr,
                    nowMillis = 3000L,
                    fromArchive = true
                )
            )

            val binMessage =
                "This PNR is in the Bin. Recover it from Settings first."

            assertRejected(binMessage) {
                dataSource.getByPnr(firstPnr)
            }

            assertRejected(binMessage) {
                dataSource.ensureRefreshAllowed(firstPnr)
            }

            assertRejected(binMessage) {
                dataSource.save(original)
            }

            assertRejected(binMessage) {
                dataSource.saveIfExists(original)
            }

            assertRejected(binMessage) {
                dataSource.delete(firstPnr)
            }

            assertEquals(
                original,
                repository.getByPnr(firstPnr)
            )

            assertEquals(
                3000L,
                lifecycleDao.getLifecycle(firstPnr)
                    ?.trashedAtMillis
            )

            assertTrue(
                lifecycleDao.recoverFromBin(firstPnr)
            )

            assertTrue(
                lifecycleDao.recoverArchived(firstPnr)
            )

            assertEquals(
                original,
                dataSource.getByPnr(firstPnr)
            )

            assertNull(
                dataSource.getByPnr(secondPnr)
            )

            assertFalse(
                dataSource.saveIfExists(
                    sample(secondPnr)
                )
            )
        }

    private suspend fun assertRejected(
        expectedMessage: String,
        operation: suspend () -> Unit
    ) {
        try {
            operation()

            fail(
                "Expected the operation to be rejected"
            )
        } catch (e: PnrCheckException) {
            assertEquals(
                expectedMessage,
                e.message
            )
        }
    }
}
