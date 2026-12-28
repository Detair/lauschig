package io.wolftown.lauschig.tv.common

import kotlin.math.roundToInt
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.wolftown.lauschig.R
import io.wolftown.lauschig.tv.TvDimens
import io.wolftown.lauschig.tv.nav.LocalRailHasFocus
import io.wolftown.lauschig.ui.common.AnnouncedLine
import io.wolftown.lauschig.ui.common.CoverArt
import io.wolftown.lauschig.ui.common.ItemSummary
import io.wolftown.lauschig.ui.common.LocalServerBaseUrl
import io.wolftown.lauschig.ui.common.coverModel
import io.wolftown.lauschig.ui.discover.SeriesTile

/** A card's tag is this plus its key ([ItemSummary.key], or the series name). */
internal const val TAG_CARD = "tvCard:"
internal const val TAG_MESSAGE = "tvMessage"
internal const val TAG_FINISHED = "tvCardFinished"
internal const val TAG_MESSAGE_ACTION = "tvMessageAction"
internal const val TAG_MESSAGE_NOTICE = "tvMessageNotice"
internal const val TAG_CARD_PROGRESS = "tvCardProgress"

private val CardShape = RoundedCornerShape(12.dp)

/** A title as a card: cover, title, author and, while it is being heard, how far. Focused, it grows and gets a frame. */
@Composable
fun TvCoverCard(item: ItemSummary, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TvCard(
        title = item.title,
        subtitle = item.author,
        cover = coverModel(LocalServerBaseUrl.current, item.id, item.coverPath, item.coverVersion),
        progress = item.progress.takeIf { !item.isFinished && it > 0f },
        onClick = onClick,
        modifier = modifier.testTag(TAG_CARD + item.key),
        finished = item.isFinished,
    )
}

/**
 * A name from the catalog as a card (a series, author or narrator of a search): the cover of one of its titles, the name
 * and [subtitle] (how many). [tag] follows [TAG_CARD].
 */
@Composable
internal fun TvFacetCard(name: String, subtitle: String, coverItemId: String?, tag: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TvCard(
        title = name,
        subtitle = subtitle,
        cover = coverItemId?.let { coverModel(LocalServerBaseUrl.current, it, null, 0L) },
        progress = null,
        onClick = onClick,
        modifier = modifier.testTag(TAG_CARD + tag),
    )
}

/** A series as a card: the cover of one of its titles, its name and how many volumes there are. */
@Composable
internal fun TvSeriesCard(tile: SeriesTile, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TvCard(
        title = tile.name,
        subtitle = pluralStringResource(R.plurals.discover_volumes, tile.count, tile.count),
        cover = tile.cover?.let { coverModel(LocalServerBaseUrl.current, it.id, it.coverPath, it.coverVersion) },
        progress = null,
        onClick = onClick,
        modifier = modifier.testTag(TAG_CARD + tile.name),
    )
}

@Composable
private fun TvCard(title: String, subtitle: String?, cover: Any?, progress: Float?, onClick: () -> Unit, modifier: Modifier, finished: Boolean = false) {
    val heard = if (finished) stringResource(R.string.library_tab_finished) else null
    Card(
        onClick = onClick,
        modifier = modifier.width(TvDimens.cardWidth),
        shape = CardDefaults.shape(CardShape),
        colors = CardDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurface,
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedContentColor = MaterialTheme.colorScheme.onSurface,
        ),
        // Seen from the sofa: the card grows, and a light frame marks it even on a light cover.
        scale = CardDefaults.scale(focusedScale = 1.1f),
        border = CardDefaults.border(focusedBorder = Border(BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface), shape = CardShape)),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            // The title is said below; the cover's initials would only repeat it.
            CoverArt(cover, title, Modifier.fillMaxSize().clearAndSetSemantics {}, shape = RectangleShape)
            progress?.let { p ->
                val heard = stringResource(R.string.tv_card_progress, (p.coerceIn(0f, 1f) * 100).roundToInt())
                Box(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f))
                        .semantics { contentDescription = heard }
                        .testTag(TAG_CARD_PROGRESS),
                ) {
                    Box(Modifier.fillMaxWidth(p.coerceIn(0f, 1f)).height(4.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
            // Heard titles are marked (TV spec: a series shows which volumes are done).
            heard?.let { label ->
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = label,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape).testTag(TAG_FINISHED),
                )
            }
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            // Two lines always: the cards of a row are then all the same height.
            Text(title, style = MaterialTheme.typography.titleSmall, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * A row of cards that remembers which one had the focus ([rememberCardFocus]): coming back into the row (from above, below or
 * another page) lands on it. [focusRequester] reaches the remembered card.
 */
@Composable
internal fun <T> TvCardRow(
    title: String,
    items: List<T>,
    key: (T) -> String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester = remember { FocusRequester() },
    card: @Composable (item: T, modifier: Modifier) -> Unit,
) {
    val keys = remember(items) { items.map(key) }
    val listState = rememberLazyListState()
    val focus = rememberCardFocus(keys, focusRequester, listState::bringIntoReach)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        LazyRow(
            focus.list(),
            state = listState,
            // Room for a focused card to grow without being cut off.
            contentPadding = PaddingValues(vertical = 12.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(TvDimens.gap),
        ) {
            itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
                card(item, focus.card(index, keys[index]))
            }
        }
    }
}

/**
 * A page's message: loading, empty, offline, or a page still to come. It takes the focus when it appears (unless the rail has
 * it), so a page with only a message has one thing in focus too: the [action], or else the text. [notice] says below the action
 * what became of it.
 */
@Composable
fun TvMessage(text: String, action: String? = null, notice: String? = null, hint: String? = null, onAction: (() -> Unit)? = null) {
    val focus = remember { FocusRequester() }
    val railHasFocus = LocalRailHasFocus.current
    LaunchedEffect(Unit) { if (!railHasFocus()) focus.requestFocus() }
    val withAction = action != null && onAction != null
    Column(
        Modifier.fillMaxSize().padding(horizontal = TvDimens.overscanHorizontal, vertical = TvDimens.overscanVertical),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .then(if (withAction) Modifier else Modifier.focusRequester(focus).focusable())
                .testTag(TAG_MESSAGE),
        )
        hint?.let {
            Text(
                it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 640.dp),
            )
        }
        if (action != null && onAction != null) {
            Button(onClick = onAction, modifier = Modifier.focusRequester(focus).testTag(TAG_MESSAGE_ACTION)) { Text(action) }
            AnnouncedLine(
                notice, tag = TAG_MESSAGE_NOTICE, modifier = Modifier.widthIn(min = 1.dp).width(IntrinsicSize.Max),
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
