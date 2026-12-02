package com.first.pnrenq.ui.state

import org.junit.Assert.*
import org.junit.Test

class PnrActiveStoragePresentationTest {

    private val a = "1234567890"
    private val b = "1234567891"

    @Test
    fun activeProjectionExcludesOtherSurfacesAndPreservesFifo() {

        val state = PnrStorageState(
            feedback = mapOf(
                StorageFeedbackKey(
                    StorageSurface.BIN,
                    a
                ) to StorageFeedback(
                    1L,
                    "Recovered",
                    false
                ),

                StorageFeedbackKey(
                    StorageSurface.ACTIVE,
                    b
                ) to StorageFeedback(
                    3L,
                    "Archived",
                    false
                ),

                StorageFeedbackKey(
                    StorageSurface.ACTIVE,
                    a
                ) to StorageFeedback(
                    2L,
                    "Moved to Bin",
                    false
                ),

                StorageFeedbackKey(
                    StorageSurface.BIN_RETENTION
                ) to StorageFeedback(
                    1L,
                    "Updated",
                    false
                )
            )
        )

        val pending =
            state.activeStorageFeedback()!!

        assertEquals(
            a,
            pending.pnr
        )

        assertEquals(
            -2L,
            pending.message.id
        )

        assertEquals(
            "Moved to Bin",
            pending.message.text
        )

        assertEquals(
            b,
            state.activeStorageFeedback(b)?.pnr
        )

        assertNull(
            state.activeStorageFeedback("1234567892")
        )
    }

    @Test
    fun storageAcknowledgementsCannotCollideWithNormalFeedbackIds() {

        assertEquals(
            StorageFeedbackKey(
                StorageSurface.ACTIVE,
                a
            ),
            storageFeedbackKey(
                a,
                -1L
            )
        )

        assertNull(
            storageFeedbackKey(a, 1L)
        )

        assertNull(
            storageFeedbackKey(a, 0L)
        )

        assertNull(
            storageFeedbackKey(
                a,
                Long.MIN_VALUE
            )
        )
    }
}