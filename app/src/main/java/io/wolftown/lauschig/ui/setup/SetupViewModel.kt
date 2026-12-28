package io.wolftown.lauschig.ui.setup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.absapi.auth.LoginRequest
import io.wolftown.lauschig.absapi.auth.LoginResponse
import io.wolftown.lauschig.absapi.auth.StatusResponse
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.AccountIdentity
import io.wolftown.lauschig.account.AccountSignOut
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.account.AddressChange
import io.wolftown.lauschig.account.KeptAccount
import io.wolftown.lauschig.account.KeptAccountStore
import io.wolftown.lauschig.account.LoginClient
import io.wolftown.lauschig.account.effectiveInsecureTls
import io.wolftown.lauschig.account.OidcCallback
import io.wolftown.lauschig.account.OidcCallbackBus
import io.wolftown.lauschig.account.OidcException
import io.wolftown.lauschig.account.OidcFlowContext
import io.wolftown.lauschig.account.OidcSignIn
import io.wolftown.lauschig.account.OidcStart
import io.wolftown.lauschig.account.ServerLogout
import io.wolftown.lauschig.account.SignIn
import io.wolftown.lauschig.account.cleartextKey
import io.wolftown.lauschig.account.tlsKey
import io.wolftown.lauschig.connection.LocalAddressRule
import io.wolftown.lauschig.connection.LocalAddressUse
import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.connection.NetworkInfo
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.serverqr.ServerQr
import io.wolftown.lauschig.serverqr.ServerQrError
import io.wolftown.lauschig.serverqr.ServerQrResult
import io.wolftown.lauschig.settings.UiSettings
import io.wolftown.lauschig.sync.SyncTrigger
import io.wolftown.lauschig.tvsetup.HandoverReply
import io.wolftown.lauschig.tvsetup.PhoneHandover
import io.wolftown.lauschig.ui.nav.Setup
import io.wolftown.lauschig.ui.nav.SetupMode
import io.wolftown.lauschig.ui.profiles.ProfileOperations
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

enum class SetupError {
    INVALID_ADDRESS, UNREACHABLE, WRONG_LOGIN, SERVER_TOO_OLD, SAVE_FAILED, SSO_REDIRECT_NOT_ALLOWED, SSO_FAILED, UNLOCK_OTHER_ACCOUNT,

    /** An https address refused the server's certificate while "Zertifikatsfehler akzeptieren" was off. */
    CERTIFICATE,

    /** The form was sent with a gap. */
    MISSING_ADDRESS, MISSING_USERNAME, MISSING_PASSWORD,

    /** A server answered, but not as Audiobookshelf does: a redirect (to https, or elsewhere), another page, or an error. */
    REDIRECT_TO_HTTPS, REDIRECT, NOT_AUDIOBOOKSHELF, TOO_MANY_TRIES, SERVER_ERROR,

    /** The local address was left out here ([LocalAddressUse]), and nothing else answered. */
    LOCAL_NOT_HOME, LOCAL_WIFI_UNKNOWN, LOCAL_ON_MOBILE_DATA, LOCAL_NOT_ALLOWED,

    /** Changing the addresses ([AddressChange.Reason]): nothing has changed. */
    OTHER_SERVER, SESSION_REFUSED, ADDRESS_TAKEN,
}

/** What the line below the addresses says about the server ([SetupViewModel.checkServer]). */
enum class ServerCheck {
    CHECKING, FOUND, FOUND_UNENCRYPTED,

    /** Only an http address the user has not agreed to yet: nothing was asked. */
    UNCONFIRMED,
    CERTIFICATE, OTHER_ANSWER, NO_ANSWER,

    /** Android 17+: the server is in the home network, and the app may not go there. */
    NOT_ALLOWED,

    /** The local address is not used in this network, and there is no other. */
    NOT_HERE,
}

/** Why the binding to the home Wi-Fi stayed off. */
enum class SsidHint {
    /** No location permission at all. */
    DENIED,

    /** Only the approximate location: not enough for the Wi-Fi's name. */
    ONLY_APPROXIMATE,

    /** Allowed, but there is no name: not on Wi-Fi, or the device's location is switched off. */
    UNREADABLE,
}

/** What the form says about the last try to scan a server QR code ([SetupViewModel.onQrScanned]). */
sealed interface SetupScanNote {
    /** The two address fields come from a code: the user should look at them before signing in. */
    data object Filled : SetupScanNote

    /** No camera permission: the addresses can still be typed. */
    data object CameraRefused : SetupScanNote

    /** The code was not taken, and why; no field changed. */
    data class Refused(val reason: ServerQrError) : SetupScanNote
}

data class SetupUiState(
    /** The text of the local address field, without the scheme ([localScheme] holds it). */
    val local: String = "",
    val public: String = "",
    val localScheme: AddressScheme = AddressScheme.HTTP,
    val publicScheme: AddressScheme = AddressScheme.HTTPS,
    val username: String = "",
    val password: String = "",
    val ssidBinding: Boolean = false,
    val currentSsid: String? = null,
    /** Home SSIDs of the existing account (re-auth), kept while the binding stays on. */
    val keptSsids: Set<String> = emptySet(),
    /** The SSID could not be read, so the binding stays off; null: nothing to say. */
    val ssidHint: SsidHint? = null,
    val loading: Boolean = false,
    val error: SetupError? = null,
    /** Plain-HTTP servers awaiting the user's confirmation (`http://host:port`), or null. */
    val cleartextPrompt: List<String>? = null,
    val done: Boolean = false,
    /** The server offers OpenID sign-in (from `GET /status`). */
    val ssoAvailable: Boolean = false,
    /** The server's own button label, or null for the default. */
    val ssoButtonText: String? = null,
    /** One-shot: the screen opens this in a Custom Tab and reports back with [SetupViewModel.onSsoLaunched]. */
    val ssoLaunchUrl: String? = null,
    /** One more profile ([SetupMode.ADD_PROFILE]): the active account is set aside instead of replaced. */
    val addProfile: Boolean = false,
    /** Adding a profile from the picker: nobody is signed in who could stay signed in. Null: not read yet, the form says neither. */
    val nobodyActive: Boolean? = null,
    /** A forgotten PIN ([SetupMode.UNLOCK]): only this account counts. */
    val unlockServerId: String? = null,
    /** Its name, once read. */
    val unlockName: String? = null,
    /** About the last scan of a server QR code; gone once an address is typed. */
    val scanNote: SetupScanNote? = null,
    /**
     * "Zertifikatsfehler akzeptieren": the form's https addresses are signed in without checking their certificate, and the
     * account keeps that exception ([Account.allowInsecureTls]). Off by default; never set by a QR code or a phone's handover.
     */
    val insecureTls: Boolean = false,
    /** About the server at the addresses typed so far; null: no address, or not asked yet. */
    val serverCheck: ServerCheck? = null,
    /** Android's question about the local network is due, with a word on why before it. */
    val localNetworkPrompt: Boolean = false,
    /** The person asked for it with a button: should Android not ask any more, the system settings open. */
    val localNetworkOrSettings: Boolean = false,
    /** Only the addresses of the active account ([SetupMode.ADDRESSES]): nobody signs in, name and password are not asked. */
    val changesAddresses: Boolean = false,
    /** New addresses that could not be checked, awaiting the user's decision to save them all the same; or null. */
    val uncheckedPrompt: List<String>? = null,
) {
    /** The way of a forgotten PIN asks the account's own server: another address could answer anything. */
    val addressesFixed: Boolean
        get() = unlockServerId != null

    /** The whole local address as typed (scheme and field), or "" while the field is blank. */
    val localAddress: String
        get() = if (local.isBlank()) "" else localScheme.prefix + local.trim()

    /** The whole public address as typed, or "" while the field is blank. */
    val publicAddress: String
        get() = if (public.isBlank()) "" else publicScheme.prefix + public.trim()

    /** The switch for the certificate exception shows once an address with https:// is filled in. */
    val insecureTlsOffered: Boolean
        get() = (local.isNotBlank() && localScheme == AddressScheme.HTTPS) || (public.isNotBlank() && publicScheme == AddressScheme.HTTPS)

    /** An unencrypted local address belongs to the home Wi-Fi only: the form recommends the binding while it is off. */
    val bindingAdvised: Boolean
        get() = local.isNotBlank() && localScheme == AddressScheme.HTTP && !ssidBinding && !addressesFixed

    /** The first gap in the form; null: it can be sent. */
    val missing: SetupError?
        get() = when {
            local.isBlank() && public.isBlank() -> SetupError.MISSING_ADDRESS
            changesAddresses -> null
            username.isBlank() -> SetupError.MISSING_USERNAME
            password.isEmpty() -> SetupError.MISSING_PASSWORD
            else -> null
        }

    val canLogin: Boolean
        get() = !loading && missing == null

    /** The addresses with the Wi-Fi binding as the form has it. */
    fun addresses(local: HttpUrl?, public: HttpUrl?) =
        ServerAddresses(local, public, if (ssidBinding && local != null) keptSsids + setOfNotNull(currentSsid) else emptySet())
}

/** Both address fields set from whole addresses (an account's, a QR code's): each splits into its scheme choice and field. Blank: the default choice. */
private fun SetupUiState.withAddresses(local: String, public: String): SetupUiState {
    val (localScheme, localText) = splitAddress(local, AddressScheme.HTTP)
    val (publicScheme, publicText) = splitAddress(public, AddressScheme.HTTPS)
    return copy(local = localText, localScheme = localScheme, public = publicText, publicScheme = publicScheme)
}

/** The form's mode, from its route: it survives a rotation, a process death and the browser of an SSO sign-in. */
fun setupMode(savedState: SavedStateHandle): SetupMode = savedState.toRoute<Setup>().mode

/** Whose form it is in [SetupMode.UNLOCK], from the same route. */
fun setupUnlockTarget(savedState: SavedStateHandle): String? = savedState.toRoute<Setup>().takeIf { it.mode == SetupMode.UNLOCK }?.serverId

@HiltViewModel
class SetupViewModel(
    private val accounts: AccountStore,
    private val loginClient: LoginClient,
    private val network: NetworkInfo,
    private val sync: SyncTrigger,
    private val oidc: OidcSignIn,
    private val callbacks: OidcCallbackBus,
    private val signOut: AccountSignOut,
    private val addProfile: suspend (Account, accessToken: String, refreshToken: String) -> Unit = { _, _, _ -> },
    mode: SetupMode = SetupMode.SIGN_IN,
    unlockTarget: String? = null,
    /** The account of a forgotten PIN has signed in: it comes in, and its protection goes. */
    private val unlock: suspend (Account, accessToken: String, refreshToken: String) -> Unit = { _, _, _ -> },
    /** Another account signed in on the way of a forgotten PIN: nothing changes, and the session it just got is ended. */
    private val endSession: suspend (Account, refreshToken: String) -> Unit = { _, _ -> },
    /** One line for the diagnostic log; never an address or a host. */
    private val diagnostics: (String) -> Unit = {},
    /** Whether the local address may be used here, the same rule as for the connection. */
    private val rule: LocalAddressRule = LocalAddressRule(network),
    /** The question about the local network was put here: the app does not put it once more on its own. */
    private val localNetworkAsked: suspend () -> Unit = {},
    /** The accounts signed out keeping their data: one of them signing in again gets it back. */
    kept: suspend () -> List<KeptAccount> = { emptyList() },
    /** Uses the session at the account's present server; see [AddressChange]. */
    freshen: suspend (serverId: String) -> AddressChange.Present = { AddressChange.Present.SILENT },
) : ViewModel() {
    @Inject constructor(
        savedState: SavedStateHandle, accounts: AccountStore, loginClient: LoginClient, network: NetworkInfo, sync: SyncTrigger,
        oidc: OidcSignIn, callbacks: OidcCallbackBus, signOut: AccountSignOut, operations: ProfileOperations, logout: ServerLogout,
        rule: LocalAddressRule, settings: UiSettings, kept: KeptAccountStore, api: ApiProvider,
    ) : this(
        accounts, loginClient, network, sync, oidc, callbacks, signOut, operations::add, setupMode(savedState),
        setupUnlockTarget(savedState), operations::unlock, { account, refresh -> logout.logoutProfile(account, refresh) },
        { Log.i(TAG, it) }, rule, settings::setLocalNetworkAsked, { kept.accounts.first() }, { askPresent(api, it) },
    )

    private val signIn = SignIn(loginClient)
    private val identity = AccountIdentity(accounts, kept)
    private val addressChange = AddressChange(accounts, loginClient, rule, freshen)

    /** Addresses to save although they could not be checked: the user said so. */
    private val acceptedUnchecked = mutableSetOf<HttpUrl>()
    private var uncheckedUrls: List<HttpUrl> = emptyList()

    private val _state = MutableStateFlow(SetupUiState(addProfile = mode == SetupMode.ADD_PROFILE, unlockServerId = unlockTarget, changesAddresses = mode == SetupMode.ADDRESSES))
    val state: StateFlow<SetupUiState> = _state.asStateFlow()

    private val confirmed = mutableSetOf<String>()
    private var afterCleartext: (() -> Unit)? = null
    private var statusJob: Job? = null

    /** What waits for the answer to [SetupUiState.localNetworkPrompt]; [localNetworkPut]: this form has asked on its own. */
    private var afterLocalNetwork: (() -> Unit)? = null
    private var localNetworkPut = false
    private var resumeJob: Job? = null
    private var ssoFinishing = false

    /** A phone's handover is being signed in ([signInFromPhone]); called from the listener's IO thread. */
    private val handingOver = AtomicBoolean(false)

    /** The Custom Tab is open and no callback has arrived yet. */
    private var awaitingCallback = false

    init {
        // Re-auth: pre-fill everything but the password from the current account (read locally, no network). Read once: the
        // form belongs to that account's pages and goes with them. Another profile: only where the server is (the family's
        // server, usually); without an active account, the addresses of a saved one.
        viewModelScope.launch {
            _state.value.unlockServerId?.let {
                prefillUnlock(it)
                return@launch
            }
            val adding = mode == SetupMode.ADD_PROFILE
            val active = accounts.account.first()
            if (adding) _state.update { it.copy(nobodyActive = active == null) }
            val a = active ?: (if (adding) accounts.saved.first().firstOrNull() else null) ?: return@launch
            confirmed += a.allowCleartext
            val ssids = a.addresses.homeSsids
            _state.update {
                if (it.local.isNotEmpty() || it.public.isNotEmpty() || it.username.isNotEmpty()) it
                else it.withAddresses(a.addresses.local?.toString()?.trimEnd('/').orEmpty(), a.addresses.public?.toString()?.trimEnd('/').orEmpty()).copy(
                    username = if (adding) "" else a.username,
                    ssidBinding = ssids.isNotEmpty(),
                    currentSsid = ssids.firstOrNull(),
                    keptSsids = ssids,
                    // Signing in again: as the account had it. One more profile starts strict; should the server need it, the
                    // error says so and the switch is one tap away.
                    insecureTls = !adding && a.allowInsecureTls.isNotEmpty(),
                )
            }
            checkStatus()
        }
        // The deep link lauschig://oauth (also one that restarted the process while the tab was open).
        viewModelScope.launch {
            callbacks.pending.filterNotNull().collect {
                callbacks.take()?.let(::onSsoCallback)
            }
        }
    }

    /** The form of a forgotten PIN: everything as the account has it, but the password. Without such an account it stays empty, and nothing can be sent. */
    private suspend fun prefillUnlock(serverId: String) {
        val a = unlockTarget(serverId)
        _state.update { it.copy(unlockServerId = serverId, addProfile = false) }
        if (a == null) return
        confirmed += a.allowCleartext
        val ssids = a.addresses.homeSsids
        _state.update {
            it.withAddresses(a.addresses.local?.toString()?.trimEnd('/').orEmpty(), a.addresses.public?.toString()?.trimEnd('/').orEmpty()).copy(
                username = a.username,
                unlockName = a.username,
                ssidBinding = ssids.isNotEmpty(),
                currentSsid = ssids.firstOrNull(),
                keptSsids = ssids,
                insecureTls = a.allowInsecureTls.isNotEmpty(),
            )
        }
        checkStatus()
    }

    private suspend fun unlockTarget(serverId: String): Account? =
        accounts.account.first()?.takeIf { it.serverId == serverId } ?: accounts.saved.first().firstOrNull { it.serverId == serverId }

    fun onLocalChanged(v: String) {
        if (_state.value.addressesFixed) return
        _state.update {
            val (scheme, text) = splitAddress(v, it.localScheme)
            it.copy(local = text, localScheme = scheme, error = null, scanNote = null)
        }
        checkStatus()
    }

    fun onPublicChanged(v: String) {
        if (_state.value.addressesFixed) return
        _state.update {
            val (scheme, text) = splitAddress(v, it.publicScheme)
            it.copy(public = text, publicScheme = scheme, error = null, scanNote = null)
        }
        checkStatus()
    }

    fun onLocalSchemeChanged(scheme: AddressScheme) {
        if (_state.value.addressesFixed) return
        _state.update { it.copy(localScheme = scheme, error = null, scanNote = null) }
        checkStatus()
    }

    fun onPublicSchemeChanged(scheme: AddressScheme) {
        if (_state.value.addressesFixed) return
        _state.update { it.copy(publicScheme = scheme, error = null, scanNote = null) }
        checkStatus()
    }

    /**
     * "Zertifikatsfehler akzeptieren". Fixed on the way of a forgotten PIN, like the addresses: that account signs in as it is.
     */
    fun onInsecureTlsChanged(on: Boolean) {
        if (_state.value.addressesFixed) return
        _state.update { it.copy(insecureTls = on, error = null) }
        checkStatus()
    }

    /**
     * The text of a scanned QR code (docs/server-qr-code.md). A server code fills the two address fields, as if typed, and
     * nothing else: the form is not sent and nobody is signed in by it. After that everything is as with typed addresses
     * (the check for SSO, the question before plain http). Any other code changes no field. Not on the way of a forgotten
     * PIN, where the addresses are the account's. The text is kept nowhere and never logged.
     */
    fun onQrScanned(text: String) {
        if (_state.value.addressesFixed) return
        when (val result = ServerQr.read(text)) {
            is ServerQrResult.Addresses -> {
                // A code never carries the certificate exception: new addresses from it start strict (E3).
                _state.update { it.withAddresses(result.local, result.public).copy(error = null, scanNote = SetupScanNote.Filled, insecureTls = false) }
                checkStatus()
            }
            is ServerQrResult.Rejected -> _state.update { it.copy(scanNote = SetupScanNote.Refused(result.reason)) }
        }
    }

    /** The camera page opens for a new try: what the form said about the last one goes. */
    fun onScanStarted() = _state.update { it.copy(scanNote = null) }

    /** The camera permission was refused: the form says that typing still works. */
    fun onCameraRefused() = _state.update { it.copy(scanNote = SetupScanNote.CameraRefused) }

    fun onUsernameChanged(v: String) = _state.update { it.copy(username = v, error = null) }
    fun onPasswordChanged(v: String) = _state.update { it.copy(password = v, error = null) }

    fun disableSsidBinding() = _state.update { it.copy(ssidBinding = false, ssidHint = null, keptSsids = emptySet()) }

    /** Called once the location permission is granted: pre-fills the current SSID, or shows a hint and stays off. */
    fun enableSsidBinding() {
        viewModelScope.launch {
            val ssid = network.currentSsid()
            _state.update {
                if (ssid == null) it.copy(ssidBinding = false, currentSsid = null, ssidHint = SsidHint.UNREADABLE)
                else it.copy(ssidBinding = true, currentSsid = ssid, ssidHint = null)
            }
        }
    }

    /** Without the precise location Android does not tell the Wi-Fi's name; [approximate]: the other one was given. */
    fun ssidPermissionDenied(approximate: Boolean = false) = _state.update {
        it.copy(ssidBinding = false, ssidHint = if (approximate) SsidHint.ONLY_APPROXIMATE else SsidHint.DENIED)
    }

    fun login() {
        val s = _state.value
        if (s.loading) return
        s.missing?.let { gap ->
            _state.update { it.copy(error = gap) }
            return
        }
        val local = parse(s.local, s.localScheme)
        val public = parse(s.public, s.publicScheme)
        if ((s.local.isNotBlank() && local == null) || (s.public.isNotBlank() && public == null)) {
            _state.update { it.copy(error = SetupError.INVALID_ADDRESS) }
            return
        }
        if (needsCleartextConfirmation(listOfNotNull(local, public), ::login)) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            if (asksForLocalNetwork(local, public, ::login)) return@launch
            _state.update { it.copy(error = null) }
            attempt(s, local, public)
        }
    }

    /**
     * Before the first request into the home network Android 17+ has to allow it: the question shows, and [retry] runs after
     * the answer. After a no it goes on without the local address; asked again only if that led nowhere.
     */
    private suspend fun asksForLocalNetwork(local: HttpUrl?, public: HttpUrl?, retry: () -> Unit): Boolean {
        if (localNetworkPut || !rule.needsPermission(ServerAddresses(local, public))) return false
        putLocalNetwork(orSettings = _state.value.error == SetupError.LOCAL_NOT_ALLOWED, next = retry)
        return true
    }

    private fun putLocalNetwork(orSettings: Boolean = false, next: () -> Unit) {
        localNetworkPut = true
        afterLocalNetwork = next
        _state.update { it.copy(loading = false, localNetworkPrompt = true, localNetworkOrSettings = orSettings) }
    }

    /** The question about the local network is answered, by Android's own or with "not now". */
    fun onLocalNetworkAnswered() {
        if (!_state.value.localNetworkPrompt) return
        _state.update { it.copy(localNetworkPrompt = false) }
        viewModelScope.launch { localNetworkAsked() }
        val next = afterLocalNetwork
        afterLocalNetwork = null
        next?.invoke()
        checkStatus()
    }

    /** "Check server": asks what the check needs first (plain http, the local network), then checks. */
    fun checkServer() {
        val s = _state.value
        if (s.loading) return
        if (needsCleartextConfirmation(listOfNotNull(parse(s.local, s.localScheme), parse(s.public, s.publicScheme)), ::checkServer)) return
        if (s.serverCheck == ServerCheck.NOT_ALLOWED) putLocalNetwork(orSettings = true) {} else checkStatus()
    }

    /** Asks the user first if a plain-HTTP address is not confirmed yet; [retry] runs once they agree. */
    private fun needsCleartextConfirmation(urls: List<HttpUrl>, retry: () -> Unit): Boolean {
        val unconfirmed = urls.filter { !it.isHttps && it.cleartextKey() !in confirmed }.map { it.cleartextKey() }.distinct()
        if (unconfirmed.isEmpty()) return false
        afterCleartext = retry
        _state.update { it.copy(cleartextPrompt = unconfirmed) }
        return true
    }

    fun confirmCleartext() {
        val prompt = _state.value.cleartextPrompt ?: return
        confirmed += prompt
        _state.update { it.copy(cleartextPrompt = null) }
        val next = afterCleartext ?: ::login
        afterCleartext = null
        next()
        checkStatus()
    }

    fun dismissCleartext() {
        afterCleartext = null
        _state.update { it.copy(cleartextPrompt = null) }
    }

    /**
     * Asks `GET /status` whether the server is there and which sign-in methods it offers (debounced). Plain-HTTP addresses
     * are only asked once the user has confirmed them, a local one only where it is used at all.
     */
    private fun checkStatus() {
        statusJob?.cancel()
        _state.update { it.copy(serverCheck = null) }
        statusJob = viewModelScope.launch {
            delay(STATUS_DEBOUNCE_MS)
            val s = _state.value
            val local = parse(s.local, s.localScheme)
            val public = parse(s.public, s.publicScheme)
            val use = rule.use(s.addresses(local, public))
            val (urls, unconfirmed) = listOfNotNull(public, local.takeIf { use == LocalAddressUse.USED })
                .partition { it.isHttps || it.cleartextKey() in confirmed }
            if (urls.isNotEmpty()) _state.update { it.copy(serverCheck = ServerCheck.CHECKING) }
            var status: StatusResponse? = null
            val problems = mutableSetOf<ServerCheck>()
            var check: ServerCheck? = null
            for (url in urls) {
                when (val answer = signIn.probe(url, acceptInsecure = s.insecureTls)) {
                    is SignIn.Probe.Found -> {
                        status = answer.status
                        check = if (url.isHttps) ServerCheck.FOUND else ServerCheck.FOUND_UNENCRYPTED
                    }
                    SignIn.Probe.Certificate -> problems += ServerCheck.CERTIFICATE
                    SignIn.Probe.OtherAnswer -> problems += ServerCheck.OTHER_ANSWER
                    SignIn.Probe.NoAnswer -> problems += ServerCheck.NO_ANSWER
                }
                if (status != null) break
            }
            if (check == null) {
                if (unconfirmed.isNotEmpty()) problems += ServerCheck.UNCONFIRMED
                if (local != null && use == LocalAddressUse.NOT_ALLOWED) problems += ServerCheck.NOT_ALLOWED
                else if (local != null && use != LocalAddressUse.USED && public == null) problems += ServerCheck.NOT_HERE
                // What the person can do something about comes first.
                check = CHECK_ORDER.firstOrNull { it in problems }
                // A public name that leads into the home network only times out without the permission.
                if (check == ServerCheck.NO_ANSWER && rule.needsPermission(ServerAddresses(local, public))) check = ServerCheck.NOT_ALLOWED
            }
            val sso = status != null && "openid" in status.authMethods
            _state.update {
                it.copy(
                    serverCheck = check,
                    ssoAvailable = sso,
                    ssoButtonText = if (sso) status.authFormData?.authOpenIDButtonText?.takeIf(String::isNotBlank) else null,
                )
            }
        }
    }

    /** The servers of this sign-in with the certificate exception: none while the switch is off. */
    private suspend fun insecureTls(s: SetupUiState, local: HttpUrl?, public: HttpUrl?, here: HttpUrl?): Set<String> =
        if (s.insecureTls) signIn.neededInsecureTls(listOfNotNull(local, public), leftOut = local.takeIf { here == null }) else emptySet()

    /** SSO button: asks the server for the identity provider's page (public address first), the screen then opens it. */
    fun loginWithSso() {
        val s = _state.value
        if (s.loading) return
        val local = parse(s.local, s.localScheme)
        val public = parse(s.public, s.publicScheme)
        if ((s.local.isNotBlank() && local == null) || (s.public.isNotBlank() && public == null) || (local == null && public == null)) {
            _state.update { it.copy(error = SetupError.INVALID_ADDRESS) }
            return
        }
        if (needsCleartextConfirmation(listOfNotNull(local, public), ::loginWithSso)) return
        _state.update { it.copy(loading = true) }
        viewModelScope.launch {
            if (asksForLocalNetwork(local, public, ::loginWithSso)) return@launch
            _state.update { it.copy(error = null) }
            val use = rule.use(s.addresses(local, public))
            val here = local.takeIf { use == LocalAddressUse.USED }
            val insecure = insecureTls(s, local, public, here)
            val flow = OidcFlowContext(
                local = local?.toString(), public = public?.toString(),
                ssidBinding = s.ssidBinding, currentSsid = s.currentSsid, keptSsids = s.keptSsids,
                addProfile = s.addProfile,
                unlockServerId = s.unlockServerId,
                freshLogin = needsFreshLogin(s),
                insecureTls = insecure,
            )
            var failure = SetupError.UNREACHABLE
            for (url in signIn.inOrder(listOfNotNull(public, here), insecure)) {
                when (val r = oidc.start(url, flow)) {
                    is OidcStart.Launch -> {
                        _state.update { it.copy(ssoLaunchUrl = r.url) }
                        return@launch
                    }
                    OidcStart.RedirectNotAllowed -> { failure = SetupError.SSO_REDIRECT_NOT_ALLOWED; break }
                    OidcStart.Unreachable -> Unit
                }
            }
            fail(failure.orLeftOut(use))
        }
    }

    /**
     * The browser may still have a session at the provider, of whoever signed in here last, and it would answer without a word.
     * That walks past the protection of a profile, and it signs the wrong person in. So: on the way of a forgotten PIN, for one more
     * profile, and whenever other profiles are on the device. A single account's sign-in and re-auth stay as they were. Who else
     * is on the device cannot be read: the stricter way.
     */
    private suspend fun needsFreshLogin(s: SetupUiState): Boolean = s.addProfile || s.unlockServerId != null || try {
        accounts.saved.first().isNotEmpty()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        true
    }

    /** The screen has handed the URL to the Custom Tab. */
    fun onSsoLaunched() {
        awaitingCallback = true
        _state.update { it.copy(ssoLaunchUrl = null) }
    }

    /** The Custom Tab could not be opened (no browser). */
    fun onSsoLaunchFailed() {
        awaitingCallback = false
        _state.update { it.copy(ssoLaunchUrl = null, loading = false, error = SetupError.SSO_FAILED) }
    }

    /**
     * Back in the foreground. A callback arrives (onNewIntent) before this; if none did within a second the user closed
     * the tab, so the spinner stops without an error.
     */
    fun onResumed() {
        if (!awaitingCallback) return
        resumeJob?.cancel()
        resumeJob = viewModelScope.launch {
            delay(RESUME_GRACE_MS)
            if (awaitingCallback) {
                awaitingCallback = false
                _state.update { it.copy(loading = false) }
            }
        }
    }

    private fun onSsoCallback(cb: OidcCallback) {
        if (_state.value.done || ssoFinishing) return // replayed after a recreation, or a second link while one is running
        ssoFinishing = true
        viewModelScope.launch {
            try {
                // Foreign or stale links change nothing, not even the spinner of a running password login.
                if (!oidc.matchesPending(cb)) return@launch
                awaitingCallback = false
                resumeJob?.cancel()
                // What it started as counts from here on: should it fail, a second try on this form adds too. Read now,
                // since a refused attempt is gone afterwards; a form that adds stays one.
                val adding = oidc.pendingAddsProfile()
                val unlocking = oidc.pendingUnlock()
                _state.update { it.copy(loading = true, error = null, addProfile = it.addProfile || adding) }
                if (unlocking != null && unlocking != _state.value.unlockServerId) prefillUnlock(unlocking)
                val result = try {
                    oidc.finish(cb)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OidcException) {
                    return@launch fail(if (e.reason == OidcException.Reason.UNREACHABLE) SetupError.UNREACHABLE else SetupError.SSO_FAILED)
                } catch (_: Exception) {
                    return@launch fail(SetupError.SSO_FAILED)
                }
                // Addresses and SSID binding are the ones the flow started with (survives a process restart).
                val f = result.flow
                val local = f.local?.toHttpUrlOrNull()
                val public = f.public?.toHttpUrlOrNull()
                val (l, p) =
                    if (local == null && public == null) (if (result.baseUrl.isHttps) null to result.baseUrl else result.baseUrl to null)
                    else local to public
                // So is what it started as: the form may have come back another way, the old account must not be signed out.
                val s = _state.value.copy(
                    ssidBinding = f.ssidBinding, currentSsid = f.currentSsid, keptSsids = f.keptSsids, addProfile = f.addProfile, unlockServerId = f.unlockServerId,
                    insecureTls = f.insecureTls.isNotEmpty(),
                )
                // Only what the attempt decided at its start, and only for its own https addresses.
                val insecure = f.insecureTls intersect listOfNotNull(l, p).filter { it.isHttps }.map { it.tlsKey() }.toSet()
                complete(s, l, p, result.response, result.baseUrl, insecure)?.let(::fail)
            } finally {
                ssoFinishing = false
            }
        }
    }

    /** The session was not accepted at the new address: the form goes on as the sign-in of this account, with the addresses as typed. */
    fun signInInstead() {
        if (_state.value.loading) return
        _state.update { it.copy(changesAddresses = false, error = null) }
    }

    /** The unchecked addresses are right: save them. */
    fun confirmUnchecked() {
        if (_state.value.uncheckedPrompt == null) return
        acceptedUnchecked += uncheckedUrls
        _state.update { it.copy(uncheckedPrompt = null) }
        login()
    }

    fun dismissUnchecked() = _state.update { it.copy(uncheckedPrompt = null) }

    private suspend fun changeAddresses(s: SetupUiState, local: HttpUrl?, public: HttpUrl?) {
        val addresses = s.addresses(local, public)
        when (val r = addressChange.change(addresses, s.insecureTls, acceptedUnchecked.toSet())) {
            AddressChange.Result.Saved -> {
                sync.syncNow() // not awaited; what waited for the server goes up
                _state.update { it.copy(loading = false, done = true) }
            }
            is AddressChange.Result.Unchecked -> {
                uncheckedUrls = r.urls
                _state.update { it.copy(loading = false, uncheckedPrompt = r.urls.map(HttpUrl::toString)) }
            }
            is AddressChange.Result.Failed -> fail(r.reason.error().orLeftOut(rule.use(addresses)))
        }
    }

    private fun AddressChange.Reason.error(): SetupError = when (this) {
        AddressChange.Reason.UNREACHABLE -> SetupError.UNREACHABLE
        AddressChange.Reason.CERTIFICATE -> SetupError.CERTIFICATE
        AddressChange.Reason.NOT_AUDIOBOOKSHELF -> SetupError.NOT_AUDIOBOOKSHELF
        AddressChange.Reason.OTHER_SERVER -> SetupError.OTHER_SERVER
        AddressChange.Reason.SESSION_REFUSED -> SetupError.SESSION_REFUSED
        AddressChange.Reason.TAKEN -> SetupError.ADDRESS_TAKEN
        AddressChange.Reason.NOT_SAVED -> SetupError.SAVE_FAILED
    }

    private suspend fun attempt(s: SetupUiState, local: HttpUrl?, public: HttpUrl?) {
        if (s.changesAddresses) return changeAddresses(s, local, public)
        val request = LoginRequest(s.username.trim(), s.password)
        val use = rule.use(s.addresses(local, public))
        val here = local.takeIf { use == LocalAddressUse.USED }
        val insecure = insecureTls(s, local, public, here)
        when (val r = signIn.withPassword(listOfNotNull(here, public), request, insecure, exceptionOn = s.insecureTls)) {
            is SignIn.Result.SignedIn -> complete(s, local, public, r.response, r.url, insecure)?.let(::fail)
            is SignIn.Result.Failed -> fail(r.reason.error().orLeftOut(use))
        }
    }

    private fun SignIn.Reason.error(): SetupError = when (this) {
        SignIn.Reason.WRONG_LOGIN -> SetupError.WRONG_LOGIN
        SignIn.Reason.CERTIFICATE -> SetupError.CERTIFICATE
        SignIn.Reason.REDIRECT_TO_HTTPS -> SetupError.REDIRECT_TO_HTTPS
        SignIn.Reason.REDIRECT -> SetupError.REDIRECT
        SignIn.Reason.TOO_MANY_TRIES -> SetupError.TOO_MANY_TRIES
        SignIn.Reason.SERVER_ERROR -> SetupError.SERVER_ERROR
        SignIn.Reason.NOT_AUDIOBOOKSHELF -> SetupError.NOT_AUDIOBOOKSHELF
        SignIn.Reason.UNREACHABLE -> SetupError.UNREACHABLE
    }

    /** Nothing answered, and the local address was not even tried: then that is what to say. */
    private fun SetupError.orLeftOut(use: LocalAddressUse): SetupError = if (this != SetupError.UNREACHABLE) this else when (use) {
        LocalAddressUse.USED, LocalAddressUse.OTHER_SERVER -> this
        LocalAddressUse.NOT_HOME_WIFI -> SetupError.LOCAL_NOT_HOME
        LocalAddressUse.WIFI_UNKNOWN -> SetupError.LOCAL_WIFI_UNKNOWN
        LocalAddressUse.MOBILE_DATA -> SetupError.LOCAL_ON_MOBILE_DATA
        LocalAddressUse.NOT_ALLOWED -> SetupError.LOCAL_NOT_ALLOWED
    }

    /**
     * A session the phone handed over: exchanged at the server, then saved like any sign-in. Never in the mode of a forgotten
     * PIN, where only that account's own password counts. The addresses were checked by the format and seen on the phone,
     * plain http included, so nothing is asked here; the form shows nothing of it, the TV's code page says how it went.
     */
    suspend fun signInFromPhone(handover: PhoneHandover): HandoverReply {
        // One at a time: Home and back, or "New code", opens another port while a sign-in may still run, and a second packet
        // must not sign in alongside it. Released in finally, so neither a failure nor a cancellation leaves it taken.
        if (!handingOver.compareAndSet(false, true)) return HandoverReply.FAILED
        try {
            return signInFromPhoneOnce(handover)
        } finally {
            handingOver.set(false)
        }
    }

    private suspend fun signInFromPhoneOnce(handover: PhoneHandover): HandoverReply {
        val s = _state.value
        if (s.addressesFixed || s.done) return HandoverReply.FAILED
        val local = handover.local?.let { it.toHttpUrlOrNull() ?: return HandoverReply.FAILED }
        val public = handover.public?.let { it.toHttpUrlOrNull() ?: return HandoverReply.FAILED }
        if (local == null && public == null) return HandoverReply.FAILED
        val here = local.takeIf { rule.use(ServerAddresses(local, public)) == LocalAddressUse.USED }
        val signedIn = when (val r = signIn.withHandedOver(listOfNotNull(here, public), handover.refresh)) {
            is SignIn.Result.SignedIn -> r
            is SignIn.Result.Failed -> return if (r.reason == SignIn.Reason.WRONG_LOGIN) HandoverReply.SIGN_IN_REFUSED else HandoverReply.SERVER_UNREACHABLE
        }
        val response = signedIn.response
        // No SSID binding: the TV cannot read the Wi-Fi's name, and the handover carries none.
        // Nor the certificate exception: whatever the form's switch says, a handover never brings it (E3).
        val form = s.copy(ssidBinding = false, keptSsids = emptySet(), currentSsid = null, insecureTls = false)
        val error = try {
            complete(form, local, public, response, signedIn.url, insecure = emptySet())
        } catch (e: CancellationException) {
            // Saving switches the active account, and on the TV the old account's pages go at once, the caller's scope
            // with them. The account is in once `done` is set (inside the save), and the phone must hear so.
            if (_state.value.done) return HandoverReply.SIGNED_IN
            endUnusedSession(form, local, public, response)
            throw e
        }
        // Nothing between `done` (set in complete) and this answer may suspend: the page leaves at once, and the
        // listener writes what this returns even when its scope is cancelled right after.
        if (error == null) return HandoverReply.SIGNED_IN
        endUnusedSession(form, local, public, response)
        return HandoverReply.FAILED
    }

    /**
     * The exchange worked but nothing was saved: the TV holds the only current token of a session nobody will use, so it is
     * ended at the server with that new token. Best effort; without a refresh token there is nothing to end.
     */
    private suspend fun endUnusedSession(s: SetupUiState, local: HttpUrl?, public: HttpUrl?, response: LoginResponse) {
        val refresh = response.user.refreshToken ?: return
        withContext(NonCancellable) {
            try {
                endSession(signIn.accountFor(s.addresses(local, public), response.user, insecure = emptySet()), refresh)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Shared by every way of signing in: validates the tokens, saves the account and finishes setup. Null: done; otherwise
     * what went wrong, for the caller to show or answer. [answeredAt]: the address that let the user in.
     */
    private suspend fun complete(
        s: SetupUiState, local: HttpUrl?, public: HttpUrl?, response: LoginResponse, answeredAt: HttpUrl, insecure: Set<String>,
    ): SetupError? {
        val user = response.user
        val access = user.accessToken
        val refresh = user.refreshToken
        if (access == null || refresh == null) return SetupError.SERVER_TOO_OLD
        val signedIn = signIn.accountFor(s.addresses(local, public), user, insecure)
        val serverId = try {
            // The way of a forgotten PIN is on the addresses of its account, so there the user alone says who it is.
            if (s.unlockServerId != null) unlockTarget(s.unlockServerId)?.takeIf { it.userId == user.id }?.serverId ?: signedIn.serverId
            else identity.of(signedIn, activesForm = !s.addProfile, answeredAt) { acceptedBy(it, access) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return SetupError.SAVE_FAILED // never a second, empty account because the first could not be read
        }
        if (serverId == null) {
            withContext(NonCancellable) { endSession(signedIn, refresh) }
            return SetupError.ADDRESS_TAKEN
        }
        val account = signedIn.copy(serverId = serverId)
        // The way of a forgotten PIN: exactly this account, on the addresses it has. Anyone else changes nothing.
        if (s.unlockServerId != null && account.serverId != s.unlockServerId) {
            withContext(NonCancellable) { endSession(account, refresh) }
            return SetupError.UNLOCK_OTHER_ACCOUNT
        }
        // The form is one of the pages of the account before: when the account changes it goes, this view model with it. The
        // sign-in has happened by then and goes through to the end.
        val saved = withContext(NonCancellable) {
            val stored = try {
                // One more profile: the active account is set aside and stays signed in. A re-auth with another account is
                // another server id ([AccountIdentity]): the old one is signed out keeping its data (it then shows
                // under „Downloads früherer Konten“), so none of its work keeps running and nothing of it is left
                // unreachable – and replaced in the same step, so the app never shows "no account".
                // One account operation, after any other one still running (a sign-out, a profile switch).
                when {
                    s.unlockServerId != null -> unlock(account, access, refresh)
                    s.addProfile -> addProfile(account, access, refresh)
                    else -> signOut.signIn(account, access, refresh)
                }
                true
            } catch (e: Exception) {
                false
            }
            if (stored) {
                sync.syncNow() // not awaited; runs in WorkManager
                // Here, with the save: should the page go during it, the sign-in still counts as done, and the phone's
                // handover can tell so.
                _state.update { it.copy(loading = false, password = "", done = true) }
            }
            stored
        }
        // No host, no address: only that the exception is on.
        if (saved && account.allowInsecureTls.isNotEmpty()) diagnostics("signed in with the certificate exception on: certificates of its https servers are not checked")
        return if (saved) null else SetupError.SAVE_FAILED
    }

    /** The server of [account], at one of the addresses it has, accepts the session just made elsewhere: it is the same server. */
    private suspend fun acceptedBy(account: Account, access: String): Boolean {
        val local = account.addresses.local.takeIf { rule.use(account.addresses) == LocalAddressUse.USED }
        return listOfNotNull(account.addresses.public, local).any { url ->
            try {
                loginClient.me(url, access, account.effectiveInsecureTls).id == account.userId
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun fail(error: SetupError) {
        // The next try asks once more.
        if (error == SetupError.LOCAL_NOT_ALLOWED) localNetworkPut = false
        _state.update { it.copy(loading = false, error = error) }
    }

    /**
     * Blank -> null. A field without a scheme gets the one chosen in front of it; another scheme at its start makes it
     * invalid. Only the start counts: a `://` further in (a query, say) belongs to the address.
     */
    private fun parse(raw: String, scheme: AddressScheme): HttpUrl? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val withScheme = if (LEADING_SCHEME.containsMatchIn(t)) t else scheme.prefix + t
        return withScheme.toHttpUrlOrNull()
    }

    private companion object {
        val LEADING_SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
        const val TAG = "Setup"
        val CHECK_ORDER = listOf(
            ServerCheck.UNCONFIRMED, ServerCheck.NOT_ALLOWED, ServerCheck.CERTIFICATE, ServerCheck.OTHER_ANSWER, ServerCheck.NOT_HERE, ServerCheck.NO_ANSWER,
        )
        const val STATUS_DEBOUNCE_MS = 500L
        const val RESUME_GRACE_MS = 1_000L
        const val SESSION_CHECK_MS = 8_000L

        /** What the present server says to a request of [serverId] now, renewing the access token if it has run out. */
        suspend fun askPresent(api: ApiProvider, serverId: String): AddressChange.Present = try {
            val me = withTimeoutOrNull(SESSION_CHECK_MS) { api.meApi(serverId).first()?.me() }
            if (me != null) AddressChange.Present.ACCEPTS else AddressChange.Present.SILENT
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is HttpException && e.code() == 401) AddressChange.Present.REFUSES else AddressChange.Present.SILENT
        }
    }
}

/**
 * An SSO sign-in came back from the browser: its answer waits ([OidcCallbackBus]) and no form is there to take it, when the
 * process died and no page was saved. Only the answer to the attempt we started counts; a foreign link opens nothing.
 */
@HiltViewModel
class SsoReturnViewModel @Inject constructor(callbacks: OidcCallbackBus, oidc: OidcSignIn) : ViewModel() {
    /** The answer waits, for this form: what the attempt was started as. */
    val waiting: StateFlow<Setup?> = callbacks.pending
        .map { entry ->
            if (entry == null || !oidc.matchesPending(entry.callback)) return@map null
            val unlocking = oidc.pendingUnlock()
            when {
                unlocking != null -> Setup.unlock(unlocking)
                oidc.pendingAddsProfile() -> Setup(SetupMode.ADD_PROFILE)
                else -> Setup()
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}
