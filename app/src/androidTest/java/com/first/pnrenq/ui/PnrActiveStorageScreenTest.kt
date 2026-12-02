package com.first.pnrenq.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.first.pnrenq.data.mock.MockPnrData
import com.first.pnrenq.ui.details.DetailsScreen
import com.first.pnrenq.ui.home.HomeScreen
import com.first.pnrenq.ui.theme.PnrenqTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PnrActiveStorageScreenTest {

    @get:Rule
    val rule =
        createAndroidComposeRule<ComponentActivity>()

    private val pnr =
        MockPnrData.sample(
            100000000L
        ).first()

    private val beforeJourney = Clock.fixed(Instant.parse("2026-11-30T00:00:00Z"), ZoneOffset.UTC)

    private val archive =
        "Archive saved PNR ending in 7890"

    private val delete =
        "Delete saved PNR ending in 7890"

    fun centerY(node: SemanticsNodeInteraction): Float =
        node.getUnclippedBoundsInRoot().let { (it.top.value + it.bottom.value) / 2 }

    @Test
    fun homeArchiveHasAccessibleTargetAndDeleteExplainsRecovery() {

        val busy = mutableStateOf(
            setOf(pnr.pnrNumber)
        )

        val archived =
            mutableListOf<String>()

        val deleted =
            mutableListOf<String>()

        rule.setContent {
            PnrenqTheme {
                HomeScreen(
                    pnrs = listOf(pnr),
                    onAddClick = {},
                    onPnrClick = {},
                    clock = beforeJourney,

                    busyPnrs = busy.value,

                    onArchivePnr = {
                        archived.add(it)
                    },

                    onDeletePnr = {
                        deleted.add(it)
                    }
                )
            }
        }

        rule.onNode(
            hasScrollAction()
        ).performScrollToNode(
            hasContentDescription(archive)
        )

        val action =
            rule.onNodeWithContentDescription(
                archive
            )

        rule.onNodeWithText("NDLS → HWH").assertExists()
        val copy = rule.onNodeWithContentDescription("Copy PNR ending in 7890")
        val deleteAction = rule.onNodeWithContentDescription(delete)
        val title = rule.onNodeWithText("12345 · Example Express", useUnmergedTree = true)
        val center = centerY(action)
        assertEquals(center, centerY(copy), 1f)
        assertEquals(center, centerY(deleteAction), 1f)
        assertEquals(center, centerY(title), 1f)

        action
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()

        rule.onNodeWithContentDescription(
            delete
        ).assertIsNotEnabled()

        rule.runOnIdle {
            busy.value = emptySet()
        }

        action
            .assertIsEnabled()
            .performClick()

        rule.runOnIdle {
            assertEquals(
                listOf(pnr.pnrNumber),
                archived
            )
        }

        rule.onNodeWithContentDescription(
            delete
        ).performClick()

        rule.onNodeWithText(
            "You can recover it from Settings",
            substring = true
        ).assertExists()

        rule.onNodeWithText(
            "Cancel"
        ).performClick()

        rule.runOnIdle {
            assertTrue(
                deleted.isEmpty()
            )
        }

        rule.onNodeWithContentDescription(
            delete
        ).performClick()

        rule.onNodeWithText(
            "Delete",
            substring = false
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                listOf(pnr.pnrNumber),
                deleted
            )
        }
    }

    @Test
    fun detailsArchiveAndDeleteShareBusyGuardAndUseSeparateActions() {

        val busy =
            mutableStateOf(true)

        var archives = 0
        var deletes = 0

        rule.setContent {
            PnrenqTheme {
                Box(Modifier.width(300.dp)) {
                    DetailsScreen(
                        pnr = pnr,
                        isRefreshing = busy.value,
                        onRefresh = {},

                        onDelete = {
                            deletes++
                        },

                        onBack = {},

                        isBusy = busy.value,
                        clock = beforeJourney,

                        onArchive = {
                            archives++
                        }
                    )
                }
            }
        }

        val action =
            rule.onNodeWithContentDescription(
                archive
            )

        val trainNumber = rule.onNodeWithText("TRAIN " + pnr.trainNumber)
        val refresh = rule.onNodeWithContentDescription("Refresh PNR ending in 7890")
        val deleteAction = rule.onNodeWithContentDescription(delete)
        val rowCenter = centerY(trainNumber)
        assertEquals(rowCenter, centerY(refresh), 1f)
        assertEquals(rowCenter, centerY(action), 1f)
        assertEquals(rowCenter, centerY(deleteAction), 1f)

        action
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()

        rule.onNodeWithContentDescription(
            delete
        ).assertIsNotEnabled()

        rule.runOnIdle {
            busy.value = false
        }

        action
            .assertIsEnabled()
            .performClick()

        rule.runOnIdle {
            assertEquals(
                1,
                archives
            )

            assertEquals(
                0,
                deletes
            )
        }

        rule.onNodeWithContentDescription(
            delete
        ).performClick()

        rule.onNodeWithText(
            "You can recover it from Settings",
            substring = true
        ).assertExists()

        rule.onNodeWithText(
            "Delete",
            substring = false
        ).performClick()

        rule.runOnIdle {
            assertEquals(
                1,
                deletes
            )
        }
    }
}