
package com.first.pnrenq.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable

import com.first.pnrenq.ui.state.PnrViewModel
import com.first.pnrenq.ui.state.busyPnrs

import com.first.pnrenq.ui.storage.PnrStorageScreen
import com.first.pnrenq.ui.storage.StorageScreenActions
import com.first.pnrenq.ui.storage.StorageScreenMode

import com.first.pnrenq.ui.theme.AppScreenBackground
import com.first.pnrenq.ui.theme.PnrScreenType

internal fun NavGraphBuilder.pnrStorageDestinations(
    navController: NavHostController,
    viewModel: PnrViewModel
) {
    composable(Routes.ARCHIVE) { entry ->

        StorageDestination(
            mode = StorageScreenMode.ARCHIVE,
            entry = entry,
            navController = navController,
            viewModel = viewModel
        )
    }

    composable(Routes.BIN) { entry ->

        StorageDestination(
            mode = StorageScreenMode.BIN,
            entry = entry,
            navController = navController,
            viewModel = viewModel
        )
    }
}

@Composable
private fun StorageDestination(
    mode: StorageScreenMode,
    entry: NavBackStackEntry,
    navController: NavHostController,
    viewModel: PnrViewModel
) {
    val controller = checkNotNull(
        viewModel.storage
    ) {
        "Production ViewModel must provide storage operations"
    }

    val storage by controller.state
        .collectAsStateWithLifecycle()

    val active by viewModel.state
        .collectAsStateWithLifecycle()

    // Actions originating from outdated destinations
    // must not mutate storage.
    fun isCurrent(): Boolean =
        navController.currentBackStackEntry?.id ==
                entry.id &&
                entry.lifecycle.currentState.isAtLeast(
                    Lifecycle.State.RESUMED
                )

    AppScreenBackground(
        screen = PnrScreenType.HOME
    ) {
        PnrStorageScreen(
            mode = mode,

            state = storage,

            externallyBusyPnrs =
                active.busyPnrs(),

            actions = StorageScreenActions(

                onBack = {
                    if (isCurrent()) {
                        navController.popBackStack()
                    }
                },

                onRetry = {
                    if (isCurrent()) {
                        controller.reload()
                    }
                },

                onRecover = { item ->
                    if (isCurrent()) {
                        if (mode == StorageScreenMode.BIN) {
                            controller.recoverFromBin(item, toArchive = false) {
                                if (isCurrent()) {
                                    navController.popBackStack(Routes.HOME, inclusive = false)
                                }
                            }
                        } else {
                            controller.recoverArchived(item)
                        }
                    }
                },

                onConfirmRemove = { item ->
                    if (isCurrent()) {
                        if (
                            mode == StorageScreenMode.BIN
                        ) {
                            controller.deletePermanently(
                                item,
                                confirmed = true
                            )
                        } else {
                            controller.moveArchivedToBin(
                                item
                            )
                        }
                    }
                },

                onConfirmClearBin = {
                    if (
                        isCurrent() &&
                        mode == StorageScreenMode.BIN
                    ) {
                        controller.clearBin(
                            confirmed = true
                        )
                    }
                },

                onRetentionSelected = { value, confirmed ->
                    if (isCurrent()) {
                        controller.setRetention(value, confirmed)
                    }
                },

                onFeedbackShown =
                    controller::acknowledge
            )
        )
    }
}
