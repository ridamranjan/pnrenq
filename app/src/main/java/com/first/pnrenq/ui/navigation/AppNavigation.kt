package com.first.pnrenq.ui.navigation

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.first.pnrenq.BuildConfig
import com.first.pnrenq.ui.add.AddPnrScreen
import com.first.pnrenq.ui.details.DetailsScreen
import com.first.pnrenq.ui.home.HomeScreen
import com.first.pnrenq.ui.legal.PoliciesScreen
import com.first.pnrenq.ui.settings.SettingsScreen
import com.first.pnrenq.ui.settings.StorageSettingsActions
import com.first.pnrenq.ui.state.PnrNavigationEvent
import com.first.pnrenq.ui.state.PnrViewModel
import com.first.pnrenq.ui.state.homeFeedback
import com.first.pnrenq.ui.state.detailsFeedback
import com.first.pnrenq.ui.state.busyPnrs
import com.first.pnrenq.ui.state.recordState
import com.first.pnrenq.ui.state.databaseReadFailed
import com.first.pnrenq.ui.state.activeStorageFeedback
import com.first.pnrenq.ui.state.storageFeedbackKey
import com.first.pnrenq.ui.theme.AppScreenBackground
import com.first.pnrenq.ui.theme.PnrScreenType
import com.first.pnrenq.ui.theme.AppThemeMode
import com.first.pnrenq.ui.theme.AppThemePalette
import com.first.pnrenq.ui.theme.AppThemeStyle
import com.first.pnrenq.ui.theme.AppTimeFormat
import com.first.pnrenq.ui.theme.ThemeSettings
import java.util.UUID
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first

@Composable
fun AppNavigation(
    themeSettings: ThemeSettings,
    onThemeModeSelected: (AppThemeMode) -> Unit,
    onThemePaletteSelected: (AppThemePalette) -> Unit,
    onThemeStyleSelected: (AppThemeStyle) -> Unit,
    onTimeFormatSelected: (AppTimeFormat) -> Unit,
    onThemeReset: () -> Unit,
    modifier: Modifier = Modifier
) {
    val navController = rememberNavController()
    val context = LocalContext.current

    val pnrViewModel: PnrViewModel = viewModel()

    val lifecycleOwner = LocalLifecycleOwner.current

    /* =====================================================
       EXTERNAL LINKS
    ===================================================== */

    fun openExternalLink(url: String) {
        try {
            val intent = Intent(
                Intent.ACTION_VIEW,
                Uri.parse(url)
            ).apply {
                addCategory(Intent.CATEGORY_BROWSABLE)
            }

            context.startActivity(intent)

        } catch (_: ActivityNotFoundException) {
            Toast.makeText(
                context,
                "No browser available to open this link.",
                Toast.LENGTH_SHORT
            ).show()

        } catch (_: SecurityException) {
            Toast.makeText(
                context,
                "Unable to open this external link.",
                Toast.LENGTH_SHORT
            ).show()

        } catch (_: IllegalArgumentException) {
            Toast.makeText(
                context,
                "Invalid external link.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun openProjectLink(path: String = "") {
        val repo = BuildConfig.GITHUB_REPO_URL
            .trim()
            .trimEnd('/')

        if (repo.isBlank()) {
            Toast.makeText(
                context,
                "Project link is not configured.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        val parsedRepo = Uri.parse(repo)

        if (
            parsedRepo.scheme != "https" ||
            parsedRepo.host != "github.com" ||
            parsedRepo.encodedQuery != null ||
            parsedRepo.encodedFragment != null
        ) {
            Toast.makeText(
                context,
                "Invalid project repository URL.",
                Toast.LENGTH_SHORT
            ).show()

            return
        }

        openExternalLink(repo + path)
    }

    /* =====================================================
       SCOPED NAVIGATION EVENTS
    ===================================================== */

    LaunchedEffect(
        navController,
        pnrViewModel,
        lifecycleOwner
    ) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(
            Lifecycle.State.RESUMED
        ) {
            if (navController.currentBackStackEntry == null) {
                navController.currentBackStackEntryFlow.first()
            }

            pnrViewModel.navigationEvents.collect { event ->

                val entry = navController.currentBackStackEntry

                val route = entry?.destination?.route

                val requestId = if (route == Routes.ADD) {
                    entry?.savedStateHandle
                        ?.get<String>(ADD_REQUEST_KEY)
                } else {
                    null
                }

                if (
                    shouldHandleNavigationEvent(
                        event = event,
                        route = route,
                        activeEntryId = entry?.id,
                        activePnr = entry?.arguments
                            ?.getString(Routes.DETAILS_ARG),
                        activeAddRequestId = requestId
                    )
                ) {
                    when (event) {
                        is PnrNavigationEvent.OpenDetails -> {
                            navController.navigate(
                                Routes.details(event.pnr)
                            ) {
                                popUpTo(Routes.ADD) {
                                    inclusive = true
                                }
                            }
                        }

                        is PnrNavigationEvent.ReturnAfterDelete -> {
                            navController.popBackStack()
                        }
                    }
                }
            }
        }
    }

    /* =====================================================
       SHARED STORAGE CONTROLLER
    ===================================================== */

    val storageController =
        checkNotNull(pnrViewModel.storage)

    fun isCurrent(
        entry: NavBackStackEntry
    ): Boolean =
        navController.currentBackStackEntry?.id == entry.id &&
                entry.lifecycle.currentState.isAtLeast(
                    Lifecycle.State.RESUMED
                )

    /**
     * Storage mutations must originate from the current destination
     * and reference a readable, active, idle reservation.
     */
    fun activeActionAllowed(
        entry: NavBackStackEntry,
        pnr: String
    ): Boolean {
        val current = pnrViewModel.state.value

        return isCurrent(entry) &&
                !current.isLoading &&
                !current.databaseReadFailed() &&
                current.pnrs.any { it.pnrNumber == pnr } &&
                !current.isBusy(pnr) &&
                pnr !in storageController.state.value.busyPnrs
    }

    /**
     * Keep feedback acknowledgement scoped to its original owner.
     */
    fun acknowledge(
        pnr: String,
        id: Long
    ) {
        val key = storageFeedbackKey(pnr, id)

        if (key != null) {
            storageController.acknowledge(
                key,
                -id
            )
        } else {
            pnrViewModel.clearOperationMessage(
                pnr,
                id
            )
        }
    }

    /* =====================================================
       FOREGROUND BIN CLEANUP
    ===================================================== */

    LaunchedEffect(
        storageController,
        lifecycleOwner
    ) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(
            Lifecycle.State.STARTED
        ) {
            storageController.runForegroundCleanup()
        }
    }

    /* =====================================================
       NAVIGATION HOST
    ===================================================== */

    NavHost(
        navController = navController,
        startDestination = Routes.HOME,
        modifier = modifier,

        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
        predictivePopEnterTransition = { EnterTransition.None },
        predictivePopExitTransition = { ExitTransition.None }
    ) {

        /* =================================================
           HOME
        ================================================= */

        composable(Routes.HOME) { entry ->
            val state by pnrViewModel.state.collectAsStateWithLifecycle()
            val storage by storageController.state.collectAsStateWithLifecycle()
            val actionsBlocked = state.isLoading || state.databaseReadFailed()
            val blockedPnrs = remember(actionsBlocked, state.pnrs) {
                if (actionsBlocked) state.pnrs.mapTo(mutableSetOf()) { it.pnrNumber } else emptySet()
            }
            val busyPnrs = remember(
                state.checkingPnr, state.refreshingPnrs, state.deletingPnrs, storage.busyPnrs, blockedPnrs
            ) {
                state.busyPnrs() + storage.busyPnrs + blockedPnrs
            }

            AppScreenBackground(
                screen = PnrScreenType.HOME
            ) {
                val openAddPnr: () -> Unit = {
                    if (
                        navController.currentBackStackEntry?.id ==
                        entry.id
                    ) {
                        pnrViewModel.clearAddError()

                        navController.navigate(
                            Routes.ADD
                        ) {
                            launchSingleTop = true
                        }
                    }
                }

                HomeScreen(
                    pnrs = state.pnrs,
                    isLoading = state.isLoading,
                    loadError = state.loadError,
                    unreadablePnrs = state.unreadablePnrs,

                    deletingPnrs =
                        state.deletingPnrs + storage.busyPnrs,

                    busyPnrs = busyPnrs,

                    feedback =
                        state.homeFeedback()
                            ?: storage.activeStorageFeedback(),

                    onFeedbackShown = ::acknowledge,

                    onRetry = {
                        pnrViewModel.loadSavedPnrs()
                    },

                    onAddClick = openAddPnr,

                    onPnrClick = { pnr ->
                        if (
                            isCurrent(entry) &&
                            pnr !in pnrViewModel.state.value.deletingPnrs &&
                            pnr !in storageController.state.value.busyPnrs
                        ) {
                            navController.navigate(
                                Routes.details(pnr)
                            ) {
                                launchSingleTop = true
                            }
                        }
                    },

                    onDeletePnr = { pnr ->
                        if (activeActionAllowed(entry, pnr)) {
                            storageController.moveToBin(
                                pnr,
                                entry.id
                            )
                        }
                    },

                    onArchivePnr = { pnr ->
                        if (activeActionAllowed(entry, pnr)) {
                            storageController.archive(
                                pnr,
                                entry.id
                            )
                        }
                    },

                    onSettingsClick = {
                        navController.navigate(
                            Routes.SETTINGS
                        ) {
                            launchSingleTop = true
                        }
                    }
                )
            }
        }

        /* =================================================
           ADD PNR
        ================================================= */

        composable(Routes.ADD) { entry ->
            val state by pnrViewModel.state.collectAsStateWithLifecycle()

            AppScreenBackground(
                screen = PnrScreenType.ADD_PNR
            ) {
                AddPnrScreen(
                    isChecking = state.isChecking,
                    errorMessage = state.addError,

                    onBack = {
                        if (
                            navController.currentBackStackEntry?.id ==
                            entry.id &&
                            !pnrViewModel.state.value.isChecking
                        ) {
                            navController.popBackStack()
                        }
                    },

                    onCheck = { pnr ->
                        val current = pnrViewModel.state.value

                        if (
                            navController.currentBackStackEntry?.id ==
                            entry.id &&
                            !current.isChecking &&
                            !current.isBusy(pnr) &&
                            pnr !in storageController.state.value.busyPnrs
                        ) {
                            val requestId =
                                UUID.randomUUID().toString()

                            entry.savedStateHandle[
                                ADD_REQUEST_KEY
                            ] = requestId

                            pnrViewModel.checkPnr(
                                pnr,
                                requestId
                            )
                        }
                    },

                    onInputChanged = {
                        if (
                            navController.currentBackStackEntry?.id ==
                            entry.id &&
                            !pnrViewModel.state.value.isChecking
                        ) {
                            entry.savedStateHandle
                                .remove<String>(
                                    ADD_REQUEST_KEY
                                )

                            pnrViewModel.clearAddError()
                        }
                    }
                )
            }
        }

        /* =================================================
           DETAILS
        ================================================= */

        composable(
            route = Routes.DETAILS,
            arguments = listOf(
                navArgument(Routes.DETAILS_ARG) {
                    type = NavType.StringType
                }
            )
        ) { entry ->
            val state by pnrViewModel.state.collectAsStateWithLifecycle()
            val storage by storageController.state.collectAsStateWithLifecycle()

            AppScreenBackground(
                screen = PnrScreenType.DETAILS
            ) {
                val pnrNumber = entry.arguments
                    ?.getString(Routes.DETAILS_ARG)
                    .orEmpty()

                val currentPnr = remember(state.pnrs, pnrNumber) {
                    state.pnrs.firstOrNull { it.pnrNumber == pnrNumber }
                }
                val databaseReadFailed = state.databaseReadFailed()
                val hasReadableRecord = currentPnr != null

                DetailsScreen(
                    pnr = currentPnr,
                    isLoading = state.isLoading,

                    recordState =
                        state.recordState(pnrNumber, hasReadableRecord),

                    loadError = state.loadError.takeIf {
                        databaseReadFailed
                    },

                    isRefreshing =
                        pnrNumber in state.refreshingPnrs ||
                                pnrNumber in state.deletingPnrs ||
                                pnrNumber in storage.busyPnrs,

                    isBusy = state.isBusy(pnrNumber) ||
                        pnrNumber in storage.busyPnrs ||
                        (hasReadableRecord && (state.isLoading || databaseReadFailed)),

                    feedback =
                        state.detailsFeedback(pnrNumber)
                            ?: storage.activeStorageFeedback(pnrNumber),

                    onFeedbackShown = ::acknowledge,

                    onRetry = {
                        pnrViewModel.loadSavedPnrs()
                    },

                    onRefresh = {
                        if (
                            navController.currentBackStackEntry?.id ==
                            entry.id &&
                            !pnrViewModel.state.value.isBusy(pnrNumber) &&
                            pnrNumber !in storageController.state.value.busyPnrs
                        ) {
                            pnrViewModel.refreshPnr(
                                pnrNumber
                            )
                        }
                    },

                    onDelete = {
                        if (
                            activeActionAllowed(entry, pnrNumber)
                        ) {
                            storageController.moveToBin(
                                pnrNumber,
                                entry.id
                            )
                        }
                    },

                    onArchive = {
                        if (
                            activeActionAllowed(entry, pnrNumber)
                        ) {
                            storageController.archive(
                                pnrNumber,
                                entry.id
                            )
                        }
                    },

                    onBack = {
                        navController.popBackStack()
                    }
                )
            }
        }

        /* =================================================
           SETTINGS
        ================================================= */

        composable(Routes.SETTINGS) { entry ->

            fun isCurrent(): Boolean =
                navController.currentBackStackEntry?.id ==
                        entry.id &&
                        entry.lifecycle.currentState.isAtLeast(
                            Lifecycle.State.RESUMED
                        )

            AppScreenBackground(
                screen = PnrScreenType.SETTINGS
            ) {
                SettingsScreen(
                    settings = themeSettings,

                    onModeSelected =
                        onThemeModeSelected,

                    onPaletteSelected =
                        onThemePaletteSelected,

                    onStyleSelected =
                        onThemeStyleSelected,

                    onTimeFormatSelected =
                        onTimeFormatSelected,

                    onReset = onThemeReset,

                    onBack = {
                        navController.popBackStack()
                    },

                    onPoliciesClick = {
                        navController.navigate(
                            Routes.POLICIES
                        ) {
                            launchSingleTop = true
                        }
                    },

                    onReportBug = {
                        openProjectLink("/issues")
                    },

                    onViewSource = {
                        openProjectLink()
                    },

                    storage = StorageSettingsActions(
                        onArchive = {
                            if (isCurrent()) {
                                navController.navigate(
                                    Routes.ARCHIVE
                                ) {
                                    launchSingleTop = true
                                }
                            }
                        },

                        onBin = {
                            if (isCurrent()) {
                                navController.navigate(
                                    Routes.BIN
                                ) {
                                    launchSingleTop = true
                                }
                            }
                        }
                    )
                )
            }
        }

        /* =================================================
           POLICIES AND LEGAL
        ================================================= */

        composable(Routes.POLICIES) {

            AppScreenBackground(
                screen = PnrScreenType.SETTINGS
            ) {
                PoliciesScreen(
                    onBack = {
                        navController.popBackStack()
                    },

                    onReportBug = {
                        openProjectLink("/issues")
                    },

                    onOpenLicense = {
                        openProjectLink(
                            "/blob/main/LICENSE.md"
                        )
                    }
                )
            }
        }

        /* =================================================
           ARCHIVE AND BIN
        ================================================= */

        pnrStorageDestinations(
            navController = navController,
            viewModel = pnrViewModel
        )
    }
}
