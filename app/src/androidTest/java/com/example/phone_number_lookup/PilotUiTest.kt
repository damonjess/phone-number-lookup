package com.example.phone_number_lookup

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.phone_number_lookup.ui.components.EmailScanPrivacyNotice
import com.example.phone_number_lookup.ui.components.PilotScanPrivacyNotice
import com.example.phone_number_lookup.ui.components.UnifiedEvidenceCard
import com.example.phone_number_lookup.ui.screens.PilotTargetInputCard
import com.example.phone_number_lookup.ui.theme.PhonenumberlookupTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Compose UI tests for the Pilot scan controls, the local-network permission explanation,
 * the privacy notices and an email result card. Run with `connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class PilotUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun TargetCard(
        isInvestigating: Boolean,
        onLaunch: () -> Unit = {},
        onCancel: () -> Unit = {},
    ) {
        PhonenumberlookupTheme {
            PilotTargetInputCard(
                input = "target@example.com",
                selectedType = PilotTargetType.EMAIL,
                locationHint = "",
                aliasesInput = "",
                isContextExpanded = false,
                isInvestigating = isInvestigating,
                progressDone = if (isInvestigating) 1 else 0,
                progressTotal = if (isInvestigating) 5 else 0,
                progressLabel = if (isInvestigating) "Checking email sources" else null,
                startedAt = 1L,
                onInputChange = {},
                onTypeSelect = {},
                onLocationChange = {},
                onAliasesChange = {},
                onToggleContext = {},
                onLaunch = onLaunch,
                onCancel = onCancel,
                hasReport = false,
                onClearInput = {},
                onClearAll = {}
            )
        }
    }

    @Test
    fun idleCardStartsTheScan() {
        var launched = false
        composeRule.setContent { TargetCard(isInvestigating = false, onLaunch = { launched = true }) }

        composeRule.onNodeWithText("LAUNCH PILOT INVESTIGATION").assertIsDisplayed().performClick()
        assertTrue("Launch must call the scan callback", launched)
        composeRule.onNodeWithText("Cancel scan").assertDoesNotExist()
    }

    @Test
    fun runningCardShowsCancelScanAndCallsBack() {
        var cancelled = false
        composeRule.setContent { TargetCard(isInvestigating = true, onCancel = { cancelled = true }) }

        composeRule.onNodeWithText("CHECKS RUNNING...").assertIsDisplayed()
        composeRule.onNodeWithText("Cancel scan").assertIsDisplayed().performClick()
        assertTrue("Cancel scan must call the cancel callback", cancelled)
    }

    @Test
    fun permissionDialogExplainsWhyBeforeAsking() {
        var allowed = false
        var dismissed = false
        composeRule.setContent {
            PhonenumberlookupTheme {
                LocalNetworkPermissionDialog(
                    onAllow = { allowed = true },
                    onNotNow = { dismissed = true },
                )
            }
        }

        composeRule.onNodeWithText("Local network access").assertIsDisplayed()
        composeRule.onNodeWithText("PC bridge", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Allow").assertIsDisplayed().performClick()
        assertTrue("Allow must call the allow callback", allowed)
        composeRule.onNodeWithText("Not now").assertIsDisplayed().performClick()
        assertTrue("Not now must call the dismiss callback", dismissed)
    }

    @Test
    fun pilotNoticeNamesDataAndDestinations() {
        composeRule.setContent { PhonenumberlookupTheme { PilotScanPrivacyNotice() } }

        composeRule.onNodeWithText("Pilot sends the target you enter", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Google Gemini", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("PC bridge", substring = true).assertIsDisplayed()
    }

    @Test
    fun emailNoticeNamesRegistrationChecksAndBridge() {
        composeRule.setContent { PhonenumberlookupTheme { EmailScanPrivacyNotice() } }

        composeRule.onNodeWithText("account-registration checks", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Wix", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("PC bridge", substring = true).assertIsDisplayed()
    }

    @Test
    fun emailResultCardShowsTheRegistrationFinding() {
        val evidence = UnifiedScanEvidence(
            target = "target@example.com",
            scanType = "Email",
            startedAt = 1_700_000_000_000L,
            items = listOf(
                UnifiedEvidenceItem(
                    id = "anydo-1",
                    kind = EvidenceKind.ACCOUNT,
                    title = "Any.do",
                    value = "target@example.com",
                    source = "Any.do",
                    confidence = EvidenceConfidence.MODERATE,
                    detail = "Registered response",
                )
            ),
            sources = listOf(
                UnifiedSourceStatus(
                    source = "Any.do",
                    state = EvidenceSourceState.RESULTS,
                    detail = "Matched a site-specific positive marker",
                    resultCount = 1,
                )
            ),
        )
        composeRule.setContent {
            PhonenumberlookupTheme {
                UnifiedEvidenceCard(report = evidence, onOpenUrl = {})
            }
        }

        composeRule.onNodeWithText("Cross-scanner evidence").assertIsDisplayed()
        // The site name appears as the finding title and in the source line.
        composeRule.onAllNodesWithText("Any.do")[0].assertIsDisplayed()
        composeRule.onNodeWithText("target@example.com").assertIsDisplayed()
    }
}
