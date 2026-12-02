package com.first.pnrenq.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.first.pnrenq.domain.model.PassengerStatus
import com.first.pnrenq.domain.model.PnrDetails
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PnrMigrationTest {

    @Test
    fun migrationFromVersionOnePreservesSavedPnrAndPassengers() =
        runBlocking {
            verifyMigration(
                sourceVersion = 1
            )
        }

    @Test
    fun migrationFromVersionTwoPreservesSnapshotAndKeepsPnrActive() =
        runBlocking {
            verifyMigration(
                sourceVersion = 2
            )
        }

    private suspend fun verifyMigration(
        sourceVersion: Int
    ) {
        require(sourceVersion in 1..2)

        val context = InstrumentationRegistry
            .getInstrumentation().targetContext

        val name =
            "pnr_migration_test_${UUID.randomUUID()}.db"

        val pnr = "1234567890"

        val versionTwoSnapshot =
            """
            {
                "details": {
                    "ticketFare": 456.75
                },
                "passengers": []
            }
            """.trimIndent()

        try {
            // Base schema and identity hash come from the
            // existing version 1 and version 2 exports.
            context.openOrCreateDatabase(
                name,
                Context.MODE_PRIVATE,
                null
            ).use { db ->

                db.setForeignKeyConstraintsEnabled(true)
                db.beginTransaction()

                try {
                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `saved_pnrs` (
                            `pnrNumber` TEXT NOT NULL,
                            `trainNumber` TEXT NOT NULL,
                            `trainName` TEXT NOT NULL,
                            `journeyDate` TEXT NOT NULL,
                            `fromStation` TEXT NOT NULL,
                            `toStation` TEXT NOT NULL,
                            `bookingStatus` TEXT NOT NULL,
                            `currentStatus` TEXT NOT NULL,
                            `chartStatus` TEXT,
                            `lastCheckedAtMillis` INTEGER NOT NULL,
                            `createdAtMillis` INTEGER NOT NULL,
                            PRIMARY KEY(`pnrNumber`)
                        )
                        """.trimIndent()
                    )

                    if (sourceVersion == 2) {
                        db.execSQL(
                            """
                            ALTER TABLE saved_pnrs
                            ADD COLUMN detailsJson TEXT
                            """.trimIndent()
                        )
                    }

                    db.execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS `passengers` (
                            `passengerId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                            `pnrNumber` TEXT NOT NULL,
                            `passengerIndex` INTEGER NOT NULL,
                            `bookingStatus` TEXT NOT NULL,
                            `currentStatus` TEXT NOT NULL,
                            `coach` TEXT,
                            `berth` TEXT,
                            FOREIGN KEY(`pnrNumber`) REFERENCES `saved_pnrs`(`pnrNumber`)
                                ON UPDATE NO ACTION ON DELETE CASCADE
                        )
                        """.trimIndent()
                    )

                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS " +
                                "`index_passengers_pnrNumber` " +
                                "ON `passengers` (`pnrNumber`)"
                    )

                    db.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS " +
                                "`index_passengers_pnrNumber_passengerIndex` " +
                                "ON `passengers` (`pnrNumber`, `passengerIndex`)"
                    )

                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS room_master_table " +
                                "(id INTEGER PRIMARY KEY,identity_hash TEXT)"
                    )

                    val identityHash = if (sourceVersion == 1) {
                        "5394dd803a368be72e3c6577a47fc89e"
                    } else {
                        "28829ccf5d46c3167a6bd667fb3caf40"
                    }

                    db.execSQL(
                        "INSERT OR REPLACE INTO room_master_table " +
                                "(id,identity_hash) VALUES (42, ?)",
                        arrayOf<Any>(identityHash)
                    )

                    db.execSQL(
                        """
                        INSERT INTO saved_pnrs (
                            pnrNumber,
                            trainNumber,
                            trainName,
                            journeyDate,
                            fromStation,
                            toStation,
                            bookingStatus,
                            currentStatus,
                            chartStatus,
                            lastCheckedAtMillis,
                            createdAtMillis
                        ) VALUES (
                            ?,
                            '12345',
                            'Migration Test',
                            '2026-12-01',
                            'NDLS',
                            'HWH',
                            'WL 5',
                            'CNF',
                            'Not Prepared',
                            1000,
                            123
                        )
                        """.trimIndent(),
                        arrayOf<Any>(pnr)
                    )

                    if (sourceVersion == 2) {
                        db.execSQL(
                            """
                            UPDATE saved_pnrs
                            SET detailsJson = ?
                            WHERE pnrNumber = ?
                            """.trimIndent(),
                            arrayOf<Any>(
                                versionTwoSnapshot,
                                pnr
                            )
                        )
                    }

                    db.execSQL(
                        """
                        INSERT INTO passengers (
                            pnrNumber,
                            passengerIndex,
                            bookingStatus,
                            currentStatus,
                            coach,
                            berth
                        ) VALUES (
                            ?,
                            1,
                            'WL 5',
                            'CNF',
                            'B1',
                            '22'
                        )
                        """.trimIndent(),
                        arrayOf<Any>(pnr)
                    )

                    db.version = sourceVersion

                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }

            val database = Room.databaseBuilder(
                context,
                PnrDatabase::class.java,
                name
            )
                .addMigrations(
                    PnrDatabaseProvider.MIGRATION_1_2,
                    PnrDatabaseProvider.MIGRATION_2_3
                )
                .build()

            try {
                val dao = database.pnrDao()

                val lifecycleDao =
                    database.lifecycleDao()

                val repository =
                    LocalPnrRepository(dao)

                val migrated =
                    repository.getByPnr(pnr)!!

                assertEquals(pnr, migrated.pnrNumber)
                assertEquals("12345", migrated.trainNumber)
                assertEquals("Migration Test", migrated.trainName)

                assertEquals(
                    LocalDate.of(2026, 12, 1),
                    migrated.journeyDate
                )

                assertEquals("NDLS", migrated.fromStation)
                assertEquals("HWH", migrated.toStation)
                assertEquals("WL 5", migrated.bookingStatus)
                assertEquals("CNF", migrated.currentStatus)
                assertEquals("Not Prepared", migrated.chartStatus)

                assertEquals(
                    1000L,
                    migrated.lastCheckedAtMillis
                )

                assertEquals(
                    123L,
                    dao.getCreatedAt(pnr)
                )

                assertEquals(
                    listOf(
                        PassengerStatus(
                            index = 1,
                            bookingStatus = "WL 5",
                            currentStatus = "CNF",
                            coach = "B1",
                            berth = "22"
                        )
                    ),
                    migrated.passengers
                )

                if (sourceVersion == 1) {
                    assertEquals(
                        PnrDetails(),
                        migrated.details
                    )

                    assertNull(
                        dao.getByPnr(pnr)!!.pnr.detailsJson
                    )
                } else {
                    assertEquals(
                        PnrDetails(
                            ticketFare = 456.75
                        ),
                        migrated.details
                    )

                    assertEquals(
                        versionTwoSnapshot,
                        dao.getByPnr(pnr)!!.pnr.detailsJson
                    )
                }

                assertEquals(
                    3,
                    database.openHelper.readableDatabase.version
                )

                // Existing records must remain active.
                assertNull(
                    lifecycleDao.getLifecycle(pnr)
                )

                assertTrue(
                    lifecycleDao.observeArchived()
                        .first()
                        .isEmpty()
                )

                assertTrue(
                    lifecycleDao.observeBin()
                        .first()
                        .isEmpty()
                )

                database.openHelper.readableDatabase
                    .query("PRAGMA foreign_key_check")
                    .use {
                        assertFalse(it.moveToFirst())
                    }

                // Verify normal snapshot writes after migration.
                val updated = migrated.copy(
                    details = PnrDetails(
                        ticketFare = 123.45
                    )
                )

                assertTrue(
                    repository.saveIfExists(updated)
                )

                assertEquals(
                    updated,
                    repository.getByPnr(pnr)
                )

                assertEquals(
                    123L,
                    dao.getCreatedAt(pnr)
                )

                assertNotNull(
                    dao.getByPnr(pnr)!!.pnr.detailsJson
                )

                // Verify that the migrated reservation supports
                // Archive, Bin and recovery without losing data.
                assertTrue(
                    lifecycleDao.archive(
                        pnr = pnr,
                        nowMillis = 2000L
                    )
                )

                assertEquals(
                    updated,
                    repository.getByPnr(pnr)
                )

                assertTrue(
                    lifecycleDao.moveToBin(
                        pnr = pnr,
                        nowMillis = 3000L,
                        fromArchive = true
                    )
                )

                assertTrue(
                    lifecycleDao.recoverFromBin(pnr)
                )

                assertEquals(
                    2000L,
                    lifecycleDao.getLifecycle(pnr)
                        ?.archivedAtMillis
                )

                assertTrue(
                    lifecycleDao.recoverArchived(pnr)
                )

                assertNull(
                    lifecycleDao.getLifecycle(pnr)
                )

                assertEquals(
                    updated,
                    repository.getByPnr(pnr)
                )

                // Retain the original migration test's
                // deletion and passenger cascade assertions.
                repository.delete(pnr)

                assertNull(
                    dao.getByPnr(pnr)
                )

                database.openHelper.readableDatabase
                    .query("SELECT COUNT(*) FROM passengers")
                    .use {
                        assertTrue(it.moveToFirst())
                        assertEquals(0, it.getInt(0))
                    }

                database.openHelper.readableDatabase
                    .query("PRAGMA foreign_key_check")
                    .use {
                        assertFalse(it.moveToFirst())
                    }
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}