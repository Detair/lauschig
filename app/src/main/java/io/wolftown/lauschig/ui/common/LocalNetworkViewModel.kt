package io.wolftown.lauschig.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.connection.AddressResolver
import io.wolftown.lauschig.connection.ConnectionState
import io.wolftown.lauschig.connection.LocalAddressRule
import io.wolftown.lauschig.connection.ServerAddresses
import io.wolftown.lauschig.net.ApiProvider
import io.wolftown.lauschig.settings.UiSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * The local network permission (Android 17+) for the account that is signed in: [blocked] while its server needs it and it is
 * missing, [question] once, for an account from before the update or one whose server turns out to be at home.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LocalNetworkViewModel(
    addresses: Flow<ServerAddresses?>,
    connection: Flow<ConnectionState>,
    asked: Flow<Boolean>,
    private val setAsked: suspend () -> Unit,
    private val needsPermission: suspend (ServerAddresses) -> Boolean,
    /** The connection is checked again right away. */
    private val recheck: () -> Unit,
) : ViewModel() {
    @Inject constructor(accounts: AccountStore, api: ApiProvider, settings: UiSettings, rule: LocalAddressRule, resolver: AddressResolver) : this(
        accounts.account.map { it?.addresses }, api.connection, settings.localNetworkAsked, settings::setLocalNetworkAsked,
        rule::needsPermission, resolver::recheck,
    )

    private val looks = MutableStateFlow(0)

    /** Looked at again with every change of the connection: only at home the public name may lead into the home network. */
    val blocked: StateFlow<Boolean> = combine(addresses.distinctUntilChanged(), connection.distinctUntilChanged(), looks) { a, _, _ -> a }
        .mapLatest { a -> a != null && needsPermission(a) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val question: StateFlow<Boolean> = combine(blocked, asked) { missing, before -> missing && !before }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Android's question was answered, or the person said "not now": not asked again on its own. */
    fun answered() {
        viewModelScope.launch { setAsked() }
        look()
        recheck()
    }

    /** Back in the app: the permission may have been given in the settings. */
    fun onResumed() {
        val before = blocked.value
        look()
        if (before) recheck()
    }

    private fun look() = looks.update { it + 1 }
}
