package io.github.catlinux.keynexa.ui.reorder

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** The shadow the dragged row casts, [DRAG_SHADOW] dp. */
private val DRAG_SHADOW = 8.dp

/** A copy of the list with the element at [from] moved to [to]; out-of-range indices leave the list untouched. */
fun <T> List<T>.moved(
    from: Int,
    to: Int,
): List<T> {
    if (from !in indices || to !in indices) return this
    if (from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** The laid-out span of one row: [offset] is its top in pixels and [size] its height. */
data class ItemBounds(
    val index: Int,
    val offset: Int,
    val size: Int,
)

/**
 * The index of the row of [others] whose half-open span [offset, offset + size) holds the dragged row's centre once
 * displaced by [draggedOffset], or null when it falls between rows. Pure, so the hit test is unit-tested without
 * Compose.
 */
fun reorderTarget(
    dragged: ItemBounds,
    draggedOffset: Float,
    others: List<ItemBounds>,
): Int? {
    val center = dragged.offset + draggedOffset + dragged.size / 2f
    return others.firstOrNull { row -> center >= row.offset && center < row.offset + row.size }?.index
}

/**
 * The drag of one row over a [LazyListState]. The screen keeps the list itself: it applies [onMove] to its local copy
 * on every swap and persists the order when the drag [end]s.
 *
 * [draggedKey] and [draggedOffset] are observable so the row and its container recompose while it moves.
 */
@Stable
class ReorderState(
    private val listState: LazyListState,
    private val onMove: (from: Int, to: Int) -> Unit,
) {
    var draggedKey: Any? by mutableStateOf(null)
        private set

    var draggedOffset: Float by mutableFloatStateOf(0f)
        private set

    /** Begins the drag of the row identified by [key]. */
    fun start(key: Any) {
        draggedKey = key
        draggedOffset = 0f
    }

    /** Moves the dragged row by [deltaY] pixels, swapping it with the row under its centre when there is one. */
    fun drag(deltaY: Float) {
        val key = draggedKey ?: return
        draggedOffset += deltaY

        val info = listState.layoutInfo
        val dragged = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        val others = info.visibleItemsInfo.filter { it.key != key }
        val target =
            reorderTarget(
                dragged = ItemBounds(dragged.index, dragged.offset, dragged.size),
                draggedOffset = draggedOffset,
                others = others.map { ItemBounds(it.index, it.offset, it.size) },
            )
        var laidOutAt = dragged.offset
        if (target != null) {
            val destination = others.first { it.index == target }
            // A lazy list keeps its first visible row in place by key; moving a row into or out of that slot would
            // scroll the list by a row, so the current position is pinned to the index before the move.
            if (dragged.index == listState.firstVisibleItemIndex || target == listState.firstVisibleItemIndex) {
                listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            }
            onMove(dragged.index, target)
            // The row will be laid out where the destination was, so shift the translation by the same amount.
            draggedOffset += dragged.offset - destination.offset
            laidOutAt = destination.offset
        }
        scrollIfOverhanging(laidOutAt, dragged.size, deltaY)
    }

    /** Ends the drag, whether it was dropped or cancelled. */
    fun end() {
        draggedKey = null
        draggedOffset = 0f
    }

    private fun scrollIfOverhanging(
        laidOutAt: Int,
        size: Int,
        deltaY: Float,
    ) {
        val info = listState.layoutInfo
        val top = laidOutAt + draggedOffset
        val bottom = top + size
        val overflowsTop = deltaY < 0f && top < info.viewportStartOffset
        val overflowsBottom = deltaY > 0f && bottom > info.viewportEndOffset
        if (overflowsTop || overflowsBottom) {
            // The list scrolls by itself; keeping the consumed delta in the translation holds the row under the finger.
            draggedOffset += listState.dispatchRawDelta(deltaY)
        }
    }
}

/** Remembers a [ReorderState] for [listState], always calling the latest [onMove]. */
@Composable
fun rememberReorderState(
    listState: LazyListState,
    onMove: (Int, Int) -> Unit,
): ReorderState {
    val currentOnMove = rememberUpdatedState(onMove)
    return remember(listState) {
        ReorderState(listState) { from, to -> currentOnMove.value(from, to) }
    }
}

/**
 * Starts a drag as soon as the pointer moves over the handle, with no long press: the handle is a small target the
 * screen gives its own 48 dp box, so the gesture does not compete with scrolling the rest of the row.
 */
fun Modifier.reorderHandle(
    state: ReorderState,
    key: Any,
    onEnd: () -> Unit,
): Modifier =
    pointerInput(key) {
        detectDragGestures(
            onDragStart = { state.start(key) },
            onDrag = { change, amount ->
                change.consume()
                state.drag(amount.y)
            },
            onDragEnd = {
                state.end()
                onEnd()
            },
            onDragCancel = {
                state.end()
                onEnd()
            },
        )
    }

/**
 * Lifts the row identified by [key] while [state] drags it: it goes over its neighbours and follows the finger. The
 * screen animates the other rows itself with `animateItem`.
 */
fun Modifier.reorderItem(
    state: ReorderState,
    key: Any,
): Modifier =
    if (key == state.draggedKey) {
        zIndex(1f).graphicsLayer {
            translationY = state.draggedOffset
            shadowElevation = DRAG_SHADOW.toPx()
        }
    } else {
        this
    }
