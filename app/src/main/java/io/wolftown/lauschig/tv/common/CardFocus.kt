package io.wolftown.lauschig.tv.common

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** Which card of a row or grid had the focus: by its key, else by its place. [target] is the card to come back to. */
internal class CardFocus(val target: Int, private val requester: FocusRequester, private val memory: Memory) {
    /** For the list itself: entering it leads to the remembered card, not to the one nearest on screen. */
    fun list(): Modifier = Modifier
        .onFocusChanged { memory.holdsFocus = it.hasFocus }
        .focusProperties { onEnter = { requester.requestFocus(FocusDirection.Enter) } }

    /** For the card at [index]. */
    fun card(index: Int, key: String): Modifier = Modifier
        .then(if (index == target) Modifier.focusRequester(requester) else Modifier)
        .onFocusChanged {
            if (it.isFocused) {
                memory.key = key
                memory.index = index
            }
        }

    class Memory(key: MutableState<String?>, index: MutableIntState) {
        var key by key
        var index by index
        var holdsFocus by mutableStateOf(false)
        val lostFocus = Flag()
    }
}

/**
 * The focus memory of the cards with [keys], shared by [TvCardRow] and [TvCardGrid]. The remembered card is kept composed
 * ([bringIntoReach]) when the list appears and when its cards change, as a lazy list has only the cards on screen, and a focus
 * request to any other goes nowhere. When that card goes while it has the focus, the focus moves to the card now at its place,
 * or the last one, and does not get lost.
 */
@Composable
internal fun rememberCardFocus(keys: List<String>, requester: FocusRequester, bringIntoReach: suspend (index: Int) -> Unit): CardFocus {
    val rememberedKey = rememberSaveable { mutableStateOf<String?>(null) }
    val rememberedIndex = rememberSaveable { mutableIntStateOf(0) }
    val memory = remember { CardFocus.Memory(rememberedKey, rememberedIndex) }
    // Once per list, not per move: every move of the focus recomposes the list (the remembered card is state).
    val indexOfKey = remember(keys) { HashMap<String, Int>(keys.size * 2).apply { keys.forEachIndexed { i, k -> put(k, i) } } }
    val target = memory.key?.let { indexOfKey[it] } ?: memory.index.coerceIn(0, (keys.size - 1).coerceAtLeast(0))
    // Decided while composing the new cards, before the old card leaves: after that the focus is already gone.
    if (memory.holdsFocus && memory.key != null && memory.key !in indexOfKey) memory.lostFocus.set = true
    LaunchedEffect(keys) {
        if (keys.isEmpty()) return@LaunchedEffect
        // A lazy list drops the card that went, and moves the others, when it lays itself out: look after that.
        withFrameNanos { }
        bringIntoReach(target)
        // Taken off only once the focus has arrived: cards that change on the way start this over.
        if (memory.lostFocus.set) requester.requestFocusWhenPlaced()
        memory.lostFocus.set = false
    }
    return CardFocus(target, requester, memory)
}

/**
 * Asks for the focus, also for an element a lazy list composes only when it lays itself out: then it waits a few frames for
 * it. False if it never came.
 */
internal suspend fun FocusRequester.requestFocusWhenPlaced(): Boolean {
    repeat(PLACEMENT_FRAMES) {
        if (requestFocus(FocusDirection.Enter)) return true
        withFrameNanos { }
    }
    return requestFocus(FocusDirection.Enter)
}

private const val PLACEMENT_FRAMES = 5

/** Rolls to the item at [index] if it is not on screen, so that a focus request can reach it. */
internal suspend fun LazyListState.bringIntoReach(index: Int) {
    val info = layoutInfo
    if (info.visibleItemsInfo.none { it.index == index && it.offset < info.viewportEndOffset && it.offset + it.size > info.viewportStartOffset }) {
        scrollToItem(index)
        withFrameNanos { }
    }
}

/** As for a row, in a vertical grid. */
internal suspend fun LazyGridState.bringIntoReach(index: Int) {
    val info = layoutInfo
    if (info.visibleItemsInfo.none { it.index == index && it.offset.y < info.viewportEndOffset && it.offset.y + it.size.height > info.viewportStartOffset }) {
        scrollToItem(index)
        withFrameNanos { }
    }
}
