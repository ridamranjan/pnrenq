package com.first.pnrenq.data.local

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

object PnrDatabaseProvider {

    @Volatile
    private var instance: PnrDatabase? = null

    internal val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                ALTER TABLE saved_pnrs
                ADD COLUMN detailsJson TEXT
                """.trimIndent()
            )
        }
    }

    /**
     * Introduces Archive and Bin lifecycle metadata without
     * modifying existing PNR or passenger records.
     *
     * Existing reservations remain active because no lifecycle
     * rows are inserted during migration.
     */
    internal val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `pnr_lifecycle` (
                    `pnrNumber` TEXT NOT NULL,
                    `archivedAtMillis` INTEGER,
                    `trashedAtMillis` INTEGER,
                    PRIMARY KEY(`pnrNumber`),
                    FOREIGN KEY(`pnrNumber`)
                        REFERENCES `saved_pnrs`(`pnrNumber`)
                        ON UPDATE NO ACTION
                        ON DELETE CASCADE
                )
                """.trimIndent()
            )
        }
    }

    fun get(context: Context): PnrDatabase {
        return instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                PnrDatabase::class.java,
                "pnr_enq.db"
            )
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3
                )
                .build()
                .also {
                    instance = it
                }
        }
    }
}