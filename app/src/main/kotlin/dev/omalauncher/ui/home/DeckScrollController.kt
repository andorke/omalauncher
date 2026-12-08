package dev.omalauncher.ui.home

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import dev.omalauncher.ui.home.openui.DeckOpenUiMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal enum class DeckScrollMode {
    PinnedToBottom,
    UserBrowsing,
    ReturningToBottom,
}

internal fun computeRemainingBottomPx(layoutInfo: LazyListLayoutInfo): Int {
    val total = layoutInfo.totalItemsCount
    if (total <= 0) return 0
    val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull() ?: return 0
    if (lastVisible.index < total - 1) return Int.MAX_VALUE
    val contentBottom = lastVisible.offset + lastVisible.size + layoutInfo.afterContentPadding
    return (contentBottom - layoutInfo.viewportEndOffset).coerceAtLeast(0)
}

@Stable
internal class DeckScrollController(
    val listState: LazyListState = LazyListState(),
) {
    var mode by mutableStateOf(DeckScrollMode.PinnedToBottom)
        private set

    var hasUnreadBelow by mutableStateOf(false)
        private set

    var isUserScrolling by mutableStateOf(false)
        private set

    var imeVisualShiftPx: Float = 0f
        private set

    private var activeJumpJob: Job? = null
    private var programmaticScrollDepth: Int = 0

    val isFollowing: Boolean
        get() = mode == DeckScrollMode.PinnedToBottom

    val showJumpButton: Boolean
        get() = mode == DeckScrollMode.UserBrowsing && listState.canScrollForward

    val nestedScrollConnection: NestedScrollConnection =
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) {
                    val consumedY =
                        onUserDragDelta(
                            dyPx = available.y,
                            canScrollForward = listState.canScrollForward,
                            canScrollBackward = listState.canScrollBackward,
                        )
                    if (consumedY > 0f) return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput) {
                    onUserPostScroll(available.y, listState.canScrollForward)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity {
                onScrollSettled(listState.canScrollForward)
                return Velocity.Zero
            }
        }

    fun onUserDragDelta(
        dyPx: Float,
        canScrollForward: Boolean,
        canScrollBackward: Boolean,
    ): Float {
        if (dyPx == 0f) return 0f
        isUserScrolling = true
        if (dyPx > 0f) {
            if (mode != DeckScrollMode.UserBrowsing && (canScrollBackward || canScrollForward || imeVisualShiftPx > 0f)) {
                cancelActiveJump()
                mode = DeckScrollMode.UserBrowsing
            }
            if (imeVisualShiftPx > 0f && !canScrollBackward) {
                val consumed = minOf(dyPx, imeVisualShiftPx)
                imeVisualShiftPx = (imeVisualShiftPx - consumed).coerceAtLeast(0f)
                return consumed
            }
        } else if (dyPx < 0f && !canScrollForward) {
            mode = DeckScrollMode.PinnedToBottom
            hasUnreadBelow = false
        }
        return 0f
    }

    fun onUserPostScroll(
        availableY: Float,
        canScrollForward: Boolean,
    ) {
        if (availableY < 0f && !canScrollForward && mode != DeckScrollMode.PinnedToBottom) {
            mode = DeckScrollMode.PinnedToBottom
            hasUnreadBelow = false
        }
    }

    fun onScrollSettled(canScrollForward: Boolean) {
        isUserScrolling = false
        if (programmaticScrollDepth > 0) return
        if (!canScrollForward && imeVisualShiftPx <= 0f) {
            mode = DeckScrollMode.PinnedToBottom
            hasUnreadBelow = false
        }
    }

    fun onNewTailActivity(canScrollForward: Boolean) {
        if (mode == DeckScrollMode.UserBrowsing && canScrollForward) {
            hasUnreadBelow = true
        }
    }

    fun onUserSubmittedPrompt() {
        cancelActiveJump()
        hasUnreadBelow = false
        mode = DeckScrollMode.PinnedToBottom
    }

    fun computeImeShiftForDraw(overlapPx: Float): Float {
        val next = computeNextImeVisualShiftPx(imeVisualShiftPx, overlapPx, isFollowing)
        imeVisualShiftPx = next
        return next
    }

    fun requestJumpToBottom() {
        hasUnreadBelow = false
        mode = DeckScrollMode.ReturningToBottom
    }

    fun onJumpCompleted(interruptedByUser: Boolean) {
        if (!interruptedByUser && mode == DeckScrollMode.ReturningToBottom) {
            mode = DeckScrollMode.PinnedToBottom
            hasUnreadBelow = false
        }
    }

    suspend fun pinToBottomIfFollowing() {
        if (mode != DeckScrollMode.PinnedToBottom) return
        val layoutInfo = listState.layoutInfo
        val total = layoutInfo.totalItemsCount
        if (total <= 0) return
        val remaining = computeRemainingBottomPx(layoutInfo)
        if (remaining <= 0) return
        programmaticScrollDepth++
        try {
            if (remaining == Int.MAX_VALUE) {
                listState.scrollToItem(total - 1)
                val after = computeRemainingBottomPx(listState.layoutInfo)
                if (after in 1 until Int.MAX_VALUE && mode == DeckScrollMode.PinnedToBottom) {
                    listState.scrollBy(after.toFloat())
                }
            } else {
                listState.scrollBy(remaining.toFloat())
            }
        } catch (e: CancellationException) {
            throw e
        } finally {
            programmaticScrollDepth--
        }
    }

    fun launchJumpToBottom(
        scope: CoroutineScope,
        reducedMotion: Boolean,
    ) {
        cancelActiveJump()
        requestJumpToBottom()
        activeJumpJob =
            scope.launch {
                programmaticScrollDepth++
                var completed = false
                try {
                    val total = listState.layoutInfo.totalItemsCount
                    if (total > 0) {
                        val lastIdx = total - 1
                        val lastVisibleIdx = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                        if (reducedMotion) {
                            listState.scrollToItem(lastIdx)
                            val rem = computeRemainingBottomPx(listState.layoutInfo)
                            if (rem in 1 until Int.MAX_VALUE) listState.scrollBy(rem.toFloat())
                        } else {
                            if (lastIdx - lastVisibleIdx > 4) {
                                listState.scrollToItem((lastIdx - 3).coerceAtLeast(0))
                            }
                            val remBefore = computeRemainingBottomPx(listState.layoutInfo)
                            if (remBefore == Int.MAX_VALUE) {
                                listState.animateScrollToItem(lastIdx)
                            }
                            val remAfter = computeRemainingBottomPx(listState.layoutInfo)
                            if (remAfter in 1 until Int.MAX_VALUE) {
                                listState.animateScrollBy(remAfter.toFloat(), DeckOpenUiMotion.spatialStandard(false))
                            }
                        }
                    }
                    completed = true
                } finally {
                    programmaticScrollDepth--
                    onJumpCompleted(interruptedByUser = !completed)
                }
            }
    }

    private fun cancelActiveJump() {
        activeJumpJob?.cancel()
        activeJumpJob = null
    }
}
