package io.wolftown.lauschig.ui.setup

import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assert
import android.view.View
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.wolftown.lauschig.serverqr.ServerQrError
import io.wolftown.lauschig.ui.LauschigTheme
import io.wolftown.lauschig.ui.common.accessibilityInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertIsNotSelected
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w400dp-h1200dp")
class SetupScreenTest {
    @get:Rule val rule = createComposeRule()
    private var backs = 0

    private fun show(state: SetupUiState) = rule.setContent {
        LauschigTheme {
            SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, onBack = { backs++ })
        }
    }

    @Test fun bothAddresses_haveTheirSchemeChoice_withTheDefaults_andReportAChange() {
        val picked = mutableListOf<String>()
        rule.setContent {
            LauschigTheme {
                SetupScreen(
                    SetupUiState(), {}, {}, {}, {}, {}, {}, {}, {}, {},
                    onLocalScheme = { picked += "local:" + it.name }, onPublicScheme = { picked += "public:" + it.name },
                )
            }
        }
        rule.onNodeWithTag("setupLocalScheme").assertExists()
        rule.onNodeWithTag("setupPublicScheme").assertExists()
        rule.onNodeWithTag("setupLocalScheme_http").assertIsSelected()
        rule.onNodeWithTag("setupLocalScheme_https").assertIsNotSelected()
        rule.onNodeWithTag("setupPublicScheme_https").assertIsSelected()
        rule.onNodeWithTag("setupLocalScheme_https").performClick()
        rule.onNodeWithTag("setupPublicScheme_http").performClick()
        assertEquals(listOf("local:HTTPS", "public:HTTP"), picked)
    }

    @Test fun theCertificateSwitch_showsWithAnHttpsAddress_andWarnsWhileOn() {
        var state by mutableStateOf(SetupUiState(local = "192.168.1.5:13378"))
        val switched = mutableListOf<Boolean>()
        rule.setContent {
            LauschigTheme { SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, onInsecureTls = { switched += it }) }
        }
        rule.onNodeWithTag("setupInsecureTls").assertDoesNotExist()
        state = state.copy(public = "abs.example.org")
        rule.onNodeWithTag("setupInsecureTls").assertExists()
        rule.onNodeWithTag("setupInsecureTlsWarning").assertDoesNotExist()
        rule.onNodeWithTag("setupInsecureTls").performClick()
        assertEquals(listOf(true), switched)
        state = state.copy(insecureTls = true)
        rule.onNodeWithTag("setupInsecureTlsWarning").assertExists()
    }

    @Test fun theCertificateSwitch_isFixedOnTheWayOfAForgottenPin() {
        show(SetupUiState(public = "abs.example.org", insecureTls = true, unlockServerId = "aaaaaaaaaaaaaaaa"))
        rule.onNodeWithTag("setupInsecureTls").assertIsNotEnabled()
    }

    @Test fun theFirstForm_asAlways_withoutAWayBack() {
        show(SetupUiState())
        rule.onNodeWithText("Connect to Audiobookshelf").assertExists()
        rule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test fun addingAProfile_saysSo_withAWayBack() {
        show(SetupUiState(addProfile = true))
        rule.onNodeWithText("Add profile").assertExists()
        rule.onNodeWithText("Connect to Audiobookshelf").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun addingWhileSomeoneIsActive_saysThatOneStays() {
        show(SetupUiState(addProfile = true, nobodyActive = false))
        rule.onNodeWithText("The current one stays signed in", substring = true).assertExists()
    }

    /** Task 2's re-review: the form from the picker must not flash that someone stays signed in. */
    @Test fun addingBeforeItIsKnownWhoIsActive_saysNeither() {
        show(SetupUiState(addProfile = true))
        rule.onNodeWithText("The current one", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Sign in with another account", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Add profile").assertExists()
    }

    /** From „Wer hört zu?“: nobody is active. */
    @Test fun addingWithNobodyActive_saysNothingAboutACurrentAccount() {
        show(SetupUiState(addProfile = true, nobodyActive = true))
        rule.onNodeWithText("The current one", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Sign in with another account", substring = true).assertExists()
    }

    /** A live region speaks when a node it knows changes: the first wrong password must be heard too. */
    @Test fun anErrorIsAnnounced_onANodeThatWasThereBefore() {
        var state by mutableStateOf(SetupUiState(addProfile = true))
        rule.setContent { LauschigTheme { SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        val line = rule.onNodeWithTag("setupError")
        val before = line.fetchSemanticsNode().id
        assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, line.accessibilityInfo()!!.liveRegion)
        assertFalse(SemanticsProperties.ContentDescription in line.fetchSemanticsNode().config)

        state = state.copy(error = SetupError.WRONG_LOGIN)
        rule.waitForIdle()
        assertEquals(before, line.fetchSemanticsNode().id)
        assertEquals(listOf("Username or password is wrong."), line.fetchSemanticsNode().config[SemanticsProperties.ContentDescription])

        // Another error on the same node, and gone again when the fields change.
        state = state.copy(error = SetupError.UNREACHABLE)
        rule.waitForIdle()
        assertEquals(before, line.fetchSemanticsNode().id)
        state = state.copy(error = null)
        rule.waitForIdle()
        assertEquals(before, line.fetchSemanticsNode().id)
        assertFalse(SemanticsProperties.ContentDescription in line.fetchSemanticsNode().config)
    }

    @Test fun withoutAnError_theLineTakesNoRoom() {
        show(SetupUiState(addProfile = true))
        val height = rule.onNodeWithTag("setupError").fetchSemanticsNode().boundsInRoot.height
        assertTrue("$height", height in 0.5f..2f)
    }

    @Test fun anErrorCanBeSeen() {
        show(SetupUiState(error = SetupError.WRONG_LOGIN))
        val line = rule.onNodeWithTag("setupError").fetchSemanticsNode().boundsInRoot
        assertTrue(line.height > 20f)
    }

    /** Task 3.6. */
    @Test fun aForgottenPin_saysWhoAndWhatHappens_withAWayBack_andTheAddressesAreFixed() {
        show(SetupUiState(unlockServerId = "aaaaaaaaaaaaaaaa", unlockName = "kind", username = "kind", public = "abs.example.org"))
        rule.onNodeWithText("Remove the protection").assertExists()
        rule.onNodeWithText("Sign in as kind. The protection of this profile is then removed and you switch to it.").assertExists()
        rule.onNodeWithTag("setupLocal").assertIsNotEnabled()
        rule.onNodeWithTag("setupPublic").assertIsNotEnabled()
        listOf("setupLocalScheme_http", "setupLocalScheme_https", "setupPublicScheme_http", "setupPublicScheme_https")
            .forEach { rule.onNodeWithTag(it).assertIsNotEnabled() }
        rule.onNodeWithTag("ssidCheckbox").assertIsNotEnabled() // no local address
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    /** I1 of Task 2: the words of a refusal come on the node that was there before. */
    @Test fun anotherAccount_isSaid_onTheLineThatWasThere() {
        var state by mutableStateOf(SetupUiState(unlockServerId = "aaaaaaaaaaaaaaaa", unlockName = "kind"))
        rule.setContent { LauschigTheme { SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        val line = rule.onNodeWithTag("setupError")
        val before = line.fetchSemanticsNode().id
        state = state.copy(error = SetupError.UNLOCK_OTHER_ACCOUNT)
        rule.waitForIdle()
        assertEquals(before, line.fetchSemanticsNode().id)
        assertEquals(listOf("That is a different account. Nothing has changed."), line.fetchSemanticsNode().config[SemanticsProperties.ContentDescription])
    }

    // A 20-character password on a slow tablet: the user must be able to see what landed in the field.
    private val secret = "kein-echtes-Passwort"

    private val dots = "\u2022".repeat(secret.length)

    /**
     * What the field draws: dots while hidden, the password itself when shown. Not the Password flag:
     * Compose Foundation 1.12.1 never updates it once the field exists (no store of isPassword in
     * CoreTextFieldSemanticsModifierNode.updateNodeSemantics), so it stays set while the text is shown.
     */
    private fun SemanticsNodeInteraction.drawn(): String = fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun SemanticsNodeInteraction.isHidden() = drawn() == dots

    private fun SemanticsNodeInteraction.isShown() = drawn() == secret

    @Test fun thePassword_isHiddenAtFirst_andCanBeShownAndHiddenAgain() {
        show(SetupUiState(password = secret))
        val field = rule.onNodeWithTag("setupPassword")
        assertTrue(field.isHidden())
        rule.onNodeWithContentDescription("Hide password").assertDoesNotExist()

        rule.onNodeWithContentDescription("Show password").performClick()
        assertTrue(field.isShown())
        rule.onNodeWithContentDescription("Show password").assertDoesNotExist()

        rule.onNodeWithContentDescription("Hide password").performClick()
        assertTrue(field.isHidden())
    }

    /** Back from another page (the navigation keeps saveable state there): hidden again. */
    @Test fun leavingTheForm_hidesThePasswordAgain() {
        var here by mutableStateOf(true)
        rule.setContent {
            val holder = rememberSaveableStateHolder()
            LauschigTheme {
                if (here) holder.SaveableStateProvider("setup") { SetupScreen(SetupUiState(password = secret), {}, {}, {}, {}, {}, {}, {}, {}, {}) }
                else Text("elsewhere")
            }
        }
        rule.onNodeWithContentDescription("Show password").performClick()
        assertTrue(rule.onNodeWithTag("setupPassword").isShown())

        here = false
        rule.waitForIdle()
        here = true
        rule.waitForIdle()
        assertTrue(rule.onNodeWithTag("setupPassword").isHidden())
    }

    /** Turning the tablet or the process coming back: nothing about the password is saved, it is hidden again. */
    @Test fun aShownPassword_isNotSaved() {
        val restoration = StateRestorationTester(rule)
        restoration.setContent { LauschigTheme { SetupScreen(SetupUiState(password = secret), {}, {}, {}, {}, {}, {}, {}, {}, {}) } }
        rule.onNodeWithContentDescription("Show password").performClick()
        assertTrue(rule.onNodeWithTag("setupPassword").isShown())

        restoration.emulateSavedInstanceStateRestore()
        assertTrue(rule.onNodeWithTag("setupPassword").isHidden())
    }

    // Server addresses from a QR code (docs/server-qr-code.md): the button is there wherever the addresses can be typed,
    // and only on a device with a camera. What the last scan did stands under it.

    private fun showForScan(state: SetupUiState, canScan: Boolean = true, onScan: () -> Unit = {}) = rule.setContent {
        LauschigTheme { SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, canScan = canScan, onScan = onScan) }
    }

    @Test fun theFirstForm_hasTheScanButton_andATapAsksForAScan() {
        var scans = 0
        showForScan(SetupUiState()) { scans++ }
        rule.onNodeWithText("Scan QR code").assertExists()
        rule.onNodeWithTag("scanQr").performClick()
        assertEquals(1, scans)
    }

    @Test fun addingAProfile_hasTheScanButton() {
        showForScan(SetupUiState(addProfile = true, nobodyActive = false))
        rule.onNodeWithTag("scanQr").assertExists()
    }

    @Test fun onTheWayOfAForgottenPin_thereIsNoScanButton() {
        showForScan(SetupUiState(unlockServerId = "aaaaaaaaaaaaaaaa", unlockName = "kind", public = "abs.example.org"))
        rule.onNodeWithTag("setupScreen").assertExists()
        rule.onNodeWithTag("scanQr").assertDoesNotExist()
    }

    @Test fun onADeviceWithoutACamera_thereIsNoScanButton() {
        showForScan(SetupUiState(), canScan = false)
        rule.onNodeWithTag("setupScreen").assertExists()
        rule.onNodeWithTag("scanQr").assertDoesNotExist()
    }

    @Test fun afterAScan_theFormAsksToCheckTheAddresses() {
        showForScan(SetupUiState(public = "abs.example.org", scanNote = SetupScanNote.Filled))
        rule.onNodeWithContentDescription("Addresses taken from the QR code. Check them before you sign in.").assertExists()
    }

    @Test fun aRefusedCamera_saysThatTypingStillWorks() {
        showForScan(SetupUiState(scanNote = SetupScanNote.CameraRefused))
        rule.onNodeWithContentDescription("Without camera access you can still type the addresses.").assertExists()
    }

    @Test fun everyRefusedCode_hasItsOwnSentence() {
        var state by mutableStateOf(SetupUiState())
        rule.setContent { LauschigTheme { SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, canScan = true) } }
        val sentences = ServerQrError.entries.map { reason ->
            state = SetupUiState(scanNote = SetupScanNote.Refused(reason))
            rule.waitForIdle()
            rule.onNodeWithTag("scanNote").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        }
        assertEquals(ServerQrError.entries.size, sentences.toSet().size)
        assertTrue(sentences.none { it.isBlank() })
        assertEquals("That is not a Lauschig server code.", sentences[ServerQrError.NOT_A_SERVER_CODE.ordinal])
        assertEquals("The code has sign-in data inside an address. It is not used.", sentences[ServerQrError.CREDENTIALS.ordinal])
    }

    @Test fun withoutAScan_thereIsNoNote() {
        showForScan(SetupUiState())
        assertFalse(SemanticsProperties.ContentDescription in rule.onNodeWithTag("scanNote").fetchSemanticsNode().config)
    }

    @Test fun theServerLine_saysWhatIsWrong_andOffersACheck() {
        var state by mutableStateOf(SetupUiState(local = "192.168.1.5:13378", serverCheck = ServerCheck.UNCONFIRMED))
        var checks = 0
        rule.setContent { LauschigTheme { SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, onCheckServer = { checks++ }) } }
        rule.onNodeWithTag("checkServer").performScrollTo().performClick()
        assertEquals(1, checks)
        state = state.copy(serverCheck = ServerCheck.FOUND_UNENCRYPTED)
        rule.onNodeWithTag("checkServer").assertDoesNotExist()
        rule.onNodeWithText("Server found. The connection is not encrypted.", useUnmergedTree = true).assertExists()
    }

    @Test fun theWifiBinding_isOneNamedCheckbox_andIsAdvisedForHttp() {
        var state by mutableStateOf(SetupUiState(local = "192.168.1.5:13378"))
        val picked = mutableListOf<Boolean>()
        rule.setContent { LauschigTheme { SetupScreen(state, {}, {}, {}, {}, { picked += it }, {}, {}, {}, {}) } }
        rule.onNodeWithTag("ssidCheckbox").assert(hasText("Only use the address at home on these Wi-Fi networks")).performScrollTo().performClick()
        assertEquals(listOf(true), picked)
        rule.onNodeWithTag("ssidAdvised").assertExists()
        state = state.copy(ssidBinding = true, currentSsid = "HomeNet")
        rule.onNodeWithTag("ssidAdvised").assertDoesNotExist()
        rule.onNodeWithText("Wi-Fi: HomeNet").assertExists()
    }

    @Test fun aRefusedLocation_leadsToTheAppSettings() {
        var opened = 0
        rule.setContent {
            LauschigTheme {
                SetupScreen(SetupUiState(local = "nas.lan", ssidHint = SsidHint.ONLY_APPROXIMATE), {}, {}, {}, {}, {}, {}, {}, {}, {}, onAppSettings = { opened++ })
            }
        }
        rule.onNodeWithTag("ssidSettings").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test fun aForgottenPin_theWifiBindingCanBeChanged_andTheSettingsAreInReach() {
        val picked = mutableListOf<Boolean>()
        var opened = 0
        val state = SetupUiState(unlockServerId = "aaaaaaaaaaaaaaaa", local = "nas.lan", ssidBinding = true, error = SetupError.LOCAL_WIFI_UNKNOWN)
        rule.setContent { LauschigTheme { SetupScreen(state, {}, {}, {}, {}, { picked += it }, {}, {}, {}, {}, onAppSettings = { opened++ }) } }
        rule.onNodeWithTag("ssidCheckbox").performScrollTo().performClick()
        assertEquals(listOf(false), picked)
        rule.onNodeWithTag("wifiSettings").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test fun theKeyboardsDone_inThePassword_signsIn() {
        var logins = 0
        rule.setContent { LauschigTheme { SetupScreen(SetupUiState(password = "x"), {}, {}, {}, {}, {}, { logins++ }, {}, {}, {}) } }
        rule.onNodeWithTag("setupPassword").performScrollTo().performImeAction()
        assertEquals(1, logins)
    }

    @Test fun changingTheAddresses_asksForNothingElse_withAWayBack() {
        show(SetupUiState(changesAddresses = true, public = "abs.example.org", ssoAvailable = true))
        rule.onNodeWithText("Change server address").assertExists()
        rule.onNodeWithTag("setupPublic").assertExists()
        rule.onNodeWithTag("setupUsername").assertDoesNotExist()
        rule.onNodeWithTag("setupPassword").assertDoesNotExist()
        rule.onNodeWithTag("ssoButton").assertDoesNotExist()
        rule.onNodeWithText("Save").assertExists()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test fun changingTheAddresses_refusedSession_leadsToTheSignIn_andUncheckedOnesAreAsked() {
        var state by mutableStateOf(SetupUiState(changesAddresses = true, public = "abs.example.org", error = SetupError.UNREACHABLE))
        val calls = mutableListOf<String>()
        rule.setContent {
            LauschigTheme {
                SetupScreen(state, {}, {}, {}, {}, {}, {}, {}, {}, {}, onConfirmUnchecked = { calls += "save" }, onSignInInstead = { calls += "signIn" })
            }
        }
        rule.onNodeWithTag("signInInstead").assertDoesNotExist()
        state = state.copy(error = SetupError.SESSION_REFUSED)
        rule.onNodeWithTag("signInInstead").performScrollTo().performClick()
        state = state.copy(error = null, uncheckedPrompt = listOf("https://neu.example.org/"))
        rule.onNodeWithText("https://neu.example.org/", substring = true).assertExists()
        rule.onNodeWithTag("uncheckedConfirm").performClick()
        assertEquals(listOf("signIn", "save"), calls)
    }
}
