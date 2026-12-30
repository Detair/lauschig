package io.wolftown.lauschig.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.wolftown.lauschig.R
import io.wolftown.lauschig.playback.SleepMode
import io.wolftown.lauschig.playback.SleepTimerMachine
import io.wolftown.lauschig.playback.SleepTimerUi
import io.wolftown.lauschig.settings.PlaybackSettings
import io.wolftown.lauschig.ui.common.ScrollingSheet
import io.wolftown.lauschig.ui.detail.formatClock
import io.wolftown.lauschig.ui.theme.Spacing

/** Countdown, rounded up so it never shows 00:00 while still playing. */
fun formatCountdown(ms: Long): String = formatClock(((ms.coerceAtLeast(0) + 999) / 1000).toDouble())

@Composable
fun sleepDescription(sleep: SleepTimerUi): String = stringResource(
    if (sleep.mode == SleepMode.EndOfChapter) R.string.player_sleep_chapter_active else R.string.player_sleep_active,
    formatCountdown(sleep.remainingMs),
)

@Composable
fun boostLabel(db: Int): String = if (db <= 0) stringResource(R.string.audio_boost_off) else stringResource(R.string.audio_boost_db, db)

/** The Klang tile's value: the boost if one applies, else the night compressor, else skipping silence, else "off". */
@Composable
fun soundValue(state: ComfortUiState): String {
    val boost = state.titleBoostDb ?: state.defaultBoostDb
    return when {
        boost > 0 -> boostLabel(boost)
        state.compressor -> stringResource(R.string.player_tile_night)
        state.skipSilence -> stringResource(R.string.player_tile_no_silence)
        else -> stringResource(R.string.player_tile_off)
    }
}

/** Everything the Klang tile has on, for TalkBack ("Klang: +3 dB, Sprachfokus & Nacht-Kompression"). */
@Composable
fun soundDescription(state: ComfortUiState): String {
    val boost = state.titleBoostDb ?: state.defaultBoostDb
    val parts = listOfNotNull(
        boostLabel(boost).takeIf { boost > 0 },
        stringResource(R.string.audio_compressor).takeIf { state.compressor },
        stringResource(R.string.audio_skip_silence).takeIf { state.skipSilence },
    )
    return stringResource(R.string.player_sound_description, parts.joinToString(", ").ifEmpty { stringResource(R.string.player_tile_off) })
}

/** The Sleep and Klang tiles of the full player, with their sheets. The Sleep tile shows the time left, warmly lit. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RowScope.ComfortButtons(
    state: ComfortUiState,
    onStartSleep: (SleepMode) -> Unit,
    onCancelSleep: () -> Unit,
    onSkipSilence: (Boolean) -> Unit,
    onBoost: (Int?) -> Unit,
    onSleepChime: (Boolean) -> Unit = {},
    onCompressor: (Boolean) -> Unit = {},
) {
    var showSleep by rememberSaveable { mutableStateOf(false) }
    var showAudio by rememberSaveable { mutableStateOf(false) }
    val sleep = state.sleep
    val sleepLabel = if (sleep != null) sleepDescription(sleep) else stringResource(R.string.player_sleep_off_description)
    PlayerTile(
        Icons.Rounded.Bedtime,
        stringResource(R.string.player_tile_sleep),
        if (sleep != null) formatCountdown(sleep.remainingMs) else stringResource(R.string.player_tile_off),
        onClick = { showSleep = true },
        active = sleep != null,
        warm = true,
        modifier = Modifier.testTag("sleepButton").semantics { contentDescription = sleepLabel },
    )
    val boost = state.titleBoostDb ?: state.defaultBoostDb
    val soundLabel = soundDescription(state)
    PlayerTile(
        Icons.Rounded.GraphicEq,
        stringResource(R.string.player_tile_sound),
        soundValue(state),
        onClick = { showAudio = true },
        active = state.skipSilence || state.compressor || boost > 0,
        modifier = Modifier.testTag("audioButton").semantics { contentDescription = soundLabel },
    )
    if (showSleep) {
        ScrollingSheet(stringResource(R.string.player_sleep_timer), onDismiss = { showSleep = false }, contentPadding = Spacing.l, fullHeight = true) {
            SleepSheet(
                state.sleep, state.sleepChime, onStart = { onStartSleep(it); showSleep = false }, onCancel = { onCancelSleep(); showSleep = false },
                onChime = onSleepChime,
            )
        }
    }
    if (showAudio) {
        ScrollingSheet(stringResource(R.string.player_tile_sound), onDismiss = { showAudio = false }) { AudioSheet(state, onSkipSilence, onBoost, onCompressor) }
    }
}

/** "Shake to extend" while the sleep timer is in its last minute. */
@Composable
fun ShakeHint(state: ComfortUiState, modifier: Modifier = Modifier) {
    if (state.sleep?.shakeToExtend != true) return
    Text(
        stringResource(R.string.sleep_shake_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier.fillMaxWidth().padding(top = 8.dp).testTag("shakeHint"),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun SleepSheet(sleep: SleepTimerUi?, chime: Boolean, onStart: (SleepMode) -> Unit, onCancel: () -> Unit, onChime: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("sleepSheet")) {
        if (sleep != null) {
            Text(sleepDescription(sleep), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 8.dp))
        }
        Text(
            stringResource(R.string.sleep_sheet_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        val rows = SleepTimerMachine.DURATIONS_MIN.chunked(SLEEP_COLUMNS)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tileWidth = (maxWidth - Spacing.tileGap * (SLEEP_COLUMNS - 1)) / SLEEP_COLUMNS
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.tileGap)) {
                rows.forEachIndexed { i, row ->
                    // As high as the highest tile of the row, also with large text.
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Spacing.tileGap)) {
                        row.forEach { min ->
                            SleepTile(
                                selected = (sleep?.mode as? SleepMode.Minutes)?.minutes == min,
                                description = stringResource(R.string.sleep_minutes, min),
                                onClick = { onStart(SleepMode.Minutes(min)) },
                                modifier = Modifier.width(tileWidth).testTag("sleep:$min"),
                            ) {
                                Text(min.toString(), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, maxLines = 1)
                                Text(stringResource(R.string.sleep_minutes_unit), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            }
                        }
                        // The end of the chapter takes what the minutes leave of the last row.
                        if (i == rows.lastIndex) {
                            val label = stringResource(R.string.sleep_end_of_chapter)
                            SleepTile(
                                selected = sleep?.mode == SleepMode.EndOfChapter,
                                description = label,
                                onClick = { onStart(SleepMode.EndOfChapter) },
                                modifier = Modifier.weight(1f).testTag("sleep:chapter"),
                            ) { Text(label, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center) }
                        }
                    }
                }
            }
        }
        if (sleep != null) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().padding(top = Spacing.l).heightIn(min = 56.dp).testTag("sleepCancel")) {
                Text(stringResource(R.string.sleep_cancel), style = MaterialTheme.typography.titleMedium)
            }
        }
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_sleep_chime)) },
            supportingContent = { Text(stringResource(R.string.settings_sleep_chime_hint)) },
            trailingContent = { Switch(checked = chime, onCheckedChange = null) },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(value = chime, role = Role.Switch, onValueChange = onChime)
                .testTag("sleepChimeSwitch"),
        )
    }
}

/** Minutes per row of the sleep sheet. */
private const val SLEEP_COLUMNS = 3

/** Large enough to tell apart and to hit half asleep, in the dark. */
internal val SleepTileHeight = 88.dp

/** One choice of the sleep sheet: a large tile, filled in the accent colour while its timer runs. TalkBack reads [description]. */
@Composable
private fun SleepTile(selected: Boolean, description: String, onClick: () -> Unit, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.fillMaxHeight().heightIn(min = SleepTileHeight),
        shape = MaterialTheme.shapes.large,
        color = if (selected) scheme.primary else scheme.surfaceContainerHighest,
        contentColor = if (selected) scheme.onPrimary else scheme.onSurface,
    ) {
        Column(
            Modifier.padding(Spacing.s).clearAndSetSemantics { contentDescription = description },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            content = content,
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AudioSheet(state: ComfortUiState, onSkipSilence: (Boolean) -> Unit, onBoost: (Int?) -> Unit, onCompressor: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().testTag("audioSheet")) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.audio_compressor)) },
            supportingContent = { Text(stringResource(R.string.audio_compressor_hint)) },
            trailingContent = { Switch(checked = state.compressor, onCheckedChange = null) },
            modifier = Modifier.fillMaxWidth().toggleable(value = state.compressor, role = Role.Switch, onValueChange = onCompressor)
                .testTag("compressor"),
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.audio_skip_silence)) },
            supportingContent = { Text(stringResource(R.string.audio_skip_silence_hint)) },
            trailingContent = { Switch(checked = state.skipSilence, onCheckedChange = null) },
            modifier = Modifier.fillMaxWidth().toggleable(value = state.skipSilence, role = Role.Switch, onValueChange = onSkipSilence)
                .testTag("skipSilence"),
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.audio_boost)) },
            supportingContent = { Text(stringResource(R.string.audio_boost_hint)) },
        )
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = state.titleBoostDb == null,
                onClick = { onBoost(null) },
                label = { Text(stringResource(R.string.audio_boost_default, boostLabel(state.defaultBoostDb))) },
                modifier = Modifier.testTag("boost:default"),
            )
            PlaybackSettings.BOOST_CHOICES.forEach { db ->
                FilterChip(
                    selected = state.titleBoostDb == db,
                    onClick = { onBoost(db) },
                    label = { Text(boostLabel(db)) },
                    modifier = Modifier.testTag("boost:$db"),
                )
            }
        }
    }
}
