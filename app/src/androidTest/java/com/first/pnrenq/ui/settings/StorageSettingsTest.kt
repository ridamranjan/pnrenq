package com.first.pnrenq.ui.settings

import androidx.activity.ComponentActivity

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.runtime.mutableStateOf

import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule

import androidx.test.ext.junit.runners.AndroidJUnit4

import com.first.pnrenq.domain.time.BinRetention
import com.first.pnrenq.ui.state.PnrStorageState
import com.first.pnrenq.ui.theme.PnrenqTheme
import com.first.pnrenq.ui.theme.ThemeSettings

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageSettingsTest {

    @get:Rule
    val rule =
        createAndroidComposeRule<ComponentActivity>()

    private val ready =
        PnrStorageState(
            isLoading = false,
            retentionReady = true
        )

    @Test
    fun settingsStorageEntriesAndAppearanceResetUseIndependentActions() {

        var archives = 0

        var bins = 0

        var resets = 0

        rule.setContent {
            PnrenqTheme {
                SettingsScreen(
                    settings = ThemeSettings(),

                    onModeSelected = {},
                    onPaletteSelected = {},
                    onStyleSelected = {},
                    onTimeFormatSelected = {},

                    onReset = {
                        resets++
                    },

                    onBack = {},
                    onPoliciesClick = {},
                    onReportBug = {},
                    onViewSource = {},

                    storage = StorageSettingsActions(
                        onArchive = {
                            archives++
                        },

                        onBin = {
                            bins++
                        }
                    )
                )
            }
        }

        rule.onNodeWithText(
            "Archive"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "Reset to Default"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "Bin"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText("Change retention").assertDoesNotExist()

        rule.runOnIdle {
            assertEquals(
                1,
                archives
            )

            assertEquals(
                1,
                bins
            )

            assertEquals(
                1,
                resets
            )


        }
    }

    @Test
    fun shorterRetentionRequiresExplicitApplyAndCancelDoesNotWrite() {

        val changes =
            mutableListOf<Pair<BinRetention, Boolean>>()

        rule.setContent {
            PnrenqTheme {
                Column(
                    modifier = Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {
                    BinRetentionSettings(
                        state = ready,
                        onRetentionSelected = { choice, confirmed ->
                            changes.add(
                                choice to confirmed
                            )
                        },
                        onFeedbackDismissed = {}
                    )
                }
            }
        }

        rule.onNodeWithText(
            "Change retention"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "7 days"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "Shorter retention may permanently delete existing Bin items " +
                    "immediately. This cannot be undone."
        ).performScrollTo()
            .assertExists()

        rule.onNodeWithText(
            "Cancel"
        ).performClick()

        rule.runOnIdle {
            assertTrue(
                changes.isEmpty()
            )
        }

        rule.onNodeWithText(
            "Change retention"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "7 days"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "Apply and allow deletion"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                listOf(
                    BinRetention.DAYS_7 to true
                ),
                changes
            )
        }
    }

    @Test
    fun retentionChangeInvalidatesDialogAndNeverDoesNotRequireShorteningConfirmation() {

        val state =
            mutableStateOf(ready)

        val changes =
            mutableListOf<Pair<BinRetention, Boolean>>()

        rule.setContent {
            PnrenqTheme {
                Column(
                    modifier = Modifier.verticalScroll(
                        rememberScrollState()
                    )
                ) {
                    BinRetentionSettings(
                        state = state.value,

                        onRetentionSelected = { choice, confirmed ->
                            changes.add(
                                choice to confirmed
                            )
                        },
                        onFeedbackDismissed = {}
                    )
                }
            }
        }

        rule.onNodeWithText(
            "Change retention"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "7 days"
        ).performScrollTo()
            .performClick()

        // Simulate another setting update while
        // the original confirmation remains open.
        rule.runOnIdle {
            state.value = ready.copy(
                retention = BinRetention.DAYS_60
            )
        }

        rule.onNodeWithText(
            "Apply and allow deletion"
        ).assertIsNotEnabled()

        rule.onNodeWithText(
            "Cancel"
        ).performClick()

        rule.onNodeWithText(
            "Change retention"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "Never automatically delete"
        ).performScrollTo()
            .performClick()

        rule.onNodeWithText(
            "Apply"
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                listOf(
                    BinRetention.NEVER to false
                ),
                changes
            )
        }
    }
}