package io.wolftown.lauschig.tv.setup

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.ListItem
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Switch
import androidx.tv.material3.Text
import io.wolftown.lauschig.R
import io.wolftown.lauschig.tv.TvDimens
import io.wolftown.lauschig.tv.common.TvSchemeChoice
import io.wolftown.lauschig.tv.common.TvTextField
import io.wolftown.lauschig.ui.common.AnnouncedLine
import io.wolftown.lauschig.ui.common.rememberLocalNetworkRequest
import io.wolftown.lauschig.ui.setup.AddressScheme
import io.wolftown.lauschig.ui.setup.SetupError
import io.wolftown.lauschig.ui.setup.SetupUiState
import io.wolftown.lauschig.ui.setup.SetupViewModel
import io.wolftown.lauschig.ui.setup.isProblem
import io.wolftown.lauschig.ui.setup.message

internal const val TAG_LOCAL = "tvSetupLocal"
internal const val TAG_PUBLIC = "tvSetupPublic"
internal const val TAG_LOCAL_SCHEME = "tvSetupLocalScheme"
internal const val TAG_PUBLIC_SCHEME = "tvSetupPublicScheme"
internal const val TAG_USERNAME = "tvSetupUsername"
internal const val TAG_PASSWORD = "tvSetupPassword"
internal const val TAG_LOGIN = "tvSetupLogin"
internal const val TAG_ERROR = "tvSetupError"
internal const val TAG_SHOW_PASSWORD = "tvSetupShowPassword"
internal const val TAG_CLEARTEXT_CONFIRM = "tvCleartextConfirm"
internal const val TAG_CLEARTEXT_CANCEL = "tvCleartextCancel"
internal const val TAG_FIXED_SERVER = "tvSetupFixedServer"
internal const val TAG_FIXED_SERVER_PLAIN = "tvSetupFixedServerPlain"
internal const val TAG_SIGN_IN_INSTEAD = "tvSetupSignInInstead"
internal const val TAG_SERVER_CHECK = "tvSetupServerCheck"
internal const val TAG_LOCAL_NETWORK_CONTINUE = "tvLocalNetworkContinue"
internal const val TAG_LOCAL_NETWORK_LATER = "tvLocalNetworkLater"
internal const val TAG_INSECURE_TLS = "tvSetupInsecureTls"
internal const val TAG_INSECURE_TLS_WARNING = "tvSetupInsecureTlsWarning"

/**
 * The sign-in on a TV: first the code for the phone, then, on request, the phone's form without what a TV cannot do (SSO needs
 * a browser, the scan a camera, the Wi-Fi binding a location permission). The way of a forgotten PIN has the form only: there
 * the account's own password counts; so does the change of the server address, where nobody signs in. [onDone] after a successful sign-in.
 */
@Composable
fun TvSetupRoute(onDone: () -> Unit, viewModel: SetupViewModel = hiltViewModel(), phone: TvPhoneSetupViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done) onDone() }
    TvSetupPages(
        // SetupViewModel takes unlockServerId from the route in its constructor, so its first state already says whether this
        // is the way of a forgotten PIN: there the code page never composes, and no port opens, not even for a frame.
        phoneFirst = !state.addressesFixed && !state.changesAddresses,
        onShow = { phone.show(viewModel::signInFromPhone) },
        onHide = phone::hide,
        phonePage = { onType ->
            val phoneState by phone.state.collectAsStateWithLifecycle()
            val allow = rememberLocalNetworkRequest(orSettings = true, onAnswered = phone::newCode)
            TvPhoneSetupScreen(
                phoneState, state.addProfile, onNewCode = phone::newCode, onType = onType, onConfirm = phone::confirm, onDecline = phone::decline,
                onAllow = allow,
            )
        },
    ) {
        TvSetupScreen(
            state = state,
            onLocal = viewModel::onLocalChanged,
            onPublic = viewModel::onPublicChanged,
            onLocalScheme = viewModel::onLocalSchemeChanged,
            onPublicScheme = viewModel::onPublicSchemeChanged,
            onInsecureTls = viewModel::onInsecureTlsChanged,
            onUsername = viewModel::onUsernameChanged,
            onPassword = viewModel::onPasswordChanged,
            onLogin = viewModel::login,
            onConfirmCleartext = viewModel::confirmCleartext,
            onDismissCleartext = viewModel::dismissCleartext,
            onConfirmUnchecked = viewModel::confirmUnchecked,
            onDismissUnchecked = viewModel::dismissUnchecked,
            onSignInInstead = viewModel::signInInstead,
        )
        if (state.localNetworkPrompt) TvLocalNetworkQuestion(viewModel::onLocalNetworkAnswered, state.localNetworkOrSettings)
    }
}

/**
 * Which of the two pages shows. The choice is saved, so it survives a recreation. The code page's port is open only while it
 * is on screen: [onShow] when it starts, [onHide] when it stops (the TV's Home button) or makes way for the form.
 */
@Composable
internal fun TvSetupPages(
    phoneFirst: Boolean,
    onShow: () -> Unit,
    onHide: () -> Unit,
    phonePage: @Composable (onType: () -> Unit) -> Unit,
    form: @Composable () -> Unit,
) {
    var typing by rememberSaveable { mutableStateOf(false) }
    if (phoneFirst && !typing) {
        val show by rememberUpdatedState(onShow)
        val hide by rememberUpdatedState(onHide)
        LifecycleStartEffect(Unit) {
            show()
            onStopOrDispose { hide() }
        }
        phonePage { typing = true }
    } else {
        // Back from the form leads to the code, not out of the sign-in.
        BackHandler(enabled = phoneFirst) { typing = false }
        form()
    }
}

private enum class SetupFocus { LOCAL, PUBLIC, USERNAME, PASSWORD, LOGIN }

/** The first field still to fill in; with all of them filled, the button. */
private fun firstEmpty(state: SetupUiState): SetupFocus = when {
    !state.addressesFixed && state.local.isEmpty() && state.public.isEmpty() -> SetupFocus.LOCAL
    // Filled in already; one of them is what the person came to change.
    state.changesAddresses -> if (state.local.isEmpty()) SetupFocus.PUBLIC else SetupFocus.LOCAL
    state.username.isEmpty() -> SetupFocus.USERNAME
    state.password.isEmpty() -> SetupFocus.PASSWORD
    else -> SetupFocus.LOGIN
}

@Composable
fun TvSetupScreen(
    state: SetupUiState,
    onLocal: (String) -> Unit,
    onPublic: (String) -> Unit,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onLogin: () -> Unit,
    onConfirmCleartext: () -> Unit,
    onDismissCleartext: () -> Unit,
    onLocalScheme: (AddressScheme) -> Unit = {},
    onPublicScheme: (AddressScheme) -> Unit = {},
    onInsecureTls: (Boolean) -> Unit = {},
    onConfirmUnchecked: () -> Unit = {},
    onDismissUnchecked: () -> Unit = {},
    onSignInInstead: () -> Unit = {},
) {
    val focus = remember { SetupFocus.entries.associateWith { FocusRequester() } }
    // The view model fills in a known account's addresses and name a moment after the form shows. Until the person presses
    // a key, the focus follows to the first field still empty; after that it stays where they put it.
    var settled by rememberSaveable { mutableStateOf(false) }
    val target = firstEmpty(state)
    LaunchedEffect(target, settled) { if (!settled) focus.getValue(target).requestFocus() }
    val typed: ((String) -> Unit) -> (String) -> Unit = { change -> { settled = true; change(it) } }
    // The field being typed in, if any; the others only take the focus as a whole.
    var editing by remember { mutableStateOf<SetupFocus?>(null) }
    var passwordShown by remember { mutableStateOf(false) }

    Row(
        Modifier.fillMaxSize()
            .padding(horizontal = TvDimens.overscanHorizontal, vertical = TvDimens.overscanVertical)
            .onPreviewKeyEvent { settled = true; false },
        horizontalArrangement = Arrangement.spacedBy(TvDimens.overscanHorizontal),
    ) {
        Column(Modifier.weight(0.4f).padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val (title, intro) = when {
                state.changesAddresses -> stringResource(R.string.address_change_title) to stringResource(R.string.address_change_intro)
                state.unlockServerId != null ->
                    stringResource(R.string.setup_unlock_title) to stringResource(R.string.setup_unlock_intro, state.unlockName ?: state.username)
                state.addProfile -> stringResource(R.string.profiles_add) to when (state.nobodyActive) {
                    true -> stringResource(R.string.setup_add_intro_nobody)
                    false -> stringResource(R.string.setup_add_intro)
                    null -> null
                }
                else -> stringResource(R.string.setup_title) to stringResource(R.string.setup_intro)
            }
            Text(title, style = MaterialTheme.typography.headlineMedium)
            intro?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        // Scrolls only if the error line pushes the button off the screen; the focused field brings itself into view.
        Column(Modifier.weight(0.6f).verticalScroll(rememberScrollState()).padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val fields = listOfNotNull(
                SetupFocus.LOCAL.takeIf { !state.addressesFixed }, SetupFocus.PUBLIC.takeIf { !state.addressesFixed },
                SetupFocus.USERNAME.takeIf { !state.changesAddresses }, SetupFocus.PASSWORD.takeIf { !state.changesAddresses },
            )
            // The keyboard's "next" goes straight on to typing in the next field; after the password to the button.
            fun next(field: SetupFocus) {
                val following = fields.getOrNull(fields.indexOf(field) + 1)
                if (following != null) editing = following
                else {
                    editing = null
                    focus.getValue(SetupFocus.LOGIN).requestFocus()
                }
            }
            @Composable
            fun Field(field: SetupFocus, value: String, onChange: (String) -> Unit, label: Int, tag: String, placeholder: Int? = null, type: KeyboardType = KeyboardType.Text) =
                TvTextField(
                    value = value, onValueChange = typed(onChange), label = stringResource(label), tag = tag,
                    focusRequester = focus.getValue(field), editing = editing == field,
                    onEditingChange = { on -> editing = if (on) field else editing?.takeIf { it != field } },
                    imeAction = if (field == fields.last()) ImeAction.Done else ImeAction.Next, onImeAction = { next(field) },
                    placeholder = placeholder?.let { stringResource(it) }, keyboardType = type, shown = passwordShown,
                )
            // The address fields are hidden here, so the person would type a password without seeing where it goes: the
            // account's addresses, read-only and not focusable, in the style of the TV's question about a phone's packet.
            if (state.addressesFixed) FixedServers(listOf(state.localAddress, state.publicAddress).filter { it.isNotBlank() })
            if (!state.addressesFixed) {
                TvSchemeChoice(state.localScheme, { settled = true; onLocalScheme(it) }, TAG_LOCAL_SCHEME)
                Field(SetupFocus.LOCAL, state.local, onLocal, R.string.setup_local_address, TAG_LOCAL, R.string.setup_local_placeholder, KeyboardType.Uri)
                TvSchemeChoice(state.publicScheme, { settled = true; onPublicScheme(it) }, TAG_PUBLIC_SCHEME)
                Field(SetupFocus.PUBLIC, state.public, onPublic, R.string.setup_public_address, TAG_PUBLIC, R.string.setup_public_placeholder, KeyboardType.Uri)
                if (state.insecureTlsOffered) InsecureTlsRow(state.insecureTls) { settled = true; onInsecureTls(it) }
            }
            AnnouncedLine(
                state.serverCheck?.let { stringResource(it.message()) },
                tag = TAG_SERVER_CHECK,
                style = MaterialTheme.typography.bodyLarge,
                color = if (state.serverCheck?.isProblem == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!state.changesAddresses) {
                Field(SetupFocus.USERNAME, state.username, onUsername, R.string.setup_username, TAG_USERNAME)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) {
                        Field(SetupFocus.PASSWORD, state.password, onPassword, R.string.setup_password, TAG_PASSWORD, type = KeyboardType.Password)
                    }
                    // A step to the right of the field: typing with a remote goes wrong easily, so the password can be checked.
                    IconButton(onClick = { passwordShown = !passwordShown }, modifier = Modifier.testTag(TAG_SHOW_PASSWORD)) {
                        Icon(
                            if (passwordShown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = stringResource(if (passwordShown) R.string.password_hide else R.string.password_show),
                        )
                    }
                }
            }
            AnnouncedLine(
                state.error?.let { stringResource(it.message()) },
                tag = TAG_ERROR,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.error,
            )
            if (state.changesAddresses && state.error == SetupError.SESSION_REFUSED) {
                // It disappears when it is used: the focus goes on to the sign-in's fields.
                OutlinedButton(onClick = { settled = false; onSignInInstead() }, modifier = Modifier.testTag(TAG_SIGN_IN_INSTEAD)) {
                    Text(stringResource(R.string.address_change_sign_in))
                }
            }
            // On also with a gap in the form: OK then says what is missing. Off only while a sign-in runs, and focusable then too.
            Button(
                onClick = onLogin,
                enabled = !state.loading,
                modifier = Modifier.focusRequester(focus.getValue(SetupFocus.LOGIN)).testTag(TAG_LOGIN),
                // The default barely marks a focused button that is off; on a TV the focus must always be seen.
                border = ButtonDefaults.border(
                    focusedDisabledBorder = Border(BorderStroke(2.dp, MaterialTheme.colorScheme.onSurfaceVariant), shape = CircleShape),
                ),
            ) {
                if (state.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(if (state.changesAddresses) R.string.address_change_save else R.string.setup_login))
            }
        }
    }

    state.cleartextPrompt?.let { hosts ->
        QuestionDialog(
            stringResource(R.string.setup_cleartext_title), stringResource(R.string.setup_cleartext_message, hosts.joinToString("\n")),
            stringResource(R.string.setup_cleartext_confirm), onConfirmCleartext, onDismissCleartext,
        )
    }
    state.uncheckedPrompt?.let { addresses ->
        QuestionDialog(
            stringResource(R.string.address_change_unchecked_title), stringResource(R.string.address_change_unchecked_message, addresses.joinToString("\n")),
            stringResource(R.string.address_change_unchecked_confirm), onConfirmUnchecked, onDismissUnchecked,
        )
    }
}

/** The phone's "Zertifikatsfehler akzeptieren", for the remote: OK switches it, the warning stands below while it is on. */
@Composable
private fun InsecureTlsRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ListItem(
            selected = false,
            onClick = { onChange(!checked) },
            headlineContent = { Text(stringResource(R.string.setup_insecure_tls)) },
            trailingContent = { Switch(checked = checked, onCheckedChange = null) },
            modifier = Modifier.testTag(TAG_INSECURE_TLS),
        )
        if (checked) {
            Text(
                stringResource(R.string.setup_insecure_tls_warning),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(TAG_INSECURE_TLS_WARNING),
            )
        }
    }
}

/** Where a sign-in with fixed addresses goes; an http:// address has the "not encrypted" line before it. */
@Composable
private fun FixedServers(addresses: List<String>) {
    if (addresses.isEmpty()) return
    val body = MaterialTheme.typography.bodyLarge
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.tv_setup_server), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        addresses.forEach { address ->
            if (address.startsWith("http://", ignoreCase = true)) {
                Text(stringResource(R.string.tv_phone_confirm_not_encrypted), style = body, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag(TAG_FIXED_SERVER_PLAIN))
            }
            Text(address, style = body, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag(TAG_FIXED_SERVER))
        }
    }
}

/** The phone's [io.wolftown.lauschig.ui.common.LocalNetworkQuestion] for the remote, with the focus on going on. */
@Composable
internal fun TvLocalNetworkQuestion(onAnswered: () -> Unit, orSettings: Boolean = false) {
    val request = rememberLocalNetworkRequest(orSettings, onAnswered)
    val continueFocus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onAnswered,
        title = { androidx.compose.material3.Text(stringResource(R.string.local_network_title)) },
        text = { androidx.compose.material3.Text(stringResource(R.string.local_network_message)) },
        confirmButton = {
            LaunchedEffect(Unit) { continueFocus.requestFocus() }
            Button(onClick = request, modifier = Modifier.focusRequester(continueFocus).testTag(TAG_LOCAL_NETWORK_CONTINUE)) {
                Text(stringResource(R.string.local_network_continue))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onAnswered, modifier = Modifier.testTag(TAG_LOCAL_NETWORK_LATER)) { Text(stringResource(R.string.local_network_later)) }
        },
    )
}

/** The phone's questions about an unencrypted server and an unchecked address, with the focus on the safe answer. */
@Composable
private fun QuestionDialog(title: String, message: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val cancelFocus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { androidx.compose.material3.Text(title) },
        text = { androidx.compose.material3.Text(message) },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag(TAG_CLEARTEXT_CONFIRM)) { Text(confirm) }
        },
        dismissButton = {
            // Here, in the dialog's own composition: only once the button exists can the focus be asked for.
            LaunchedEffect(Unit) { cancelFocus.requestFocus() }
            OutlinedButton(onClick = onDismiss, modifier = Modifier.focusRequester(cancelFocus).testTag(TAG_CLEARTEXT_CANCEL)) {
                Text(stringResource(R.string.setup_cancel))
            }
        },
    )
}
