
package com.first.pnrenq.domain.time

import org.junit.Assert.*
import org.junit.Test

class BinRetentionTest {

    private val day =
        BinRetention.MILLIS_PER_DAY

    @Test
    fun defaultAndSupportedRetentionOptionsAreStable() {
        assertEquals(
            BinRetention.DAYS_30,
            BinRetention.DEFAULT
        )

        assertEquals(
            listOf(7, 15, 30, 60, 90, null),
            BinRetention.entries.map { it.days }
        )

        assertEquals(
            30L * day,
            BinRetention.DEFAULT.durationMillis
        )

        assertNull(
            BinRetention.NEVER.durationMillis
        )
    }

    @Test
    fun finitePoliciesExpireAtExactInclusiveBoundary() {
        val trashedAt =
            1_000_000L

        for (retention in BinRetention.entries) {
            val days =
                retention.days ?: continue

            val expiry =
                trashedAt + days * day

            assertEquals(
                expiry,
                retention.expiresAtMillis(trashedAt)
            )

            assertEquals(
                trashedAt,
                retention.cutoffMillis(expiry)
            )

            assertFalse(
                retention.isExpired(
                    trashedAt,
                    expiry - 1L
                )
            )

            assertTrue(
                retention.isExpired(
                    trashedAt,
                    expiry
                )
            )

            assertTrue(
                retention.isExpired(
                    trashedAt,
                    expiry + 1L
                )
            )
        }
    }

    @Test
    fun neverPolicyDoesNotExpireReservations() {
        val retention =
            BinRetention.NEVER

        assertNull(
            retention.cutoffMillis(Long.MAX_VALUE)
        )

        assertNull(
            retention.expiresAtMillis(0L)
        )

        assertFalse(
            retention.isExpired(
                0L,
                Long.MAX_VALUE
            )
        )
    }

    @Test
    fun clockRollbackAndOverflowDoNotCausePrematureExpiration() {
        val retention =
            BinRetention.DAYS_30

        assertEquals(
            -30L * day,
            retention.cutoffMillis(0L)
        )

        assertFalse(
            retention.isExpired(
                10_000L,
                1_000L
            )
        )

        assertNull(
            retention.expiresAtMillis(
                Long.MAX_VALUE
            )
        )

        assertFalse(
            retention.isExpired(
                Long.MAX_VALUE,
                Long.MAX_VALUE
            )
        )

        val latestRepresentableTrashTime =
            Long.MAX_VALUE - 30L * day

        assertEquals(
            Long.MAX_VALUE,
            retention.expiresAtMillis(
                latestRepresentableTrashTime
            )
        )

        assertTrue(
            retention.isExpired(
                latestRepresentableTrashTime,
                Long.MAX_VALUE
            )
        )
    }

    @Test
    fun storedPreferenceParsingUsesSafeFallbacks() {
        assertEquals(
            BinRetention.DAYS_30,
            BinRetention.fromStoredName(null)
        )

        for (retention in BinRetention.entries) {
            assertEquals(
                retention,
                BinRetention.fromStoredName(
                    retention.name
                )
            )
        }

        for (
        invalid in listOf(
            "",
            "30",
            "unknown",
            "DAYS_0",
            "days_30"
        )
        ) {
            assertEquals(
                BinRetention.NEVER,
                BinRetention.fromStoredName(invalid)
            )
        }
    }
}
