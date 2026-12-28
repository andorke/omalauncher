package dev.omalauncher.ui.home

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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
    if (layoutInfo.reverseLayout) {
        val firstVisible = layoutInfo.visibleItemsInfo.firstOrNull() ?: return 0
        if (firstVisible.index > 0) return Int.MAX_VALUE
        return (-firstVisible.offset).coerceAtLeast(0)
    }
    val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull() ?: return 0
    if (lastVisible.index < total - 1) return Int.MAX_VALUE
    val contentBottom = lastVisible.offset + lastVisible.size + layoutInfo.afterContentPadding
    return (contentBottom - layoutInfo.viewportEndOffset).coerceAtLeast(0)
}

@Stable
internal class DeckScrollController(
    val listState: LazyListState = LazyListState(),
    val reverseLayout: Boolean = true,
) {
    var mode by mutableStateOf(DeckScrollMode.PinnedToBottom)
        private set

    var hasUnreadBelow by mutableStateOf(false)
        private set

    var isUserScrolling by mutableStateOf(false)
        private set

    var imeVisualShiftPx: Float = 0f
        private set

    var imeShiftRevision by mutableIntStateOf(0)
        private set

    private var activeJumpJob: Job? = null
    private var programmaticScrollDepth: Int = 0

    val isFollowing: Boolean
        get() = mode == DeckScrollMode.PinnedToBottom

    val canScrollTowardBottom: Boolean
        get() = if (reverseLayout) listState.canScrollBackward else listState.canScrollForward

    val canScrollTowardTop: Boolean
        get() = if (reverseLayout) listState.canScrollForward else listState.canScrollBackward

    val isAwayFromBottomAnchor: Boolean
        get() =
            if (reverseLayout) {
                listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0
            } else {
                listState.canScrollForward
            }

    val showJumpButton: Boolean
        get() = mode == DeckScrollMode.UserBrowsing && canScrollTowardBottom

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
                            canScrollForward = canScrollTowardBottom,
                            canScrollBackward = canScrollTowardTop,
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
                    onUserPostScroll(available.y, canScrollTowardBottom)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(
                consumed: Velocity,
                available: Velocity,
            ): Velocity {
                onScrollSettled(canScrollTowardBottom)
                return Velocity.Zero
            }
        }

    fun onUserDragDelta(
        dyPx: Float,
        canScrollForward: Boolean,
        canScrollBackward: Boolean,
    ): Float {
        if (dyPx == 0f) return 0f
        resizingPlan = null
        isUserScrolling = true
        if (dyPx > 0f) {
            if (mode != DeckScrollMode.UserBrowsing && (canScrollBackward || canScrollForward || imeVisualShiftPx > 0f)) {
                cancelActiveJump()
                mode = DeckScrollMode.UserBrowsing
            }
            if (imeVisualShiftPx > 0f && !canScrollBackward) {
                val consumed = minOf(dyPx, imeVisualShiftPx)
                imeVisualShiftPx = (imeVisualShiftPx - consumed).coerceAtLeast(0f)
                imeShiftRevision++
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

    private class PlanResize(val key: Any, height: Int) {
        var measured by mutableIntStateOf(height)
    }

    private var resizingPlan by mutableStateOf<PlanResize?>(null)

    fun beginPlanResize(key: Any) {
        browseResult()
        if (!reverseLayout || listState.isScrollInProgress) return
        val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        resizingPlan = PlanResize(key, row.size)
    }

    @Composable
    fun planResizeModifier(key: Any): Modifier {
        val resize = resizingPlan?.takeIf { it.key == key } ?: return Modifier
        val height = resize.measured
        SideEffect {
            if (resizingPlan !== resize || listState.isScrollInProgress) return@SideEffect
            val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return@SideEffect
            if (height != row.size) listState.requestScrollToItem(row.index, height - row.size - row.offset)
        }
        return Modifier.clipToBounds().layout { measurable, constraints ->
            val card = measurable.measure(constraints)
            resize.measured = card.height
            layout(card.width, height) { card.place(0, 0) }
        }
    }

    fun browseResult() {
        resizingPlan = null
        cancelActiveJump()
        mode = DeckScrollMode.UserBrowsing
    }

    fun onUserSubmittedPrompt() {
        resizingPlan = null
        cancelActiveJump()
        hasUnreadBelow = false
        mode = DeckScrollMode.PinnedToBottom
        imeShiftRevision++
    }

    fun keepReadingPosition(height: Int) {
        Snapshot.withoutReadObservation {
            val info = listState.layoutInfo
            val previous = info.viewportSize.height
            if (mode == DeckScrollMode.UserBrowsing && reverseLayout && !listState.isScrollInProgress &&
                previous > 0 && height > 0 && previous != height && info.totalItemsCount > 0
            ) {
                listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset + previous - height)
            }
        }
    }

    fun computeImeShiftForDraw(overlapPx: Float): Float {
        val next = computeNextImeVisualShiftPx(imeVisualShiftPx, overlapPx, isFollowing)
        imeVisualShiftPx = next
        return next
    }

    fun requestJumpToBottom() {
        resizingPlan = null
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
        if (reverseLayout) {
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) return
            programmaticScrollDepth++
            try {
                listState.scrollToItem(0, 0)
            } catch (e: CancellationException) {
                throw e
            } finally {
                programmaticScrollDepth--
            }
            return
        }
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
                    if (reverseLayout) {
                        if (reducedMotion) {
                            listState.scrollToItem(0, 0)
                        } else {
                            if (listState.firstVisibleItemIndex > 4) {
                                listState.scrollToItem(3, 0)
                            }
                            listState.animateScrollToItem(0, 0)
                        }
                    } else {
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
