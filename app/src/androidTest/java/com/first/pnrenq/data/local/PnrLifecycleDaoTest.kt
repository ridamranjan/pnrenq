package com.first.pnrenq.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.first.pnrenq.domain.model.PassengerStatus
import com.first.pnrenq.domain.model.PnrDetails
import com.first.pnrenq.domain.model.PnrInfo
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PnrLifecycleDaoTest {

    private lateinit var database: PnrDatabase

    private lateinit var repository: LocalPnrRepository

    private lateinit var lifecycleDao: PnrLifecycleDao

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
    }

    @After
    fun cleanup() {
        database.close()
    }

    private fun sample(
        pnr: String = "1234567890"
    ): PnrInfo = PnrInfo(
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
    fun archiveAndRecoveryPreserveCompleteSavedSnapshot() =
        runBlocking {
            val original = sample()

            val pnr = original.pnrNumber

            repository.save(original)

            val before =
                database.pnrDao().getByPnr(pnr)

            assertNull(
                lifecycleDao.getLifecycle(pnr)
            )

            assertTrue(
                lifecycleDao.archive(
                    pnr = pnr,
                    nowMillis = 2000L
                )
            )

            assertFalse(
                lifecycleDao.archive(
                    pnr = pnr,
                    nowMillis = 3000L
                )
            )

            val archive =
                lifecycleDao.observeArchived().first()

            assertEquals(
                1,
                archive.size
            )

            assertEquals(
                StoredPnrSummary(
                    pnrNumber = pnr,
                    trainNumber = original.trainNumber,
                    trainName = original.trainName,
                    journeyDate =
                        original.journeyDate.toString(),
                    fromStation = original.fromStation,
                    toStation = original.toStation,
                    archivedAtMillis = 2000L,
                    trashedAtMillis = null
                ),
                archive.single()
            )

            assertEquals(
                1,
                lifecycleDao.observeArchiveCount().first()
            )

            assertTrue(
                lifecycleDao.observeBin()
                    .first()
                    .isEmpty()
            )

            // Archiving must not rewrite any saved data.
            assertEquals(
                before,
                database.pnrDao().getByPnr(pnr)
            )

            assertTrue(
                lifecycleDao.recoverArchived(pnr)
            )

            assertFalse(
                lifecycleDao.recoverArchived(pnr)
            )

            assertNull(
                lifecycleDao.getLifecycle(pnr)
            )

            assertEquals(
                0,
                lifecycleDao.observeArchiveCount().first()
            )

            assertEquals(
                original,
                repository.getByPnr(pnr)
            )
        }

    @Test
    fun binRecoveryReturnsReservationsToTheirPreviousLocations() =
        runBlocking {
            val active = sample(
                "1234567890"
            )

            val archived = sample(
                "9876543210"
            )

            repository.save(active)
            repository.save(archived)

            assertTrue(
                lifecycleDao.archive(
                    pnr = archived.pnrNumber,
                    nowMillis = 1500L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = active.pnrNumber,
                    nowMillis = 2000L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = archived.pnrNumber,
                    nowMillis = 3000L,
                    fromArchive = true
                )
            )

            val bin =
                lifecycleDao.observeBin().first()

            assertEquals(
                listOf(
                    archived.pnrNumber,
                    active.pnrNumber
                ),
                bin.map { it.pnrNumber }
            )

            assertEquals(
                2,
                lifecycleDao.observeBinCount().first()
            )

            assertEquals(
                2000L,
                lifecycleDao.observeOldestTrashTime()
                    .first()
            )

            assertTrue(
                lifecycleDao.observeArchived()
                    .first()
                    .isEmpty()
            )

            // A duplicate deletion cannot extend retention.
            assertFalse(
                lifecycleDao.moveToBin(
                    pnr = active.pnrNumber,
                    nowMillis = 9000L
                )
            )

            assertEquals(
                2000L,
                lifecycleDao.getLifecycle(
                    active.pnrNumber
                )?.trashedAtMillis
            )

            assertTrue(
                lifecycleDao.recoverFromBin(
                    active.pnrNumber
                )
            )

            assertNull(
                lifecycleDao.getLifecycle(
                    active.pnrNumber
                )
            )

            assertTrue(
                lifecycleDao.recoverFromBin(
                    archived.pnrNumber
                )
            )

            assertEquals(
                PnrLifecycleEntity(
                    pnrNumber = archived.pnrNumber,
                    archivedAtMillis = 1500L,
                    trashedAtMillis = null
                ),
                lifecycleDao.getLifecycle(
                    archived.pnrNumber
                )
            )

            assertEquals(
                archived.pnrNumber,
                lifecycleDao.observeArchived()
                    .first()
                    .single()
                    .pnrNumber
            )

            assertEquals(
                0,
                lifecycleDao.observeBinCount().first()
            )

            assertNull(
                lifecycleDao.observeOldestTrashTime()
                    .first()
            )

            assertEquals(
                active,
                repository.getByPnr(
                    active.pnrNumber
                )
            )

            assertEquals(
                archived,
                repository.getByPnr(
                    archived.pnrNumber
                )
            )
        }

    @Test
    fun binRecoveryCanChooseADifferentDestination() = runBlocking {
        val original = sample()
        val pnr = original.pnrNumber
        repository.save(original)

        assertTrue(lifecycleDao.moveToBin(pnr, nowMillis = 1000L))
        assertTrue(lifecycleDao.recoverFromBin(pnr, toArchive = true, nowMillis = 2000L))
        assertEquals(
            PnrLifecycleEntity(pnr, archivedAtMillis = 2000L, trashedAtMillis = null),
            lifecycleDao.getLifecycle(pnr)
        )
        assertFalse(lifecycleDao.recoverFromBin(pnr, toArchive = false))

        assertTrue(lifecycleDao.moveToBin(pnr, nowMillis = 3000L, fromArchive = true))
        assertTrue(lifecycleDao.recoverFromBin(pnr, toArchive = false))
        assertNull(lifecycleDao.getLifecycle(pnr))
        assertEquals(original, repository.getByPnr(pnr))
    }

    @Test
    fun permanentDeletionAndClearBinCannotRemoveOtherReservations() =
        runBlocking {
            val active = sample(
                "1234567890"
            )

            val archived = sample(
                "1234567891"
            )

            val trashedOne = sample(
                "1234567892"
            )

            val trashedTwo = sample(
                "1234567893"
            )

            for (
            reservation in listOf(
                active,
                archived,
                trashedOne,
                trashedTwo
            )
            ) {
                repository.save(reservation)
            }

            assertTrue(
                lifecycleDao.archive(
                    pnr = archived.pnrNumber,
                    nowMillis = 1000L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = trashedOne.pnrNumber,
                    nowMillis = 2000L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = trashedTwo.pnrNumber,
                    nowMillis = 3000L
                )
            )

            assertFalse(
                lifecycleDao.deletePermanently(
                    active.pnrNumber
                )
            )

            assertFalse(
                lifecycleDao.deletePermanently(
                    archived.pnrNumber
                )
            )

            assertTrue(
                lifecycleDao.deletePermanently(
                    trashedOne.pnrNumber
                )
            )

            assertNull(
                database.pnrDao().getByPnr(
                    trashedOne.pnrNumber
                )
            )

            assertNull(
                lifecycleDao.getLifecycle(
                    trashedOne.pnrNumber
                )
            )

            assertEquals(
                1,
                lifecycleDao.clearBin()
            )

            assertEquals(
                0,
                lifecycleDao.clearBin()
            )

            assertNull(
                database.pnrDao().getByPnr(
                    trashedTwo.pnrNumber
                )
            )

            assertNull(
                lifecycleDao.getLifecycle(
                    trashedTwo.pnrNumber
                )
            )

            assertEquals(
                active,
                repository.getByPnr(
                    active.pnrNumber
                )
            )

            assertEquals(
                archived,
                repository.getByPnr(
                    archived.pnrNumber
                )
            )

            assertEquals(
                1,
                lifecycleDao.observeArchiveCount().first()
            )

            assertEquals(
                0,
                lifecycleDao.observeBinCount().first()
            )

            database.openHelper.readableDatabase
                .query("SELECT COUNT(*) FROM passengers")
                .use {
                    assertTrue(it.moveToFirst())

                    assertEquals(
                        2,
                        it.getInt(0)
                    )
                }

            database.openHelper.readableDatabase
                .query("PRAGMA foreign_key_check")
                .use {
                    assertFalse(it.moveToFirst())
                }
        }

    @Test
    fun retentionCleanupUsesInclusiveCutoffAndPreservesRecoveredRecords() =
        runBlocking {
            val old = sample(
                "1234567890"
            )

            val boundary = sample(
                "1234567891"
            )

            val newer = sample(
                "1234567892"
            )

            val recovered = sample(
                "1234567893"
            )

            val archived = sample(
                "1234567894"
            )

            for (
            reservation in listOf(
                old,
                boundary,
                newer,
                recovered,
                archived
            )
            ) {
                repository.save(reservation)
            }

            assertTrue(
                lifecycleDao.moveToBin(
                    old.pnrNumber,
                    999L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    boundary.pnrNumber,
                    1000L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    newer.pnrNumber,
                    1001L
                )
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    recovered.pnrNumber,
                    500L
                )
            )

            assertTrue(
                lifecycleDao.archive(
                    archived.pnrNumber,
                    100L
                )
            )

            assertTrue(
                lifecycleDao.recoverFromBin(
                    recovered.pnrNumber
                )
            )

            assertEquals(
                0,
                lifecycleDao.countExpired(998L)
            )

            assertEquals(
                2,
                lifecycleDao.countExpired(1000L)
            )

            assertEquals(
                0,
                lifecycleDao.purgeExpired(998L)
            )

            assertEquals(
                2,
                lifecycleDao.purgeExpired(1000L)
            )

            assertNull(
                database.pnrDao().getByPnr(
                    old.pnrNumber
                )
            )

            assertNull(
                database.pnrDao().getByPnr(
                    boundary.pnrNumber
                )
            )

            assertEquals(
                newer.pnrNumber,
                lifecycleDao.observeBin()
                    .first()
                    .single()
                    .pnrNumber
            )

            assertEquals(
                recovered,
                repository.getByPnr(
                    recovered.pnrNumber
                )
            )

            assertEquals(
                archived,
                repository.getByPnr(
                    archived.pnrNumber
                )
            )

            assertEquals(
                1001L,
                lifecycleDao.observeOldestTrashTime()
                    .first()
            )

            assertEquals(
                0,
                lifecycleDao.countExpired(1000L)
            )

            database.openHelper.readableDatabase
                .query("PRAGMA foreign_key_check")
                .use {
                    assertFalse(it.moveToFirst())
                }
        }

    @Test
    fun invalidAndOutdatedTransitionsDoNotChangeLifecycleOrSnapshot() =
        runBlocking {
            val original = sample()

            val pnr = original.pnrNumber

            val missingPnr = "9999999999"

            assertFalse(
                lifecycleDao.archive(
                    missingPnr,
                    1000L
                )
            )

            assertFalse(
                lifecycleDao.moveToBin(
                    missingPnr,
                    1000L
                )
            )

            assertFalse(
                lifecycleDao.recoverFromBin(
                    missingPnr
                )
            )

            repository.save(original)

            // An active item cannot be deleted through
            // an Archive-only action.
            assertFalse(
                lifecycleDao.moveToBin(
                    pnr = pnr,
                    nowMillis = 1000L,
                    fromArchive = true
                )
            )

            assertTrue(
                lifecycleDao.archive(
                    pnr,
                    2000L
                )
            )

            assertFalse(
                lifecycleDao.moveToBin(
                    pnr = pnr,
                    nowMillis = 3000L,
                    fromArchive = false
                )
            )

            assertFalse(
                lifecycleDao.recoverFromBin(pnr)
            )

            assertTrue(
                lifecycleDao.moveToBin(
                    pnr = pnr,
                    nowMillis = 4000L,
                    fromArchive = true
                )
            )

            assertFalse(
                lifecycleDao.recoverArchived(pnr)
            )

            assertFalse(
                lifecycleDao.archive(
                    pnr,
                    5000L
                )
            )

            val lifecycleBeforeUpdate =
                lifecycleDao.getLifecycle(pnr)

            // The separate metadata table must not be overwritten
            // when the existing snapshot DAO updates a record.
            val updated = original.copy(
                lastCheckedAtMillis = 6000L
            )

            repository.save(updated)

            assertEquals(
                lifecycleBeforeUpdate,
                lifecycleDao.getLifecycle(pnr)
            )

            assertEquals(
                updated,
                repository.getByPnr(pnr)
            )

            assertTrue(
                lifecycleDao.recoverFromBin(pnr)
            )

            assertTrue(
                lifecycleDao.recoverArchived(pnr)
            )

            assertNull(
                lifecycleDao.getLifecycle(pnr)
            )

            var invalidPnrRejected = false

            try {
                lifecycleDao.archive(
                    "123",
                    1000L
                )
            } catch (_: IllegalArgumentException) {
                invalidPnrRejected = true
            }

            assertTrue(invalidPnrRejected)

            var invalidTimeRejected = false

            try {
                lifecycleDao.moveToBin(
                    pnr,
                    -1L
                )
            } catch (_: IllegalArgumentException) {
                invalidTimeRejected = true
            }

            assertTrue(invalidTimeRejected)

            assertNull(
                lifecycleDao.getLifecycle(pnr)
            )
        }
}
