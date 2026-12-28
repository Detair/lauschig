package io.wolftown.lauschig.ui.setup

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.wolftown.lauschig.R
import io.wolftown.lauschig.serverqr.ServerQrError
import io.wolftown.lauschig.serverqr.ServerQrScanner
import io.wolftown.lauschig.ui.common.AnnouncedLine
import io.wolftown.lauschig.ui.common.LocalNetworkQuestion
import io.wolftown.lauschig.ui.common.PageHeader
import io.wolftown.lauschig.ui.common.PageTitle
import io.wolftown.lauschig.ui.common.PasswordField
import io.wolftown.lauschig.ui.common.openAppSettings

@Composable
fun SetupRoute(onDone: () -> Unit, modifier: Modifier = Modifier, onBack: () -> Unit = {}, viewModel: SetupViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.done) { if (state.done) onDone() }
    val context = LocalContext.current
    // Both together: Android 12+ lets the person choose, and may ignore a request for the precise location alone.
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        if (granted[Manifest.permission.ACCESS_FINE_LOCATION] == true) viewModel.enableSsidBinding()
        else viewModel.ssidPermissionDenied(approximate = granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true)
    }
    // Server addresses from another device's QR code. The camera is asked for when the button is tapped, never before;
    // a device without one has no button.
    val canScan = remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    val scan = {
        viewModel.onScanStarted()
        scanning = true
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) scan() else viewModel.onCameraRefused()
    }
    // Open the identity provider in a Custom Tab; the server sends the user back via lauschig://oauth (MainActivity).
    LaunchedEffect(state.ssoLaunchUrl) {
        val url = state.ssoLaunchUrl ?: return@LaunchedEffect
        try {
            CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(url))
            viewModel.onSsoLaunched()
        } catch (_: ActivityNotFoundException) {
            viewModel.onSsoLaunchFailed()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) viewModel.onResumed() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (scanning) {
        // Whatever code the camera finds closes the page; the form decides what it was.
        ServerQrScanner(onCode = { scanning = false; viewModel.onQrScanned(it) }, onClose = { scanning = false }, modifier = modifier)
        return
    }
    SetupScreen(
        state = state,
        onLocal = viewModel::onLocalChanged,
        onPublic = viewModel::onPublicChanged,
        onLocalScheme = viewModel::onLocalSchemeChanged,
        onPublicScheme = viewModel::onPublicSchemeChanged,
        onInsecureTls = viewModel::onInsecureTlsChanged,
        onUsername = viewModel::onUsernameChanged,
        onPassword = viewModel::onPasswordChanged,
        onSsidBinding = { on ->
            when {
                !on -> viewModel.disableSsidBinding()
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED -> viewModel.enableSsidBinding()
                else -> permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        },
        onLogin = viewModel::login,
        onSso = viewModel::loginWithSso,
        onConfirmCleartext = viewModel::confirmCleartext,
        onDismissCleartext = viewModel::dismissCleartext,
        modifier = modifier,
        onBack = onBack,
        canScan = canScan,
        onScan = {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scan()
            else camera.launch(Manifest.permission.CAMERA)
        },
        onCheckServer = viewModel::checkServer,
        onAppSettings = context::openAppSettings,
        onConfirmUnchecked = viewModel::confirmUnchecked,
        onDismissUnchecked = viewModel::dismissUnchecked,
        onSignInInstead = viewModel::signInInstead,
    )
    if (state.localNetworkPrompt) LocalNetworkQuestion(viewModel::onLocalNetworkAnswered, state.localNetworkOrSettings)
}

@Composable
fun SetupScreen(
    state: SetupUiState,
    onLocal: (String) -> Unit,
    onPublic: (String) -> Unit,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onSsidBinding: (Boolean) -> Unit,
    onLogin: () -> Unit,
    onSso: () -> Unit,
    onConfirmCleartext: () -> Unit,
    onDismissCleartext: () -> Unit,
    modifier: Modifier = Modifier,
    onLocalScheme: (AddressScheme) -> Unit = {},
    onPublicScheme: (AddressScheme) -> Unit = {},
    onInsecureTls: (Boolean) -> Unit = {},
    /** Where the form has a header: back to the active account's pages. */
    onBack: () -> Unit = {},
    /** The device has a camera: the form offers to scan the addresses from another device's QR code. */
    canScan: Boolean = false,
    onScan: () -> Unit = {},
    onCheckServer: () -> Unit = {},
    /** To the app's page in the system settings, where a refused permission can be given. */
    onAppSettings: () -> Unit = {},
    onConfirmUnchecked: () -> Unit = {},
    onDismissUnchecked: () -> Unit = {},
    onSignInInstead: () -> Unit = {},
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).imePadding().padding(16.dp).testTag("setupScreen"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.changesAddresses) {
            PageHeader(stringResource(R.string.address_change_title), onBack, Modifier.offset(x = (-12).dp), titleStyle = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.address_change_intro), style = MaterialTheme.typography.bodyMedium)
        } else if (state.addProfile || state.unlockServerId != null) {
            // The arrow's own inset makes it line up with the text below.
            PageHeader(
                stringResource(if (state.unlockServerId != null) R.string.setup_unlock_title else R.string.profiles_add), onBack,
                Modifier.offset(x = (-12).dp), titleStyle = MaterialTheme.typography.headlineSmall,
            )
            when {
                state.unlockServerId != null -> stringResource(R.string.setup_unlock_intro, state.unlockName ?: state.username)
                state.nobodyActive == true -> stringResource(R.string.setup_add_intro_nobody)
                state.nobodyActive == false -> stringResource(R.string.setup_add_intro)
                else -> null
            }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        } else {
            PageTitle(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineSmall)
            Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyMedium)
        }

        if (canScan && !state.addressesFixed) {
            // One group: no gap for a note that is not there.
            Column {
                OutlinedButton(onClick = onScan, enabled = !state.loading, modifier = Modifier.fillMaxWidth().testTag("scanQr")) {
                    Icon(Icons.Rounded.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.server_qr_scan))
                }
                val note = state.scanNote
                AnnouncedLine(
                    note?.let { stringResource(it.message()) },
                    tag = "scanNote",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (note is SetupScanNote.Refused) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    padding = PaddingValues(top = 8.dp),
                )
            }
        }

        AddressField(
            state.local, onLocal, state.localScheme, onLocalScheme, !state.addressesFixed,
            R.string.setup_local_address, R.string.setup_local_placeholder, "setupLocal", "setupLocalScheme",
        )
        AddressField(
            state.public, onPublic, state.publicScheme, onPublicScheme, !state.addressesFixed,
            R.string.setup_public_address, R.string.setup_public_placeholder, "setupPublic", "setupPublicScheme",
        )

        // One group: no gap for a line that is not there.
        Column {
            if (!state.addressesFixed) {
                Text(stringResource(R.string.setup_one_address), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val check = state.serverCheck
            AnnouncedLine(
                check?.let { stringResource(it.message()) },
                tag = "serverCheck",
                style = MaterialTheme.typography.bodyMedium,
                color = if (check?.isProblem == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                padding = PaddingValues(top = 8.dp),
            )
            if (check?.isProblem == true) {
                TextButton(onClick = onCheckServer, enabled = !state.loading, modifier = Modifier.testTag("checkServer")) {
                    Text(stringResource(if (check == ServerCheck.NOT_ALLOWED) R.string.local_network_allow else R.string.setup_check_server))
                }
            }
        }

        if (state.insecureTlsOffered) InsecureTlsSwitch(state.insecureTls, onInsecureTls, enabled = !state.addressesFixed && !state.loading)

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // Also for a forgotten PIN: the addresses are fixed there, but the home Wi-Fi may have another name by now.
            val canBind = state.local.isNotBlank()
            Row(
                Modifier.fillMaxWidth()
                    .toggleable(value = state.ssidBinding, enabled = canBind, role = Role.Checkbox, onValueChange = onSsidBinding)
                    .minimumInteractiveComponentSize()
                    .testTag("ssidCheckbox"),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = state.ssidBinding, onCheckedChange = null, enabled = canBind)
                Text(stringResource(R.string.setup_ssid_binding), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            }
            if (state.ssidBinding && state.currentSsid != null) {
                Text(stringResource(R.string.setup_ssid_current, state.currentSsid), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("ssidName"))
            }
            if (state.bindingAdvised) {
                Text(
                    stringResource(R.string.setup_ssid_advised), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("ssidAdvised"),
                )
            }
            AnnouncedLine(
                state.ssidHint?.let { stringResource(it.message()) }, tag = "ssidHint",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            )
            if (state.ssidHint == SsidHint.DENIED || state.ssidHint == SsidHint.ONLY_APPROXIMATE) {
                TextButton(onClick = onAppSettings, modifier = Modifier.testTag("ssidSettings")) { Text(stringResource(R.string.app_settings_open)) }
            }
        }

        if (!state.changesAddresses) {
            OutlinedTextField(
                state.username, onUsername,
                Modifier.fillMaxWidth().testTag("setupUsername").semantics { contentType = ContentType.Username }, singleLine = true,
                label = { Text(stringResource(R.string.setup_username)) },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            )
            PasswordField(
                state.password, onPassword,
                label = { Text(stringResource(R.string.setup_password)) },
                modifier = Modifier.fillMaxWidth().testTag("setupPassword"),
                onDone = onLogin,
            )
        }

        // One group: no gap for an error that is not there.
        Column {
            AnnouncedLine(
                state.error?.let { stringResource(it.message()) },
                tag = "setupError",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                padding = PaddingValues(bottom = 12.dp),
            )
            if (state.error == SetupError.LOCAL_WIFI_UNKNOWN) {
                TextButton(onClick = onAppSettings, modifier = Modifier.testTag("wifiSettings")) { Text(stringResource(R.string.app_settings_open)) }
            }
            if (state.changesAddresses && state.error == SetupError.SESSION_REFUSED) {
                TextButton(onClick = onSignInInstead, modifier = Modifier.testTag("signInInstead")) { Text(stringResource(R.string.address_change_sign_in)) }
            }
            Button(onClick = onLogin, enabled = !state.loading, modifier = Modifier.fillMaxWidth().testTag("loginButton")) {
                if (state.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(if (state.changesAddresses) R.string.address_change_save else R.string.setup_login))
            }
        }
        if (state.ssoAvailable && !state.changesAddresses) {
            OutlinedButton(
                onClick = onSso,
                enabled = !state.loading && (state.local.isNotBlank() || state.public.isNotBlank()),
                modifier = Modifier.fillMaxWidth().testTag("ssoButton"),
            ) {
                Text(state.ssoButtonText ?: stringResource(R.string.setup_sso_default))
            }
        }
    }

    state.uncheckedPrompt?.let { UncheckedDialog(it, onConfirmUnchecked, onDismissUnchecked) }
    state.cleartextPrompt?.let { hosts ->
        AlertDialog(
            onDismissRequest = onDismissCleartext,
            title = { Text(stringResource(R.string.setup_cleartext_title)) },
            text = { Text(stringResource(R.string.setup_cleartext_message, hosts.joinToString("\n"))) },
            confirmButton = { TextButton(onClick = onConfirmCleartext) { Text(stringResource(R.string.setup_cleartext_confirm)) } },
            dismissButton = { TextButton(onClick = onDismissCleartext) { Text(stringResource(R.string.setup_cancel)) } },
        )
    }
}

/** New addresses could not be checked from here: saved only if the person is sure. */
@Composable
private fun UncheckedDialog(addresses: List<String>, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.address_change_unchecked_title)) },
        text = { Text(stringResource(R.string.address_change_unchecked_message, addresses.joinToString("\n"))) },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("uncheckedConfirm")) { Text(stringResource(R.string.address_change_unchecked_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.setup_cancel)) } },
    )
}

/** "Zertifikatsfehler akzeptieren", and while it is on the warning what that means. */
@Composable
private fun InsecureTlsSwitch(checked: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
                .testTag("setupInsecureTls"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.setup_insecure_tls), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = null, enabled = enabled)
        }
        if (checked) {
            Text(
                stringResource(R.string.setup_insecure_tls_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("setupInsecureTlsWarning"),
            )
        }
    }
}

/** Below this width the choice of http/https stands above the field, otherwise beside it. */
private val SideBySideMinWidth = 480.dp

/** One address: the choice of scheme and the field for the rest. [schemeTag] marks the choice, each segment adds `_http` or `_https`. */
@Composable
private fun AddressField(
    value: String,
    onValue: (String) -> Unit,
    scheme: AddressScheme,
    onScheme: (AddressScheme) -> Unit,
    enabled: Boolean,
    label: Int,
    placeholder: Int,
    tag: String,
    schemeTag: String,
) {
    val field = @Composable { fieldModifier: Modifier ->
        OutlinedTextField(
            value, onValue, fieldModifier.testTag(tag), enabled = enabled, singleLine = true,
            label = { Text(stringResource(label)) },
            // Not the placeholder slot: with a label that one stays hidden until the field has the focus.
            visualTransformation = ExampleWhenEmpty(stringResource(placeholder), MaterialTheme.colorScheme.onSurfaceVariant),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= SideBySideMinWidth) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                SchemeChoice(scheme, onScheme, enabled, schemeTag, Modifier.width(190.dp).padding(top = 8.dp))
                field(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SchemeChoice(scheme, onScheme, enabled, schemeTag, Modifier.fillMaxWidth())
                field(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun SchemeChoice(scheme: AddressScheme, onScheme: (AddressScheme) -> Unit, enabled: Boolean, tag: String, modifier: Modifier) {
    val options = AddressScheme.entries
    SingleChoiceSegmentedButtonRow(modifier.testTag(tag)) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == scheme,
                onClick = { onScheme(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                enabled = enabled,
                modifier = Modifier.testTag("${tag}_${option.name.lowercase()}"),
                label = { Text(option.prefix, maxLines = 1) },
            )
        }
    }
}

private fun SetupScanNote.message(): Int = when (this) {
    SetupScanNote.Filled -> R.string.server_qr_note_filled
    SetupScanNote.CameraRefused -> R.string.server_qr_note_camera_refused
    is SetupScanNote.Refused -> when (reason) {
        ServerQrError.NOT_A_SERVER_CODE -> R.string.server_qr_error_not_a_code
        ServerQrError.UNKNOWN_VERSION -> R.string.server_qr_error_version
        ServerQrError.NO_ADDRESS -> R.string.server_qr_error_no_address
        ServerQrError.BAD_ADDRESS -> R.string.server_qr_error_bad_address
        ServerQrError.CREDENTIALS -> R.string.server_qr_error_credentials
        ServerQrError.TOO_LONG -> R.string.server_qr_error_too_long
    }
}

/** The words for [this]; the TV form shows the same. */
internal fun SetupError.message(): Int = when (this) {
    SetupError.INVALID_ADDRESS -> R.string.setup_error_invalid_address
    SetupError.UNREACHABLE -> R.string.setup_error_unreachable
    SetupError.WRONG_LOGIN -> R.string.setup_error_wrong_login
    SetupError.SERVER_TOO_OLD -> R.string.setup_error_server_too_old
    SetupError.SAVE_FAILED -> R.string.setup_error_save_failed
    SetupError.SSO_REDIRECT_NOT_ALLOWED -> R.string.setup_error_sso_redirect
    SetupError.SSO_FAILED -> R.string.setup_error_sso_failed
    SetupError.UNLOCK_OTHER_ACCOUNT -> R.string.setup_error_unlock_other
    SetupError.CERTIFICATE -> R.string.setup_error_certificate
    SetupError.MISSING_ADDRESS -> R.string.setup_error_missing_address
    SetupError.MISSING_USERNAME -> R.string.setup_error_missing_username
    SetupError.MISSING_PASSWORD -> R.string.setup_error_missing_password
    SetupError.REDIRECT_TO_HTTPS -> R.string.setup_error_redirect_https
    SetupError.REDIRECT -> R.string.setup_error_redirect
    SetupError.NOT_AUDIOBOOKSHELF -> R.string.setup_error_not_audiobookshelf
    SetupError.TOO_MANY_TRIES -> R.string.setup_error_too_many_tries
    SetupError.SERVER_ERROR -> R.string.setup_error_server
    SetupError.LOCAL_NOT_HOME -> R.string.setup_error_local_not_home
    SetupError.LOCAL_WIFI_UNKNOWN -> R.string.setup_error_local_wifi_unknown
    SetupError.LOCAL_ON_MOBILE_DATA -> R.string.setup_error_local_mobile_data
    SetupError.LOCAL_NOT_ALLOWED -> R.string.setup_error_local_not_allowed
    SetupError.OTHER_SERVER -> R.string.setup_error_other_server
    SetupError.SESSION_REFUSED -> R.string.setup_error_session_refused
    SetupError.ADDRESS_TAKEN -> R.string.setup_error_address_taken
}

/** The words for [this] below the addresses; the TV form shows the same. */
internal fun ServerCheck.message(): Int = when (this) {
    ServerCheck.CHECKING -> R.string.setup_check_running
    ServerCheck.FOUND -> R.string.setup_check_found
    ServerCheck.FOUND_UNENCRYPTED -> R.string.setup_check_found_unencrypted
    ServerCheck.UNCONFIRMED -> R.string.setup_check_unconfirmed
    ServerCheck.CERTIFICATE -> R.string.setup_check_certificate
    ServerCheck.OTHER_ANSWER -> R.string.setup_check_other_answer
    ServerCheck.NO_ANSWER -> R.string.setup_check_no_answer
    ServerCheck.NOT_ALLOWED -> R.string.setup_check_not_allowed
    ServerCheck.NOT_HERE -> R.string.setup_check_not_here
}

internal val ServerCheck.isProblem: Boolean
    get() = this != ServerCheck.CHECKING && this != ServerCheck.FOUND && this != ServerCheck.FOUND_UNENCRYPTED

private fun SsidHint.message(): Int = when (this) {
    SsidHint.DENIED -> R.string.setup_ssid_denied
    SsidHint.ONLY_APPROXIMATE -> R.string.setup_ssid_approximate
    SsidHint.UNREADABLE -> R.string.setup_ssid_unreadable
}
