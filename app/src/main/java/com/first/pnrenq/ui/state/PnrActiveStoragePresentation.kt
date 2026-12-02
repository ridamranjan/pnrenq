package com.first.pnrenq.ui.state

/**
 * Storage and normal operations each allocate positive feedback IDs.
 *
 * Project storage IDs into a separate negative namespace so
 * acknowledgement cannot affect the wrong operation.
 */
internal fun PnrStorageState.activeStorageFeedback(
    pnr: String? = null
): ScopedPnrFeedback? = feedback.entries
    .asSequence()
    .filter { (key, value) ->
        key.surface == StorageSurface.ACTIVE &&
                key.pnr != null &&
                (pnr == null || key.pnr == pnr) &&
                value.id > 0L
    }
    .minByOrNull { it.value.id }
    ?.let { (key, value) ->
        ScopedPnrFeedback(
            checkNotNull(key.pnr),
            PnrOperationMessage(
                -value.id,
                PnrMessageKind.DELETE,
                value.text
            )
        )
    }

internal fun storageFeedbackKey(
    pnr: String,
    id: Long
): StorageFeedbackKey? =
    if (id < 0L && id != Long.MIN_VALUE) {
        StorageFeedbackKey(
            StorageSurface.ACTIVE,
            pnr
        )
    } else {
        null
    }