package io.wolftown.lauschig.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.wolftown.lauschig.R
import io.wolftown.lauschig.account.AccountStore
import io.wolftown.lauschig.cleanup.FinishedDownloadCleaner
import io.wolftown.lauschig.download.AutoDeleteMode
import io.wolftown.lauschig.download.DownloadSettings
import io.wolftown.lauschig.download.MeteredDownload
import io.wolftown.lauschig.external.AudibleRegions
import io.wolftown.lauschig.ui.common.PageHeader
import io.wolftown.lauschig.ui.common.SettingsSection
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class SettingsUiState(
    val nextVolume: NextVolumeMode = NextVolumeMode.SUGGEST,
    val wifiOnly: Boolean = true,
    val cleanupReminder: Boolean = true,
    val missingVolumes: Boolean = false,
    val audibleRegion: String = AudibleRegions.DEFAULT,
    val autoDownload: AutoDownloadMode = AutoDownloadMode.OFF,
    val downloadOnPlay: Boolean = true,
    val meteredOnPlay: MeteredDownload = MeteredDownload.ASK,
    val autoDelete: AutoDeleteMode = AutoDeleteMode.NEVER,
    /** Turning the automatic clean-up on would delete existing downloads: the question before it is switched on. */
    val autoDeleteConfirm: AutoDeleteConfirm? = null,
    val playback: PlaybackPrefs = PlaybackPrefs(),
    val appearance: Appearance = Appearance(),
    /** Someone is signed in: only then can a TV be set up with this phone. */
    val signedIn: Boolean = false,
)

/** [count] downloads of [bytes] of the account [serverId] would go if [mode] were switched on there. */
@Immutable
data class AutoDeleteConfirm(val mode: AutoDeleteMode, val count: Int, val bytes: Long, val serverId: String)

@Immutable
data class PlaybackPrefs(
    val rewindSec: Int = PlaybackSettings.DEFAULT_REWIND,
    val defaultSpeed: Float = 1f,
    val skipSilence: Boolean = false,
    val defaultBoostDb: Int = 0,
    val autoResume: Boolean = false,
    val continueOnStart: Boolean = false,
    val seekBackSec: Int = PlaybackSettings.DEFAULT_SEEK_BACK,
    val seekForwardSec: Int = PlaybackSettings.DEFAULT_SEEK_FORWARD,
    val sleepChime: Boolean = true,
    val speechCompressor: Boolean = false,
)

/** Callbacks of the playback section. */
class PlaybackPrefsActions(
    val onRewind: (Int) -> Unit = {},
    val onDefaultSpeed: (Float) -> Unit = {},
    val onSkipSilence: (Boolean) -> Unit = {},
    val onDefaultBoost: (Int) -> Unit = {},
    val onAutoResume: (Boolean) -> Unit = {},
    val onContinueOnStart: (Boolean) -> Unit = {},
    val onSeekBack: (Int) -> Unit = {},
    val onSeekForward: (Int) -> Unit = {},
    val onSleepChime: (Boolean) -> Unit = {},
    val onSpeechCompressor: (Boolean) -> Unit = {},
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val app: AppSettings,
    private val download: DownloadSettings,
    private val playbackSettings: PlaybackSettings,
    private val ui: UiSettings,
    private val cleaner: FinishedDownloadCleaner,
    accounts: AccountStore,
) : ViewModel() {
    /** The signed-in account: the automatic clean-up is its own setting. */
    private val serverId = accounts.account.map { it?.serverId }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val autoDeleteConfirm = MutableStateFlow<AutoDeleteConfirm?>(null)

    private val playback = combine(
        combine(playbackSettings.rewindOnResumeSec, playbackSettings.defaultSpeed, playbackSettings.skipSilence) { r, sp, sk -> Triple(r, sp, sk) },
        playbackSettings.defaultBoostDb,
        playbackSettings.autoResumeOnConnect,
        playbackSettings.continueOnStart,
    ) { (r, sp, sk), boost, auto, cont -> PlaybackPrefs(r, sp, sk, boost, auto, cont) }
        .combine(combine(playbackSettings.seekBackSec, playbackSettings.seekForwardSec, playbackSettings.sleepChime, ::Triple)) { p, (back, forward, chime) ->
            p.copy(seekBackSec = back, seekForwardSec = forward, sleepChime = chime)
        }
        .combine(playbackSettings.speechCompressor) { p, on -> p.copy(speechCompressor = on) }

    val state: StateFlow<SettingsUiState> = combine(
        combine(app.nextVolumeMode, download.wifiOnly, app.cleanupReminder, serverId.flatMapLatest { app.missingVolumesEnabled(it) }, app.audibleRegion) { next, wifi, reminder, missing, region ->
            SettingsUiState(next, wifi, reminder, missing, region)
        },
        app.autoDownload,
        download.downloadOnPlay,
        download.meteredOnPlay,
        playback,
    ) { base, auto, onPlay, metered, pb -> base.copy(autoDownload = auto, downloadOnPlay = onPlay, meteredOnPlay = metered, playback = pb) }
        .combine(ui.appearance) { s, look -> s.copy(appearance = look) }
        .combine(serverId.flatMapLatest { download.autoDeleteFinished(it) }) { s, mode -> s.copy(autoDelete = mode) }
        .combine(autoDeleteConfirm) { s, c -> s.copy(autoDeleteConfirm = c) }
        .combine(serverId) { s, id -> s.copy(signedIn = id != null) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setNextVolume(mode: NextVolumeMode) { viewModelScope.launch { app.setNextVolumeMode(mode) } }
    fun setWifiOnly(on: Boolean) { viewModelScope.launch { download.setWifiOnly(on) } }
    fun setCleanupReminder(on: Boolean) { viewModelScope.launch { app.setCleanupReminder(on) } }
    /** The signed-in account's answer; the region below it stays one for the device. */
    fun setMissingVolumes(on: Boolean) { viewModelScope.launch { serverId.first()?.let { app.setMissingVolumesEnabled(it, on) } } }
    fun setAudibleRegion(code: String) { viewModelScope.launch { app.setAudibleRegion(code) } }
    fun setAutoDownload(mode: AutoDownloadMode) { viewModelScope.launch { app.setAutoDownload(mode) } }
    fun setDownloadOnPlay(on: Boolean) { viewModelScope.launch { download.setDownloadOnPlay(on) } }
    fun setMeteredOnPlay(mode: MeteredDownload) { viewModelScope.launch { download.setMeteredOnPlay(mode) } }
    /**
     * The signed-in account's automatic clean-up. Turning it on while its finished downloads exist asks first
     * ([confirmAutoDelete] / [cancelAutoDelete]); other accounts are never touched.
     */
    fun setAutoDelete(mode: AutoDeleteMode) {
        viewModelScope.launch {
            val sid = serverId.filterNotNull().first()
            if (mode != AutoDeleteMode.NEVER && download.autoDeleteFinished(sid).first() == AutoDeleteMode.NEVER) {
                val preview = cleaner.preview(mode)
                if (preview.count > 0) {
                    autoDeleteConfirm.value = AutoDeleteConfirm(mode, preview.count, preview.bytes, sid)
                    return@launch
                }
            }
            download.setAutoDeleteFinished(sid, mode)
        }
    }

    fun confirmAutoDelete() {
        val c = autoDeleteConfirm.value ?: return
        autoDeleteConfirm.value = null
        viewModelScope.launch { download.setAutoDeleteFinished(c.serverId, c.mode) }
    }

    fun cancelAutoDelete() { autoDeleteConfirm.value = null }

    val appearanceActions = AppearanceActions(
        onTheme = { viewModelScope.launch { ui.setTheme(it) } },
        onPureBlack = { viewModelScope.launch { ui.setPureBlack(it) } },
        onDynamicColor = { viewModelScope.launch { ui.setDynamicColor(it) } },
        onFontScale = { viewModelScope.launch { ui.setFontScale(it) } },
        onDarkTone = { viewModelScope.launch { ui.setDarkTone(it) } },
    )

    val playbackActions = PlaybackPrefsActions(
        onRewind = { viewModelScope.launch { playbackSettings.setRewindOnResumeSec(it) } },
        onDefaultSpeed = { viewModelScope.launch { playbackSettings.setDefaultSpeed(it) } },
        onSkipSilence = { viewModelScope.launch { playbackSettings.setSkipSilence(it) } },
        onDefaultBoost = { viewModelScope.launch { playbackSettings.setDefaultBoostDb(it) } },
        onAutoResume = { viewModelScope.launch { playbackSettings.setAutoResumeOnConnect(it) } },
        onContinueOnStart = { viewModelScope.launch { playbackSettings.setContinueOnStart(it) } },
        onSeekBack = { viewModelScope.launch { playbackSettings.setSeekBackSec(it) } },
        onSeekForward = { viewModelScope.launch { playbackSettings.setSeekForwardSec(it) } },
        onSleepChime = { viewModelScope.launch { playbackSettings.setSleepChime(it) } },
        onSpeechCompressor = { viewModelScope.launch { playbackSettings.setSpeechCompressor(it) } },
    )
}

@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onOpenCleanup: () -> Unit,
    onOpenDownloads: () -> Unit = {},
    onOpenConnection: () -> Unit = {},
    onOpenAdmin: () -> Unit = {},
    onOpenNavigation: () -> Unit = {},
    onOpenStats: () -> Unit = {},
    onOpenLogbook: () -> Unit = {},
    onOpenProfiles: () -> Unit = {},
    onOpenTvSetup: () -> Unit = {},
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    SettingsScreen(state, onBack, onOpenCleanup, viewModel::setNextVolume, viewModel::setWifiOnly, viewModel::setCleanupReminder,
        viewModel::setMissingVolumes, viewModel::setAudibleRegion, viewModel::setAutoDownload,
        onDownloadOnPlay = viewModel::setDownloadOnPlay, onMeteredOnPlay = viewModel::setMeteredOnPlay,
        onAutoDelete = viewModel::setAutoDelete,
        onAutoDeleteConfirm = viewModel::confirmAutoDelete,
        onAutoDeleteCancel = viewModel::cancelAutoDelete,
        playbackActions = viewModel.playbackActions,
        appearanceActions = viewModel.appearanceActions,
        onOpenNavigation = onOpenNavigation,
        librarySection = { LibraryKindsSection() },
        rmabSection = { io.wolftown.lauschig.rmab.RmabSettingsSection() },
        onOpenDownloads = onOpenDownloads,
        storageSection = { DownloadLocationSection() },
        localSection = { io.wolftown.lauschig.local.LocalFoldersSection() },
        onOpenConnection = onOpenConnection,
        onOpenTvSetup = onOpenTvSetup,
        linksSection = { io.wolftown.lauschig.links.LinksSection() },
        adminSection = { io.wolftown.lauschig.admin.AdminSettingsEntry(onOpenAdmin) },
        accountSection = { AccountSection(onOpenProfiles) },
        onOpenStats = onOpenStats,
        onOpenLogbook = onOpenLogbook,
        diagnosticsSection = { io.wolftown.lauschig.diagnostics.DiagnosticsSection() },
    )
}

@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onBack: () -> Unit,
    onOpenCleanup: () -> Unit,
    onNextVolume: (NextVolumeMode) -> Unit,
    onWifiOnly: (Boolean) -> Unit,
    onCleanupReminder: (Boolean) -> Unit,
    onMissingVolumes: (Boolean) -> Unit = {},
    onAudibleRegion: (String) -> Unit = {},
    onAutoDownload: (AutoDownloadMode) -> Unit = {},
    onDownloadOnPlay: (Boolean) -> Unit = {},
    onMeteredOnPlay: (MeteredDownload) -> Unit = {},
    onAutoDelete: (AutoDeleteMode) -> Unit = {},
    onAutoDeleteConfirm: () -> Unit = {},
    onAutoDeleteCancel: () -> Unit = {},
    playbackActions: PlaybackPrefsActions = PlaybackPrefsActions(),
    modifier: Modifier = Modifier,
    appearanceActions: AppearanceActions = AppearanceActions(),
    onOpenNavigation: () -> Unit = {},
    /** Slot for "Libraries": audiobooks or radio plays (needs Hilt). */
    librarySection: @Composable () -> Unit = {},
    /** Slot for the ReadMeABook section (needs Hilt, so the route supplies it). */
    rmabSection: @Composable () -> Unit = {},
    onOpenDownloads: () -> Unit = {},
    /** Slot for "Speicherort" (needs Hilt and the device's volumes). */
    storageSection: @Composable () -> Unit = {},
    /** Slot for the "on this device" folders (needs Hilt and the folder picker). */
    localSection: @Composable () -> Unit = {},
    onOpenConnection: () -> Unit = {},
    /** „Fernseher einrichten“; the row is there only with [SettingsUiState.signedIn]. */
    onOpenTvSetup: () -> Unit = {},
    /** Slot for the links hint (needs the system's link settings). */
    linksSection: @Composable () -> Unit = {},
    /** Slot for "Server-Verwaltung" (admins only; needs Hilt). */
    adminSection: @Composable () -> Unit = {},
    /** Slot for "Konto" with "Abmelden" (needs Hilt); the first section. */
    accountSection: @Composable () -> Unit = {},
    onOpenStats: () -> Unit = {},
    /** „Logbuch“ beside the statistics: the listening log, unfiltered. */
    onOpenLogbook: () -> Unit = {},
    /** Slot for "Diagnose-Log teilen" in "Über" (needs Hilt). */
    diagnosticsSection: @Composable () -> Unit = {},
) {
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).testTag("settingsScreen")) {
        PageHeader(stringResource(R.string.settings_title), onBack)
        accountSection()
        // The account's listening, right under the account.
        ListItem(
            headlineContent = { Text(stringResource(R.string.stats_title)) },
            supportingContent = { Text(stringResource(R.string.stats_settings_hint)) },
            leadingContent = { Icon(Icons.Rounded.BarChart, contentDescription = null) },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenStats).testTag("openStats"),
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.logbook_title)) },
            supportingContent = { Text(stringResource(R.string.logbook_settings_hint)) },
            leadingContent = { Icon(Icons.Rounded.History, contentDescription = null) },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenLogbook).testTag("openLogbook"),
        )
        PlaybackSection(state.playback, playbackActions)
        AppearanceSection(state.appearance, appearanceActions) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.nav_settings_entry)) },
                supportingContent = { Text(stringResource(R.string.nav_settings_entry_hint)) },
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenNavigation).testTag("openNavigation"),
            )
        }

        SettingsSection(R.string.settings_section_series)
        ModeRow(NextVolumeMode.SUGGEST, state.nextVolume, R.string.settings_next_suggest, R.string.settings_next_suggest_hint, onNextVolume)
        ModeRow(NextVolumeMode.PREFETCH, state.nextVolume, R.string.settings_next_prefetch, R.string.settings_next_prefetch_hint, onNextVolume)
        SwitchRow(R.string.settings_missing_volumes, R.string.settings_missing_volumes_hint, state.missingVolumes, onMissingVolumes, Modifier.testTag("missingVolumesSwitch"))
        RegionRow(state.audibleRegion, state.missingVolumes, onAudibleRegion)

        librarySection()

        rmabSection()

        SettingsSection(R.string.settings_section_downloads)
        ListItem(
            headlineContent = { Text(stringResource(R.string.downloads_manage)) },
            supportingContent = { Text(stringResource(R.string.downloads_manage_hint)) },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenDownloads).testTag("openDownloads"),
        )
        storageSection()
        SwitchRow(R.string.settings_wifi_only, R.string.settings_wifi_only_hint, state.wifiOnly, onWifiOnly)
        SwitchRow(R.string.settings_download_on_play, R.string.settings_download_on_play_hint, state.downloadOnPlay, onDownloadOnPlay, Modifier.testTag("downloadOnPlay"))
        MeteredRow(state.meteredOnPlay, state.downloadOnPlay, onMeteredOnPlay)
        AutoDownloadRow(state.autoDownload, onAutoDownload)
        ChoiceRow(
            R.string.settings_auto_delete, R.string.settings_auto_delete_hint, "autoDelete", AutoDeleteMode.entries, state.autoDelete, onAutoDelete,
        ) { autoDeleteLabel(it) }
        state.autoDeleteConfirm?.let { AutoDeleteConfirmDialog(it, onAutoDeleteConfirm, onAutoDeleteCancel) }
        // The automatic clean-up deletes what the reminder would name.
        val autoDeleting = state.autoDelete != AutoDeleteMode.NEVER
        SwitchRow(
            R.string.settings_cleanup_reminder,
            if (autoDeleting) R.string.settings_cleanup_reminder_auto else R.string.settings_cleanup_reminder_hint,
            state.cleanupReminder && !autoDeleting, onCleanupReminder, Modifier.testTag("cleanupReminder"), enabled = !autoDeleting,
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.cleanup_title)) },
            supportingContent = { Text(stringResource(R.string.settings_cleanup_open_hint)) },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenCleanup).testTag("openCleanup"),
        )

        SettingsSection(R.string.settings_section_local)
        localSection()

        SettingsSection(R.string.settings_section_connection)
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_connection_status)) },
            supportingContent = { Text(stringResource(R.string.settings_connection_status_hint)) },
            modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenConnection).testTag("openConnection"),
        )
        if (state.signedIn) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.tvsetup_title)) },
                supportingContent = { Text(stringResource(R.string.tvsetup_entry_hint)) },
                leadingContent = { Icon(Icons.Rounded.Tv, contentDescription = null) },
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenTvSetup).testTag("openTvSetup"),
            )
        }
        linksSection()
        adminSection()

        AboutSection(diagnostics = diagnosticsSection)
    }
}

@Composable
private fun ModeRow(mode: NextVolumeMode, current: NextVolumeMode, title: Int, hint: Int, onSelect: (NextVolumeMode) -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
        leadingContent = { RadioButton(selected = mode == current, onClick = null) },
        modifier = Modifier.fillMaxWidth().selectable(selected = mode == current, role = Role.RadioButton) { onSelect(mode) }.testTag("mode:$mode"),
    )
}

@Composable
internal fun SwitchRow(title: Int, hint: Int, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(hint)) },
        trailingContent = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
        modifier = modifier.fillMaxWidth().toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
    )
}

/** A choice that has no effect right now is dimmed; the hint below it, which says why, stays readable. */
@Composable
private fun choiceColors(enabled: Boolean): ListItemColors {
    if (enabled) return ListItemDefaults.colors()
    val dimmed = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    return ListItemDefaults.colors(headlineColor = dimmed, trailingIconColor = dimmed)
}

/** Region names come from the system locale data; Audible's `uk` is the country code `GB`. */
private fun regionName(code: String): String =
    Locale.Builder().setRegion(if (code == "uk") "GB" else code.uppercase()).build().displayCountry.ifEmpty { code }

@Composable
private fun RegionRow(current: String, enabled: Boolean, onSelect: (String) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_audible_region)) },
            supportingContent = { Text(stringResource(if (enabled) R.string.settings_audible_region_hint else R.string.settings_audible_region_off)) },
            colors = choiceColors(enabled),
            trailingContent = { Text(regionName(current)) },
            modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { open = true }.testTag("audibleRegion"),
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            AudibleRegions.all.sorted().forEach { code ->
                DropdownMenuItem(text = { Text(regionName(code)) }, onClick = { open = false; onSelect(code) }, modifier = Modifier.testTag("region:$code"))
            }
        }
    }
}

@Composable
private fun autoDownloadLabel(mode: AutoDownloadMode): String =
    if (mode == AutoDownloadMode.OFF) stringResource(R.string.settings_auto_download_off)
    else stringResource(R.string.settings_auto_download_newest, mode.count)

@Composable
private fun AutoDownloadRow(current: AutoDownloadMode, onSelect: (AutoDownloadMode) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_auto_download)) },
            supportingContent = { Text(stringResource(R.string.settings_auto_download_hint)) },
            trailingContent = { Text(autoDownloadLabel(current)) },
            modifier = Modifier.fillMaxWidth().clickable { open = true }.testTag("autoDownload"),
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            AutoDownloadMode.entries.forEach { mode ->
                DropdownMenuItem(text = { Text(autoDownloadLabel(mode)) }, onClick = { open = false; onSelect(mode) }, modifier = Modifier.testTag("autoDownload:$mode"))
            }
        }
    }
}

/** "N gehörte Downloads (X MB) werden gelöscht": before the automatic clean-up is switched on. */
@Composable
private fun AutoDeleteConfirmDialog(c: AutoDeleteConfirm, onConfirm: () -> Unit, onCancel: () -> Unit) {
    val size = android.text.format.Formatter.formatShortFileSize(androidx.compose.ui.platform.LocalContext.current, c.bytes).replace(' ', '\u00A0')
    val days = ((c.mode.afterMs ?: 0L) / (24L * 60 * 60 * 1000)).toInt()
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.settings_auto_delete_confirm_title)) },
        text = {
            Column {
                Text(
                    if (days == 0) pluralStringResource(R.plurals.settings_auto_delete_confirm_now, c.count, c.count, size)
                    else pluralStringResource(R.plurals.settings_auto_delete_confirm_later, c.count, c.count, size, days),
                    modifier = Modifier.testTag("autoDeleteConfirmText"),
                )
                Text(stringResource(R.string.settings_auto_delete_confirm_keep), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.testTag("autoDeleteConfirm")) { Text(stringResource(R.string.settings_auto_delete_confirm_ok)) } },
        dismissButton = { TextButton(onClick = onCancel, modifier = Modifier.testTag("autoDeleteCancel")) { Text(stringResource(R.string.settings_auto_delete_confirm_cancel)) } },
    )
}

@Composable
private fun autoDeleteLabel(mode: AutoDeleteMode): String = when (mode) {
    AutoDeleteMode.NEVER -> stringResource(R.string.settings_auto_delete_never)
    AutoDeleteMode.IMMEDIATELY -> stringResource(R.string.settings_auto_delete_immediately)
    AutoDeleteMode.AFTER_3_DAYS -> pluralStringResource(R.plurals.settings_auto_delete_after_days, 3, 3)
    AutoDeleteMode.AFTER_7_DAYS -> pluralStringResource(R.plurals.settings_auto_delete_after_days, 7, 7)
}

@Composable
private fun meteredLabel(mode: MeteredDownload): String = stringResource(
    when (mode) {
        MeteredDownload.ASK -> R.string.settings_metered_ask
        MeteredDownload.ALWAYS -> R.string.settings_metered_always
        MeteredDownload.WIFI -> R.string.settings_metered_wifi
    },
)

@Composable
private fun MeteredRow(current: MeteredDownload, enabled: Boolean, onSelect: (MeteredDownload) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_metered_on_play)) },
            supportingContent = { Text(stringResource(if (enabled) R.string.settings_metered_on_play_hint else R.string.settings_metered_on_play_off)) },
            colors = choiceColors(enabled),
            trailingContent = { Text(meteredLabel(current)) },
            modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { open = true }.testTag("meteredOnPlay"),
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            MeteredDownload.entries.forEach { mode ->
                DropdownMenuItem(text = { Text(meteredLabel(mode)) }, onClick = { open = false; onSelect(mode) }, modifier = Modifier.testTag("meteredOnPlay:$mode"))
            }
        }
    }
}

@Composable
private fun PlaybackSection(p: PlaybackPrefs, a: PlaybackPrefsActions) {
    SettingsSection(R.string.settings_section_playback)
    ChoiceRow(
        R.string.settings_seek_back, R.string.settings_seek_back_hint, "seekBack", PlaybackSettings.SEEK_BACK_CHOICES, p.seekBackSec, a.onSeekBack,
    ) { stringResource(R.string.settings_rewind_sec, it) }
    ChoiceRow(
        R.string.settings_seek_forward, R.string.settings_seek_forward_hint, "seekForward", PlaybackSettings.SEEK_FORWARD_CHOICES, p.seekForwardSec, a.onSeekForward,
    ) { stringResource(R.string.settings_rewind_sec, it) }
    ChoiceRow(
        R.string.settings_rewind, R.string.settings_rewind_hint, "rewind", PlaybackSettings.REWIND_CHOICES, p.rewindSec, a.onRewind,
    ) { if (it == 0) stringResource(R.string.settings_rewind_off) else stringResource(R.string.settings_rewind_sec, it) }
    ChoiceRow(
        R.string.settings_default_speed, R.string.settings_default_speed_hint, "defaultSpeed", PlaybackSettings.SPEED_CHOICES, p.defaultSpeed, a.onDefaultSpeed,
    ) { io.wolftown.lauschig.ui.player.formatSpeed(it) }
    SwitchRow(R.string.audio_compressor, R.string.audio_compressor_hint, p.speechCompressor, a.onSpeechCompressor, Modifier.testTag("settingsCompressor"))
    SwitchRow(R.string.audio_skip_silence, R.string.audio_skip_silence_hint, p.skipSilence, a.onSkipSilence, Modifier.testTag("settingsSkipSilence"))
    ChoiceRow(
        R.string.settings_default_boost, R.string.settings_default_boost_hint, "defaultBoost", PlaybackSettings.BOOST_CHOICES, p.defaultBoostDb, a.onDefaultBoost,
    ) { io.wolftown.lauschig.ui.player.boostLabel(it) }
    SwitchRow(R.string.settings_sleep_chime, R.string.settings_sleep_chime_hint, p.sleepChime, a.onSleepChime, Modifier.testTag("sleepChime"))
    SwitchRow(R.string.settings_auto_resume, R.string.settings_auto_resume_hint, p.autoResume, a.onAutoResume, Modifier.testTag("autoResume"))
    SwitchRow(R.string.settings_continue_on_start, R.string.settings_continue_on_start_hint, p.continueOnStart, a.onContinueOnStart, Modifier.testTag("continueOnStart"))
}

/** A setting with a few values in a dropdown; [label] renders a value. */
@Composable
internal fun <T> ChoiceRow(title: Int, hint: Int, tag: String, choices: List<T>, current: T, onSelect: (T) -> Unit, label: @Composable (T) -> String) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        ListItem(
            headlineContent = { Text(stringResource(title)) },
            supportingContent = { Text(stringResource(hint)) },
            trailingContent = { Text(label(current)) },
            modifier = Modifier.fillMaxWidth().clickable { open = true }.testTag(tag),
        )
        DropdownMenu(open, onDismissRequest = { open = false }) {
            choices.forEach { v ->
                DropdownMenuItem(text = { Text(label(v)) }, onClick = { open = false; onSelect(v) }, modifier = Modifier.testTag("$tag:$v"))
            }
        }
    }
}
