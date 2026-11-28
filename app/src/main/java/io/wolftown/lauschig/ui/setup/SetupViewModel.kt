package io.wolftown.lauschig.ui.setup

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.absapi.auth.AbsUser
import io.wolftown.lauschig.absapi.auth.LoginRequest
import io.wolftown.lauschig.absapi.auth.LoginResponse
import io.wolftown.lauschig.absapi.auth.StatusResponse
import io.wolftown.lauschig.account.Account
import io.wolftown.lauschig.account.AccountSignOut
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.account.ServerLogout
import io.wolftown.lauschig.account.cleartextKey
import io.wolftown.lauschig.account.tlsKey
import io.wolftown.lauschig.diagnostics.Log
import io.wolftown.lauschig.net.isCertificateFailure
import io.wolftown.lauschig.connection.NetworkInfo
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.serverqr.ServerQr
import io.wolftown.lauschig.serverqr.ServerQrError
import io.wolftown.lauschig.serverqr.ServerQrResult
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
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.HttpException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject

enum class SetupError {
    INVALID_ADDRESS, UNREACHABLE, WRONG_LOGIN, SERVER_TOO_OLD, SAVE_FAILED, SSO_REDIRECT_NOT_ALLOWED, SSO_FAILED, UNLOCK_OTHER_ACCOUNT,

    /** An https address refused the server's certificate while "Zertifikatsfehler akzeptieren" was off. */
    CERTIFICATE,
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
    /** The SSID could not be read (permission denied or no Wi-Fi), so the binding stays off. */
    val ssidHint: Boolean = false,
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

    val canLogin: Boolean
        get() = !loading && (local.isNotBlank() || public.isNotBlank()) && username.isNotBlank() && password.isNotEmpty()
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
) : ViewModel() {
    @Inject constructor(
        savedState: SavedStateHandle, accounts: AccountStore, loginClient: LoginClient, network: NetworkInfo, sync: SyncTrigger,
        oidc: OidcSignIn, callbacks: OidcCallbackBus, signOut: AccountSignOut, operations: ProfileOperations, logout: ServerLogout,
    ) : this(
        accounts, loginClient, network, sync, oidc, callbacks, signOut, operations::add, setupMode(savedState),
        setupUnlockTarget(savedState), operations::unlock, { account, refresh -> logout.logoutProfile(account, refresh) },
        { Log.i(TAG, it) },
    )

    private val _state = MutableStateFlow(SetupUiState(addProfile = mode == SetupMode.ADD_PROFILE, unlockServerId = unlockTarget))
    val state: StateFlow<SetupUiState> = _state.asStateFlow()

    private val confirmed = mutableSetOf<String>()
    private var afterCleartext: (() -> Unit)? = null
    private var statusJob: Job? = null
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
        val a = accounts.account.first()?.takeIf { it.serverId == serverId } ?: accounts.saved.first().firstOrNull { it.serverId == serverId }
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

    fun disableSsidBinding() = _state.update { it.copy(ssidBinding = false, ssidHint = false, keptSsids = emptySet()) }

    /** Called once the location permission is granted: pre-fills the current SSID, or shows a hint and stays off. */
    fun enableSsidBinding() {
        viewModelScope.launch {
            val ssid = network.currentSsid()
            _state.update {
                if (ssid == null) it.copy(ssidBinding = false, currentSsid = null, ssidHint = true)
                else it.copy(ssidBinding = true, currentSsid = ssid, ssidHint = false)
            }
        }
    }

    fun ssidPermissionDenied() = _state.update { it.copy(ssidBinding = false, ssidHint = true) }

    fun login() {
        val s = _state.value
        if (!s.canLogin) return
        val local = parse(s.local, s.localScheme)
        val public = parse(s.public, s.publicScheme)
        if ((s.local.isNotBlank() && local == null) || (s.public.isNotBlank() && public == null)) {
            _state.update { it.copy(error = SetupError.INVALID_ADDRESS) }
            return
        }
        if (needsCleartextConfirmation(listOfNotNull(local, public), ::login)) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch { attempt(s, local, public) }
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
     * Asks `GET /status` which sign-in methods the server offers (debounced; errors are ignored). Plain-HTTP addresses
     * are only asked once the user has confirmed them.
     */
    private fun checkStatus() {
        statusJob?.cancel()
        statusJob = viewModelScope.launch {
            delay(STATUS_DEBOUNCE_MS)
            val s = _state.value
            val urls = listOfNotNull(parse(s.public, s.publicScheme), parse(s.local, s.localScheme))
                .filter { it.isHttps || it.cleartextKey() in confirmed }
            var status: StatusResponse? = null
            for (url in urls) {
                status = statusOf(s, url)
                if (status != null) break
            }
            val sso = status != null && "openid" in status.authMethods
            _state.update {
                it.copy(
                    ssoAvailable = sso,
                    ssoButtonText = if (sso) status?.authFormData?.authOpenIDButtonText?.takeIf(String::isNotBlank) else null,
                )
            }
        }
    }

    /**
     * `GET /status` at [url], strictly first. Only a refused certificate at an https address, with the switch on, asks again
     * with the exception for that one server. Null: no answer.
     */
    private suspend fun statusOf(s: SetupUiState, url: HttpUrl): StatusResponse? = try {
        loginClient.status(url)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (s.insecureTls && url.isHttps && e.isCertificateFailure()) {
            try {
                loginClient.status(url, setOf(url.tlsKey()))
            } catch (e2: CancellationException) {
                throw e2
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
    }

    /**
     * With the switch on: the https addresses of [urls] that need the exception. Each is asked strictly first (`GET /status`
     * without it). One that passes stays checked, also in the sign-in itself. One whose certificate is refused needs it. One
     * that does not answer at all cannot be decided now; the person switched the exception on on purpose, so it gets it.
     * With the switch off: none.
     */
    private suspend fun neededInsecureTls(s: SetupUiState, urls: List<HttpUrl>): Set<String> {
        if (!s.insecureTls) return emptySet()
        return urls.filter { it.isHttps }.filter { url ->
            try {
                loginClient.status(url)
                false
            } catch (e: CancellationException) {
                throw e
            } catch (_: HttpException) {
                false // the server answered over a strictly checked connection
            } catch (_: Exception) {
                true // the certificate was refused, or no answer
            }
        }.map { it.tlsKey() }.toSet()
    }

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
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val flow = OidcFlowContext(
                local = local?.toString(), public = public?.toString(),
                ssidBinding = s.ssidBinding, currentSsid = s.currentSsid, keptSsids = s.keptSsids,
                addProfile = s.addProfile,
                unlockServerId = s.unlockServerId,
                freshLogin = needsFreshLogin(s),
                insecureTls = neededInsecureTls(s, listOfNotNull(local, public)),
            )
            var failure = SetupError.UNREACHABLE
            for (url in listOfNotNull(public, local)) {
                when (val r = oidc.start(url, flow)) {
                    is OidcStart.Launch -> {
                        _state.update { it.copy(ssoLaunchUrl = r.url) }
                        return@launch
                    }
                    OidcStart.RedirectNotAllowed -> { failure = SetupError.SSO_REDIRECT_NOT_ALLOWED; break }
                    OidcStart.Unreachable -> Unit
                }
            }
            fail(failure)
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
                complete(s, l, p, result.response, insecure)?.let(::fail)
            } finally {
                ssoFinishing = false
            }
        }
    }

    private suspend fun attempt(s: SetupUiState, local: HttpUrl?, public: HttpUrl?) {
        val request = LoginRequest(s.username.trim(), s.password)
        val insecure = neededInsecureTls(s, listOfNotNull(local, public))
        var failure = SetupError.UNREACHABLE
        for (url in listOfNotNull(local, public)) {
            try {
                complete(s, local, public, loginClient.login(url, request, insecure), insecure)?.let(::fail)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                // The server answered: wrong credentials are final, other errors try the next address.
                if (e.code() == 401 || e.code() == 403) return fail(SetupError.WRONG_LOGIN)
            } catch (e: Exception) {
                // A refused certificate says so, unless another address answered; with the switch on it stays "unreachable".
                if (url.isHttps && !s.insecureTls && e.isCertificateFailure()) failure = SetupError.CERTIFICATE
            }
        }
        fail(failure)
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
        for (url in listOfNotNull(local, public)) {
            val response = try {
                // Never with the certificate exception: a handover must not switch the check off (E3).
                loginClient.refresh(url, handover.refresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpException) {
                // The server answered: a session it refuses is refused at every address.
                if (e.code() == 401 || e.code() == 403) return HandoverReply.SIGN_IN_REFUSED
                continue
            } catch (_: Exception) {
                continue
            }
            // No SSID binding: the TV cannot read the Wi-Fi's name, and the handover carries none.
            // Nor the certificate exception: whatever the form's switch says, a handover never brings it (E3).
            val form = s.copy(ssidBinding = false, keptSsids = emptySet(), currentSsid = null, insecureTls = false)
            val error = try {
                complete(form, local, public, response, insecure = emptySet())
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
        return HandoverReply.SERVER_UNREACHABLE
    }

    /**
     * The exchange worked but nothing was saved: the TV holds the only current token of a session nobody will use, so it is
     * ended at the server with that new token. Best effort; without a refresh token there is nothing to end.
     */
    private suspend fun endUnusedSession(s: SetupUiState, local: HttpUrl?, public: HttpUrl?, response: LoginResponse) {
        val refresh = response.user.refreshToken ?: return
        withContext(NonCancellable) {
            try {
                endSession(accountFor(s, local, public, response.user, insecure = emptySet()), refresh)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Shared by every way of signing in: validates the tokens, saves the account and finishes setup. Null: done; otherwise
     * what went wrong, for the caller to show or answer.
     */
    private suspend fun complete(s: SetupUiState, local: HttpUrl?, public: HttpUrl?, response: LoginResponse, insecure: Set<String>): SetupError? {
        val user = response.user
        val access = user.accessToken
        val refresh = user.refreshToken
        if (access == null || refresh == null) return SetupError.SERVER_TOO_OLD
        val account = accountFor(s, local, public, user, insecure)
        // The way of a forgotten PIN: exactly this account, on the addresses it has. Anyone else changes nothing.
        if (s.unlockServerId != null && account.serverId != s.unlockServerId) {
            withContext(NonCancellable) { endSession(account, refresh) }
            return SetupError.UNLOCK_OTHER_ACCOUNT
        }
        // The form is one of the pages of the account before: when the account changes it goes, this view model with it. The
        // sign-in has happened by then and goes through to the end.
        val saved = withContext(NonCancellable) {
            val stored = try {
                // One more profile: the active account is set aside and stays signed in. A re-auth with another account or
                // another public address is another server id: the old one is signed out keeping its data (it then shows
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

    /** [insecure]: the servers that need the certificate exception, as decided for this sign-in ([neededInsecureTls]). */
    private fun accountFor(s: SetupUiState, local: HttpUrl?, public: HttpUrl?, user: AbsUser, insecure: Set<String>): Account {
        val addresses = ServerAddresses(
            local, public,
            if (s.ssidBinding && local != null) s.keptSsids + setOfNotNull(s.currentSsid) else emptySet(),
        )
        return Account(
            serverId = Account.computeServerId(addresses, user.id),
            userId = user.id,
            username = user.username,
            isAdmin = user.type == "admin" || user.type == "root",
            addresses = addresses,
            allowCleartext = listOfNotNull(local, public).filter { !it.isHttps }.map { it.cleartextKey() }.toSet(),
            allowInsecureTls = insecure,
        )
    }

    private fun fail(error: SetupError) = _state.update { it.copy(loading = false, error = error) }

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
        const val STATUS_DEBOUNCE_MS = 500L
        const val RESUME_GRACE_MS = 1_000L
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
