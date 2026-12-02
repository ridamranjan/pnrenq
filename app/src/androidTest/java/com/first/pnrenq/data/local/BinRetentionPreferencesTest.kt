package com.first.pnrenq.data.local

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.first.pnrenq.domain.time.BinRetention
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BinRetentionPreferencesTest {

    private val context =
        InstrumentationRegistry
            .getInstrumentation()
            .targetContext

    @Test
    fun defaultAndAllChoicesPersistAcrossNewInstances() =
        runBlocking {
            val name =
                "bin_test_${UUID.randomUUID()}"

            try {
                val preferences =
                    BinRetentionPreferences(
                        context,
                        name
                    )

                assertEquals(
                    BinRetention.DEFAULT,
                    preferences.read()
                )

                for (choice in BinRetention.entries) {
                    assertTrue(
                        preferences.write(choice)
                    )

                    assertEquals(
                        choice,
                        BinRetentionPreferences(
                            context,
                            name
                        ).read()
                    )
                }
            } finally {
                context.deleteSharedPreferences(name)
            }
        }

    @Test
    fun invalidStringAndWrongPreferenceTypeDisableAutomaticDeletion() =
        runBlocking {
            val name =
                "bin_test_${UUID.randomUUID()}"

            try {
                val raw =
                    context.getSharedPreferences(
                        name,
                        Context.MODE_PRIVATE
                    )

                assertTrue(
                    raw.edit()
                        .putString(
                            "retention",
                            "bad_value"
                        )
                        .commit()
                )

                assertEquals(
                    BinRetention.NEVER,
                    BinRetentionPreferences(
                        context,
                        name
                    ).read()
                )

                assertTrue(
                    raw.edit()
                        .putInt(
                            "retention",
                            30
                        )
                        .commit()
                )

                assertEquals(
                    BinRetention.NEVER,
                    BinRetentionPreferences(
                        context,
                        name
                    ).read()
                )
            } finally {
                context.deleteSharedPreferences(name)
            }
        }
}