package com.first.pnrenq.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        SavedPnrEntity::class,
        PassengerEntity::class,
        PnrLifecycleEntity::class
    ],
    version = 3,
    exportSchema = true
)
abstract class PnrDatabase : RoomDatabase() {

    abstract fun pnrDao(): PnrDao

    abstract fun lifecycleDao(): PnrLifecycleDao
}