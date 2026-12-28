package io.wolftown.lauschig.tv.setup

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import io.wolftown.lauschig.R
import io.wolftown.lauschig.tv.TV_QUALIFIERS
import io.wolftown.lauschig.tv.TvTheme
import io.wolftown.lauschig.ui.setup.SetupError
import io.wolftown.lauschig.ui.setup.AddressScheme
import io.wolftown.lauschig.ui.setup.SetupUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = TV_QUALIFIERS)
class TvSetupScreenTest {
    @get:Rule val rule = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val filled = SetupUiState(public = "abs.example.org", username = "anna", password = "secret")

    private var logins = 0
    private val localSchemes = mutableListOf<AddressScheme>()
    private val publicSchemes = mutableListOf<AddressScheme>()
    private var confirmed = 0
    private var dismissed = 0

    private fun show(state: SetupUiState) = rule.setContent {
        TvTheme {
            TvSetupScreen(
                state = state, onLocal = {}, onPublic = {}, onLocalScheme = { localSchemes += it }, onPublicScheme = { publicSchemes += it }, onUsername = {}, onPassword = {},
                onLogin = { logins++ }, onConfirmCleartext = { confirmed++ }, onDismissCleartext = { dismissed++ },
            )
        }
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        rule.onNode(isFocused()).performKeyInput { pressKey(key) }
        rule.waitForIdle()
    }

    /** The dialog is a window of its own with its own focus: keys go to its focused node there. */
    private fun pressInDialog(key: Key) {
        rule.onNode(isFocused() and hasAnyAncestor(isDialog())).performKeyInput { pressKey(key) }
        rule.waitForIdle()
    }

    @Test fun focus_startsInTheFirstField() {
        show(SetupUiState())
        rule.onNodeWithTag(TAG_LOCAL).assertIsFocused()
    }

    @Test fun focus_startsInTheFirstEmptyField() {
        show(SetupUiState(public = "abs.example.org", username = "anna"))
        rule.onNodeWithTag(TAG_PASSWORD).assertIsFocused()
    }

    @Test fun downFourTimes_reachesSignIn_andUpGoesBack() {
        show(SetupUiState())
        // The scheme choice of the public address comes before its field.
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_PUBLIC_SCHEME + "_https").assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_PUBLIC).assertIsFocused()
        press(Key.DirectionDown, times = 3)
        rule.onNodeWithTag(TAG_LOGIN).assertIsFocused()
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_PASSWORD).assertIsFocused()
    }

    @Test fun ok_putsTheFocusIntoTheText_andDownStillLeaves() {
        show(SetupUiState())
        press(Key.DirectionCenter)
        rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(TAG_LOCAL))).assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_PUBLIC_SCHEME + "_https").assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_PUBLIC).assertIsFocused()
        // Only the whole field: moving on does not open the keyboard again.
        rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(TAG_PUBLIC))).assertIsNotFocused()
    }

    @Test fun thePasswordCanBeShown_fromTheRight() {
        show(SetupUiState(public = "abs.example.org", username = "anna", password = "secret"))
        press(Key.DirectionUp) // from the button to the password
        rule.onNodeWithTag(TAG_PASSWORD).assertIsFocused()
        val passwordText = rule.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(TAG_PASSWORD)))
        passwordText.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("••••••")))
        press(Key.DirectionRight)
        rule.onNodeWithTag(TAG_SHOW_PASSWORD).assertIsFocused()
        press(Key.DirectionCenter)
        passwordText.assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("secret")))
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_LOGIN).assertIsFocused()
    }

    @Test fun upOnTheFirstField_goesToItsSchemeChoice_andNoFurther() {
        show(SetupUiState())
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_LOCAL_SCHEME + "_http").assertIsFocused()
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_LOCAL_SCHEME + "_http").assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_LOCAL).assertIsFocused()
        // Also while typing in it: up leaves for the choice.
        press(Key.DirectionCenter)
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_LOCAL_SCHEME + "_http").assertIsFocused()
    }

    @Test fun theField_isNamedForTalkBack() {
        show(SetupUiState(username = "anna"))
        rule.onNodeWithTag(TAG_LOCAL).assertContentDescriptionEquals(context.getString(R.string.setup_local_address))
        rule.onNodeWithTag(TAG_USERNAME).assertContentDescriptionEquals(context.getString(R.string.setup_username) + ": anna")
    }

    @Test fun signIn_withAGapInTheForm_isOn_soThatOkSaysWhatIsMissing() {
        show(SetupUiState())
        press(Key.DirectionDown, times = 5)
        rule.onNodeWithTag(TAG_LOGIN).assertIsFocused().assertIsEnabled()
        press(Key.DirectionCenter)
        assertEquals(1, logins)
    }

    @Test fun aFilledForm_startsOnSignIn_andOkLogsIn() {
        show(filled)
        rule.onNodeWithTag(TAG_LOGIN).assertIsFocused().assertIsEnabled()
        press(Key.DirectionCenter)
        assertEquals(1, logins)
    }

    @Test fun theCertificateSwitch_standsBelowThePublicAddress_andOkSwitchesIt() {
        val switched = mutableListOf<Boolean>()
        rule.setContent {
            TvTheme {
                TvSetupScreen(
                    state = SetupUiState(public = "abs.example.org"), onLocal = {}, onPublic = {}, onUsername = {}, onPassword = {},
                    onLogin = {}, onConfirmCleartext = {}, onDismissCleartext = {}, onInsecureTls = { switched += it },
                )
            }
        }
        rule.onNodeWithTag(TAG_USERNAME).assertIsFocused()
        rule.onNodeWithTag(TAG_INSECURE_TLS_WARNING).assertDoesNotExist()
        // Up from the name: the switch, between the public address and the name.
        press(Key.DirectionUp)
        rule.onNodeWithTag(TAG_INSECURE_TLS).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(listOf(true), switched)
    }

    @Test fun theCertificateSwitch_isNotThereWithoutHttps() {
        show(SetupUiState(local = "192.168.1.20:13378"))
        rule.onNodeWithTag(TAG_INSECURE_TLS).assertDoesNotExist()
    }

    @Test fun theCertificateSwitch_on_showsTheWarning() {
        show(SetupUiState(public = "abs.example.org", insecureTls = true))
        rule.onNodeWithTag(TAG_INSECURE_TLS_WARNING).assertExists()
    }

    @Test fun aWrongLogin_showsItsText() {
        show(filled.copy(error = SetupError.WRONG_LOGIN))
        // Read out when it appears: the line carries its words as its description (AnnouncedLine).
        rule.onNodeWithTag(TAG_ERROR).assertContentDescriptionEquals(context.getString(R.string.setup_error_wrong_login))
    }

    @Test fun fixedAddresses_haveNoAddressFields_andNameTheAccount() {
        show(SetupUiState(unlockServerId = "s", unlockName = "Anna"))
        rule.onNodeWithTag(TAG_LOCAL).assertDoesNotExist()
        rule.onNodeWithTag(TAG_PUBLIC).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.setup_unlock_intro, "Anna")).assertExists()
        rule.onNodeWithTag(TAG_USERNAME).assertIsFocused()
    }

    /** Re-review N-D: with the address fields hidden, the form still shows where the password goes. */
    @Test fun fixedAddresses_showTheServer_readOnly_withPlainHttpMarked() {
        show(SetupUiState(unlockServerId = "s", unlockName = "Anna", local = "192.168.1.20:13378", public = "abs.example.org", username = "anna"))
        rule.onNodeWithText(context.getString(R.string.tv_setup_server)).assertExists()
        val shown = rule.onAllNodesWithTag(TAG_FIXED_SERVER).fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].joinToString() }
        assertEquals(listOf("http://192.168.1.20:13378", "https://abs.example.org"), shown)
        rule.onAllNodesWithTag(TAG_FIXED_SERVER_PLAIN).assertCountEquals(1)
        val marker = rule.onNodeWithTag(TAG_FIXED_SERVER_PLAIN).fetchSemanticsNode().boundsInRoot
        assertTrue("the marker is above the http address", marker.bottom <= rule.onAllNodesWithTag(TAG_FIXED_SERVER).fetchSemanticsNodes()[0].boundsInRoot.top + 1f)
        // Not a stop on the remote's way: the focus still goes to the password, the first empty field.
        rule.onNodeWithTag(TAG_PASSWORD).assertIsFocused()
        rule.onAllNodes(isFocused()).assertCountEquals(1)
    }

    @Test fun bothAddressesHaveTheirSchemeChoice_andTakeTheRemote() {
        show(SetupUiState(localScheme = AddressScheme.HTTP, publicScheme = AddressScheme.HTTPS))
        rule.onNodeWithTag(TAG_LOCAL_SCHEME).assertExists()
        rule.onNodeWithTag(TAG_PUBLIC_SCHEME).assertExists()
        // The remote: up from the field to the choice, right to the other scheme, OK.
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        rule.onNodeWithTag(TAG_LOCAL_SCHEME + "_https").assertIsFocused()
        press(Key.DirectionCenter)
        press(Key.DirectionDown, times = 2)
        rule.onNodeWithTag(TAG_PUBLIC_SCHEME + "_https").assertIsFocused()
        press(Key.DirectionLeft)
        rule.onNodeWithTag(TAG_PUBLIC_SCHEME + "_http").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(listOf(AddressScheme.HTTPS), localSchemes)
        assertEquals(listOf(AddressScheme.HTTP), publicSchemes)
    }

    @Test fun fixedAddresses_haveNoSchemeChoice() {
        show(SetupUiState(unlockServerId = "s", unlockName = "Anna"))
        rule.onNodeWithTag(TAG_LOCAL_SCHEME).assertDoesNotExist()
        rule.onNodeWithTag(TAG_PUBLIC_SCHEME).assertDoesNotExist()
    }

    @Test fun typedAddresses_showNoFixedServer() {
        show(filled)
        rule.onNodeWithTag(TAG_FIXED_SERVER).assertDoesNotExist()
        rule.onNodeWithTag(TAG_FIXED_SERVER_PLAIN).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.tv_setup_server)).assertDoesNotExist()
    }

    @Test fun theCleartextQuestion_namesTheHosts_andConfirms() {
        show(filled.copy(cleartextPrompt = listOf("http://abs.example.org:13378", "http://audio.example.net")))
        rule.onNodeWithText("http://abs.example.org:13378", substring = true).assertExists()
        rule.onNodeWithText("http://audio.example.net", substring = true).assertExists()
        // The safe answer has the focus; the other one is a step to the right.
        rule.onNodeWithTag(TAG_CLEARTEXT_CANCEL).assertIsFocused()
        pressInDialog(Key.DirectionRight)
        rule.onNodeWithTag(TAG_CLEARTEXT_CONFIRM).assertIsFocused()
        pressInDialog(Key.DirectionCenter)
        assertEquals(1, confirmed)
        assertEquals(0, dismissed)
    }

    @Test fun theCleartextQuestion_cancels() {
        show(filled.copy(cleartextPrompt = listOf("http://abs.example.org:13378")))
        rule.onNodeWithTag(TAG_CLEARTEXT_CANCEL).assertIsFocused()
        pressInDialog(Key.DirectionCenter)
        assertEquals(1, dismissed)
        assertEquals(0, confirmed)
    }

    /** As it happens: the question comes after "Sign in", over a form that already has the focus. */
    @Test fun theCleartextQuestion_arrivingLater_takesTheFocus() {
        var state by mutableStateOf(filled)
        rule.setContent {
            TvTheme {
                TvSetupScreen(
                    state = state, onLocal = {}, onPublic = {}, onLocalScheme = { localSchemes += it }, onPublicScheme = { publicSchemes += it }, onUsername = {}, onPassword = {},
                    onLogin = { state = state.copy(cleartextPrompt = listOf("http://abs.example.org:13378")) },
                    onConfirmCleartext = { confirmed++ }, onDismissCleartext = { dismissed++; state = state.copy(cleartextPrompt = null) },
                )
            }
        }
        rule.onNodeWithTag(TAG_LOGIN).assertIsFocused()
        press(Key.DirectionCenter)
        rule.onNodeWithTag(TAG_CLEARTEXT_CANCEL).assertIsFocused()
        pressInDialog(Key.DirectionRight)
        rule.onNodeWithTag(TAG_CLEARTEXT_CONFIRM).assertIsFocused()
        pressInDialog(Key.DirectionLeft)
        pressInDialog(Key.DirectionCenter)
        assertEquals(1, dismissed)
        rule.onNodeWithTag(TAG_CLEARTEXT_CANCEL).assertDoesNotExist()
    }

    @Test fun thereIsNeitherSsoNorScan() {
        show(SetupUiState(ssoAvailable = true, ssoButtonText = "Company login"))
        rule.onNodeWithText(context.getString(R.string.setup_sso_default)).assertDoesNotExist()
        rule.onNodeWithText("Company login").assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.server_qr_scan)).assertDoesNotExist()
        rule.onNodeWithTag("ssoButton").assertDoesNotExist()
        rule.onNodeWithTag("scanQr").assertDoesNotExist()
    }

    @Test fun changingTheAddresses_startsInTheFirstAddress_andEndsAtSave() {
        show(SetupUiState(changesAddresses = true, local = "nas.lan", public = "abs.example.org", username = "anna", error = SetupError.SESSION_REFUSED))
        rule.onNodeWithTag(TAG_LOCAL).assertIsFocused()
        rule.onNodeWithTag(TAG_USERNAME).assertDoesNotExist()
        rule.onNodeWithTag(TAG_PASSWORD).assertDoesNotExist()
        press(Key.DirectionDown, times = 2)
        rule.onNodeWithTag(TAG_PUBLIC).assertIsFocused()
        press(Key.DirectionDown, times = 2) // past the certificate switch
        rule.onNodeWithTag(TAG_SIGN_IN_INSTEAD).assertIsFocused()
        press(Key.DirectionDown)
        rule.onNodeWithTag(TAG_LOGIN).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, logins)
    }

    @Test fun anUncheckedAddress_isAsked_withTheFocusOnTheSafeAnswer() {
        show(SetupUiState(changesAddresses = true, public = "abs.example.org", uncheckedPrompt = listOf("https://abs.example.org/")))
        rule.onNodeWithTag(TAG_CLEARTEXT_CANCEL).assertIsFocused()
    }
}
