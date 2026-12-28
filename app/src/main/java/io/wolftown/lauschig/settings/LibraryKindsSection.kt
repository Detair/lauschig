package io.wolftown.lauschig.settings

import io.wolftown.lauschig.ui.common.SettingsSection
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.db.dao.LibraryDao
import io.wolftown.lauschig.db.entities.LibraryEntity
import io.wolftown.lauschig.db.entities.LibraryKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The account's book libraries; whether one holds audiobooks or radio plays is guessed from its name until the user says so. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class LibraryKindsViewModel @Inject constructor(accounts: AccountStore, private val libraries: LibraryDao) : ViewModel() {
    val state: StateFlow<List<LibraryEntity>> = accounts.account.map { it?.serverId }.distinctUntilChanged()
        .flatMapLatest { sid -> if (sid == null) flowOf(emptyList()) else libraries.observeAll(sid) }
        // Podcast libraries are what they are.
        .map { all -> all.filter { it.kind != LibraryKind.PODCAST } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Choosing what the name says anyway is no choice: a later rename on the server counts again. */
    fun choose(library: LibraryEntity, kind: LibraryKind) {
        viewModelScope.launch { libraries.setKindOverride(library.serverId, library.id, kind.takeIf { it != library.kind }) }
    }
}

@Composable
fun LibraryKindsSection(viewModel: LibraryKindsViewModel = hiltViewModel()) {
    val libraries by viewModel.state.collectAsStateWithLifecycle()
    LibraryKindsSectionContent(libraries, viewModel::choose)
}

@Composable
fun LibraryKindsSectionContent(libraries: List<LibraryEntity>, onChoose: (LibraryEntity, LibraryKind) -> Unit) {
    if (libraries.isEmpty()) return
    SettingsSection(R.string.settings_section_libraries)
    libraries.forEach { library -> LibraryKindRow(library) { onChoose(library, it) } }
}

@Composable
private fun LibraryKindRow(library: LibraryEntity, onChoose: (LibraryKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(library.name) },
            supportingContent = { Text(stringResource(R.string.settings_library_kind_hint)) },
            trailingContent = { Text(stringResource(library.effectiveKind.label())) },
            modifier = Modifier.fillMaxWidth().clickable { open = true }.testTag("libraryKind:${library.id}"),
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            listOf(LibraryKind.AUDIOBOOK, LibraryKind.HOERSPIEL).forEach { kind ->
                DropdownMenuItem(
                    text = { Text(stringResource(kind.label())) },
                    onClick = { open = false; onChoose(kind) },
                    modifier = Modifier.testTag("libraryKind:${library.id}:$kind"),
                )
            }
        }
    }
}

private fun LibraryKind.label(): Int = if (this == LibraryKind.HOERSPIEL) R.string.filter_radio_plays else R.string.filter_audiobooks
