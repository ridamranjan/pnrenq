package com.first.pnrenq.data.local

import android.content.Context
import com.first.pnrenq.domain.time.BinRetention
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Independent of appearance settings and their
 * Reset to Default action.
 */
internal class BinRetentionPreferences(
    context: Context,
    private val preferenceName: String = "pnrenq_bin"
) {
    private val appContext =
        context.applicationContext

    private val preferences by lazy {
        appContext.getSharedPreferences(
            preferenceName,
            Context.MODE_PRIVATE
        )
    }

    suspend fun read(): BinRetention =
        withContext(Dispatchers.IO) {
            val name = try {
                preferences.getString(
                    KEY,
                    null
                )
            } catch (_: ClassCastException) {
                return@withContext BinRetention.NEVER
            }

            BinRetention.fromStoredName(name)
        }

    /**
     * Check persistence before enabling a newly
     * selected deletion policy.
     */
    suspend fun write(
        value: BinRetention
    ): Boolean =
        withContext(Dispatchers.IO) {
            preferences.edit()
                .putString(KEY, value.name)
                .commit()
        }

    private companion object {
        const val KEY = "retention"
    }
}