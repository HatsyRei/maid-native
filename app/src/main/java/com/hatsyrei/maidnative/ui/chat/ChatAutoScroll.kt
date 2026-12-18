package com.hatsyrei.maidnative.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hatsyrei.maidnative.R
import com.hatsyrei.maidnative.domain.tree.MessageNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Room kept below a sent message for the reply's first lines; a taller message anchors the reply instead. */
private val REPLY_ROOM = 96.dp

/**
 * The message the user just added to the end of the thread: a send, or a
 * compaction card. Regenerating, revising and switching branches replace
 * nodes rather than extend the thread, so they leave the scroll alone.
 */
internal fun sentMessage(before: List<MessageNode>, after: List<MessageNode>): MessageNode? {
    val tail = before.lastOrNull() ?: return null
    // A thread is a path, so the same tail means everything above it is unchanged.
    if (after.size <= before.size || after[before.size - 1].id != tail.id) return null
    return after[before.size].takeIf { it.role == "user" }
}

/**
 * Scrolls a message the user just sent near the top of the list once, so the
 * reply grows into the space below it rather than the view following the
 * stream. A touch cancels the scroll, since user input outranks it.
 */
@Composable
internal fun AnchorSentMessages(
    listState: LazyListState,
    root: String?,
    conversation: List<MessageNode>,
    enabled: Boolean,
) {
    val current by rememberUpdatedState(conversation)
    val active by rememberUpdatedState(enabled)
    val roomPx = with(LocalDensity.current) { REPLY_ROOM.roundToPx() }
    LaunchedEffect(listState, root, roomPx) {
        var before = current
        snapshotFlow { current }.collect { after ->
            val sent = if (active) sentMessage(before, after) else null
            before = after
            // Launched apart so the reply landing mid-scroll doesn't cancel it.
            // + 1: the system prompt card is the list's first item.
            if (sent != null) launch { listState.anchor(after.indexOf(sent) + 1, roomPx) }
        }
    }
}

private suspend fun LazyListState.anchor(index: Int, replyRoomPx: Int) {
    // The new rows are composed but not yet measured.
    withFrameNanos { }
    fun tall(): Boolean? {
        val info = layoutInfo
        val shown = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
        return info.visibleItemsInfo.firstOrNull { it.index == index }?.let { it.size > shown - replyRoomPx }
    }
    when (tall()) {
        true -> glideTo(index + 1)
        false -> glideTo(index)
        // Off-screen, so its height is known only once it has been scrolled to.
        null -> {
            glideTo(index)
            if (tall() == true) glideTo(index + 1)
        }
    }
}

/**
 * Scrolls [index] to the top with an eased stop. `animateScrollToItem` ends a
 * long scroll at full speed; here an off-screen target is jumped to within a
 * viewport, and only that last stretch is animated, decelerating into place.
 */
private suspend fun LazyListState.glideTo(index: Int) {
    val shown = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    val distance = if (shown != null) {
        shown.offset.toFloat()
    } else {
        val lead = layoutInfo.viewportSize.height.toFloat()
        val forward = index > firstVisibleItemIndex
        // Lands where the list can take the item (the end may stop it short),
        // then backs off; the glide retraces exactly what was backed off.
        scrollToItem(index)
        -scrollBy(if (forward) -lead else lead)
    }
    if (distance != 0f) animateScrollBy(distance, tween(GLIDE_MS, easing = EaseOutCubic))
}

private const val GLIDE_MS = 500

/** As the scroll thumb's: the button fades this long after the list comes to rest. */
private const val IDLE_TIMEOUT_MS = 1200L
private const val FADE_OUT_MS = 300

/**
 * Shown while the newest message is entirely below the viewport, and only
 * briefly, as the scroll thumb is: it wakes on scrolling and on [wakeKey]
 * changing (a send, a reply finishing), then fades once the reader pauses.
 * Scrolls to the newest message's top.
 */
@Composable
internal fun JumpToLatestButton(
    listState: LazyListState,
    latestIndex: Int,
    wakeKey: Any?,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val below by remember(listState, latestIndex) {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            latestIndex > 0 && last != null && last.index < latestIndex
        }
    }
    var awake by remember { mutableStateOf(false) }
    LaunchedEffect(listState, wakeKey) {
        // Position as well as the flag: dragging the thumb scrolls without a scroll in progress.
        snapshotFlow {
            Triple(listState.isScrollInProgress, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }.collectLatest { (scrolling) ->
            awake = true
            if (!scrolling) {
                delay(IDLE_TIMEOUT_MS)
                awake = false
            }
        }
    }
    AnimatedVisibility(
        visible = below && awake,
        modifier = modifier,
        enter = fadeIn(),
        exit = fadeOut(tween(FADE_OUT_MS)),
    ) {
        // White like the scan button: a call to action that stands out from any theme.
        FilledIconButton(
            onClick = { scope.launch { listState.glideTo(latestIndex) } },
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = Color.White,
                contentColor = Color.Black,
            ),
            modifier = Modifier.shadow(3.dp, CircleShape),
        ) {
            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.chat_jump_to_latest))
        }
    }
}
