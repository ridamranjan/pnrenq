
package com.first.pnrenq.ui.storage

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.first.pnrenq.data.local.BinRetentionPreferences
import com.first.pnrenq.data.local.LocalPnrRepository
import com.first.pnrenq.data.local.PnrDatabase
import com.first.pnrenq.data.local.StoredPnrSummary
import com.first.pnrenq.data.mock.MockPnrData
import com.first.pnrenq.ui.navigation.Routes
import com.first.pnrenq.ui.navigation.pnrStorageDestinations
import com.first.pnrenq.ui.state.LocalPnrStorageDataSource
import com.first.pnrenq.ui.state.LocalPnrViewModelDataSource
import com.first.pnrenq.ui.state.PnrViewModel
import kotlinx.coroutines.runBlocking
import com.first.pnrenq.domain.time.BinRetention
import com.first.pnrenq.ui.state.PnrStorageState
import com.first.pnrenq.ui.theme.PnrenqTheme

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PnrStorageScreenTest {

    @get:Rule
    val rule =
        createAndroidComposeRule<ComponentActivity>()

    private val archived =
        StoredPnrSummary(
            pnrNumber = "1234567890",
            trainNumber = "12345",
            trainName = "Test Express",
            journeyDate = "2026-12-25",
            fromStation = "NDLS",
            toStation = "HWH",
            archivedAtMillis = 1000L,
            trashedAtMillis = null
        )

    private val trashed =
        archived.copy(
            trashedAtMillis = 2000L
        )

    private val recoverDescription =
        "Recover PNR ending in 7890"

    private val moveDescription =
        "Move to Bin PNR ending in 7890"

    private val deleteDescription =
        "Delete permanently PNR ending in 7890"

    private fun actions(
        onRecover: (StoredPnrSummary) -> Unit = {},
        onRemove: (StoredPnrSummary) -> Unit = {},
        onClear: () -> Unit = {},
        onRetry: () -> Unit = {}
    ) = StorageScreenActions(
        onBack = {},
        onRetry = onRetry,
        onRecover = onRecover,
        onConfirmRemove = onRemove,
        onConfirmClearBin = onClear,
        onRetentionSelected = { _, _ -> },
        onFeedbackShown = { _, _ -> }
    )

    private fun scrollToAction(
        description: String
    ) {
        rule.onNode(
            hasScrollAction()
        ).performScrollToNode(
            hasContentDescription(description)
        )
    }

    @Test
    fun archiveShowsMinimalMaskedCardAndRecoversExactRecord() {

        var recovered: StoredPnrSummary? =
            null

        rule.setContent {
            PnrenqTheme {
                PnrStorageScreen(
                    mode = StorageScreenMode.ARCHIVE,

                    state = PnrStorageState(
                        archived = listOf(archived),
                        isLoading = false
                    ),

                    actions = actions(
                        onRecover = {
                            recovered = it
                        }
                    )
                )
            }
        }

        scrollToAction(
            recoverDescription
        )

        rule.onNodeWithText(
            "PNR ending in 7890"
        ).assertExists()

        rule.onNodeWithText(
            "12345 · Test Express"
        ).assertExists()

        rule.onAllNodesWithText(
            archived.pnrNumber,
            substring = true
        ).assertCountEquals(0)

        rule.onAllNodesWithContentDescription(
            archived.pnrNumber,
            substring = true
        ).assertCountEquals(0)

        rule.onNodeWithText(
            "Passenger Information"
        ).assertDoesNotExist()

        rule.onNodeWithText(
            "Reservation Information"
        ).assertDoesNotExist()

        rule.onNodeWithText(
            "Refresh"
        ).assertDoesNotExist()

        rule.onNodeWithContentDescription(
            recoverDescription
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                archived,
                recovered
            )
        }
    }

    @Test
    fun archiveMoveRequiresConfirmationAndCancelPreservesItem() {

        val removed =
            mutableListOf<StoredPnrSummary>()

        rule.setContent {
            PnrenqTheme {
                PnrStorageScreen(
                    mode = StorageScreenMode.ARCHIVE,

                    state = PnrStorageState(
                        archived = listOf(archived),
                        isLoading = false
                    ),

                    actions = actions(
                        onRemove = {
                            removed.add(it)
                        }
                    )
                )
            }
        }

        scrollToAction(
            moveDescription
        )

        rule.onNodeWithContentDescription(
            moveDescription
        ).performClick()

        rule.onNodeWithText(
            "Move to Bin?"
        ).assertExists()

        rule.onNodeWithText(
            "Cancel"
        ).performClick()

        rule.runOnIdle {
            assertTrue(
                removed.isEmpty()
            )
        }

        rule.onNodeWithContentDescription(
            moveDescription
        ).performClick()

        rule.onNodeWithTag(
            "storage-confirm"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                listOf(archived),
                removed
            )
        }
    }

    @Test
    fun binRecoversOnTapAndShowsRetentionWithoutReservationStatus() {

        val recovered = mutableListOf<StoredPnrSummary>()

        rule.setContent {
            PnrenqTheme {
                PnrStorageScreen(
                    mode = StorageScreenMode.BIN,

                    state = PnrStorageState(
                        bin = listOf(trashed),
                        isLoading = false,

                        retention =
                            BinRetention.DAYS_30,

                        retentionReady =
                            true
                    ),

                    actions = actions(
                        onRecover = { item ->
                            recovered.add(item)
                        }
                    )
                )
            }
        }

        rule.onNodeWithText(
            "30 days (Default)",
            substring = true
        ).assertExists()

        rule.onNodeWithText("Change retention").assertIsEnabled()

        scrollToAction(
            recoverDescription
        )

        rule.onNodeWithText(
            "Eligible for deletion from",
            substring = true
        ).assertExists()

        rule.onNodeWithText(
            "CNF"
        ).assertDoesNotExist()

        rule.onNodeWithContentDescription(
            recoverDescription
        ).performClick()

        rule.onNodeWithText("Recover to").assertDoesNotExist()

        rule.runOnIdle {
            assertEquals(listOf(trashed), recovered)
        }
    }

    @Test
    fun recoveringAPreviouslyArchivedItemFromBinRestoresItToHome() {
        val activity = rule.activity
        val database = Room.inMemoryDatabaseBuilder(activity, PnrDatabase::class.java).build()
        try {
            val repository = LocalPnrRepository(database.pnrDao())
            val lifecycle = database.lifecycleDao()
            val record = MockPnrData.sample().first()

            runBlocking {
                val now = System.currentTimeMillis()
                repository.save(record)
                assertTrue(lifecycle.archive(record.pnrNumber, now))
                assertTrue(lifecycle.moveToBin(record.pnrNumber, now, fromArchive = true))
            }

            val factory = viewModelFactory {
                initializer {
                    PnrViewModel(
                        activity.application,
                        LocalPnrViewModelDataSource(repository),
                        lookup = { error("Recovery uses saved data") },
                        storageSource = LocalPnrStorageDataSource(
                            lifecycle,
                            BinRetentionPreferences(activity, "pnrenq_bin_recovery_test")
                        )
                    )
                }
            }
            lateinit var viewModel: PnrViewModel
            rule.activityRule.scenario.onActivity {
                viewModel = ViewModelProvider(it, factory)[PnrViewModel::class.java]
            }

            lateinit var navController: NavHostController
            rule.setContent {
                PnrenqTheme {
                    navController = rememberNavController()
                    NavHost(navController, startDestination = Routes.HOME) {
                        composable(Routes.HOME) { Text("Home destination") }
                        pnrStorageDestinations(navController, viewModel)
                    }
                }
            }

            rule.runOnIdle { navController.navigate(Routes.BIN) }
            rule.waitUntil(10_000) { viewModel.storage?.state?.value?.bin?.size == 1 }
            scrollToAction(recoverDescription)
            rule.onNodeWithContentDescription(recoverDescription).performClick()
            rule.waitUntil(10_000) { navController.currentDestination?.route == Routes.HOME }
            rule.onNodeWithText("Home destination").assertIsDisplayed()

            runBlocking {
                assertNull(lifecycle.getLifecycle(record.pnrNumber))
                assertEquals(record, repository.getByPnr(record.pnrNumber))
            }
        } finally {
            rule.activityRule.scenario.onActivity { it.viewModelStore.clear() }
            database.close()
        }
    }

    @Test
    fun changedBinEntryInvalidatesAnOpenPermanentDeletionDialog() {

        val initial = PnrStorageState(
            bin = listOf(trashed),
            isLoading = false,
            retentionReady = true
        )

        val state =
            mutableStateOf(initial)

        var deletes = 0

        rule.setContent {
            PnrenqTheme {
                PnrStorageScreen(
                    mode = StorageScreenMode.BIN,
                    state = state.value,

                    actions = actions(
                        onRemove = {
                            deletes++
                        }
                    )
                )
            }
        }

        scrollToAction(
            deleteDescription
        )

        rule.onNodeWithContentDescription(
            deleteDescription
        ).performClick()

        rule.onNodeWithText(
            "Delete permanently?"
        ).assertExists()

        rule.onNodeWithTag(
            "storage-confirm"
        ).assertIsEnabled()

        rule.runOnIdle {
            state.value = initial.copy(
                bin = listOf(
                    trashed.copy(
                        trashedAtMillis = 3000L
                    )
                )
            )
        }

        rule.onNodeWithTag(
            "storage-confirm"
        ).assertIsNotEnabled()

        rule.onNodeWithText(
            "Cancel"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                0,
                deletes
            )
        }

        rule.onNodeWithContentDescription(
            deleteDescription
        ).performClick()

        rule.onNodeWithTag(
            "storage-confirm"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                1,
                deletes
            )
        }
    }

    @Test
    fun clearBinRequiresConfirmationAndIsDisabledDuringOperations() {

        val initial = PnrStorageState(
            bin = listOf(trashed),
            isLoading = false,
            retentionReady = true
        )

        val state = mutableStateOf(
            initial.copy(
                busyPnrs = setOf(
                    trashed.pnrNumber
                )
            )
        )

        var clears = 0

        rule.setContent {
            PnrenqTheme {
                PnrStorageScreen(
                    mode = StorageScreenMode.BIN,
                    state = state.value,

                    actions = actions(
                        onClear = {
                            clears++
                        }
                    )
                )
            }
        }

        val clear =
            rule.onNodeWithContentDescription(
                "Delete all permanently"
            )

        clear.assertIsNotEnabled()

        scrollToAction(
            recoverDescription
        )

        rule.onNodeWithContentDescription(
            recoverDescription
        ).assertIsNotEnabled()

        rule.runOnIdle {
            state.value = initial
        }

        clear.assertIsEnabled()
            .performClick()

        rule.onNodeWithText(
            "Delete all permanently?"
        ).assertExists()

        rule.onNodeWithText(
            "Cancel"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                0,
                clears
            )
        }

        clear.performClick()

        rule.onNodeWithTag(
            "storage-confirm"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                1,
                clears
            )

            state.value = initial.copy(
                bin = emptyList()
            )
        }

        clear.assertIsNotEnabled()
    }

    @Test
    fun enlargedFontErrorOffersRetryAndDisablesStaleActions() {

        var retries = 0

        rule.setContent {
            val density =
                LocalDensity.current

            CompositionLocalProvider(
                LocalDensity provides Density(
                    density.density,
                    2f
                )
            ) {
                PnrenqTheme {

                    Box(
                        Modifier
                            .width(280.dp)
                            .fillMaxHeight()
                    ) {
                        PnrStorageScreen(
                            mode =
                                StorageScreenMode.ARCHIVE,

                            state = PnrStorageState(
                                archived = listOf(archived),
                                isLoading = false,

                                loadError =
                                    "Unable to load Archive and Bin. Please retry."
                            ),

                            actions = actions(
                                onRetry = {
                                    retries++
                                }
                            )
                        )
                    }
                }
            }
        }

        rule.onNode(
            hasScrollAction()
        ).performScrollToNode(
            hasText("Try again")
        )

        rule.onNodeWithText(
            "Try again"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                1,
                retries
            )
        }

        scrollToAction(
            recoverDescription
        )

        rule.onNodeWithContentDescription(
            recoverDescription
        ).assertIsNotEnabled()

        scrollToAction(
            moveDescription
        )

        rule.onNodeWithContentDescription(
            moveDescription
        ).assertIsNotEnabled()
    }
}
