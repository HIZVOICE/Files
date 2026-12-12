package com.hizvoice.filemanger.ui.components

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Drag-select (V1.2.0): long-press an item, then slide the finger
 * across items to select a contiguous range continuously, with
 * edge auto-scroll and a haptic tick per newly crossed item.
 *
 * Shared by Browse / Recent / Junk / Trash — screens own their
 * selection sets; this file only turns pointer movement into
 * selectable-index ranges.
 *
 * Index mapping: a selectable layout item carries the key
 * [dragSelectKey] of its FIRST selectable index (a list row = its own
 * index; a chunked grid row of 3 = rowIndex * 3). Headers, cards and
 * other non-selectable items simply have no such key, so section
 * headers never need counting and the mapping cannot drift when a
 * screen adds or removes a header. Keys are index-based, exactly like
 * the no-key default identity these lists had before, so item state
 * behaviour is unchanged.
 *
 * Behaviour choices (documented for Hizvoice):
 * - Long-press (~380 ms, finger within touch slop) starts the drag.
 *   A quick swipe still scrolls normally and a tap still opens /
 *   toggles: nothing is consumed until the long-press fires, then
 *   moves and the final up are consumed in the Initial pass so the
 *   list does not also scroll and the row does not also click.
 * - If the anchor item is NOT selected, the drag SELECTS the range,
 *   unioned with the selection as it was when the drag started
 *   (additive; with no prior selection that is a fresh selection).
 * - If the anchor IS selected, the drag DESELECTS the range from
 *   that same pre-drag snapshot. Sliding back shrinks the range and
 *   restores items, because every update is recomputed from the
 *   snapshot the screen captured in onDragStart.
 * - Long-pressing a header / card / empty area does nothing here;
 *   the underlying control keeps its normal behaviour.
 * - Within ~64 dp of the top/bottom edge the list auto-scrolls,
 *   faster the closer the finger is to the edge, and selection
 *   keeps extending as new items slide under the finger.
 *
 * The screen-side contract is three callbacks:
 *   onDragStart(anchor, select) — capture a snapshot of the current
 *       selection keys here.
 *   onDragRange(range, select) — replace the selection with
 *       snapshot + range (select) or snapshot - range (deselect).
 *   onDragEnd() — optional cleanup.
 * [isSelected] is read once, at the moment the long-press fires,
 * before any selection change, to pick select vs deselect mode.
 */

private const val DRAG_SELECT_KEY_PREFIX = "dragselect:"
private const val LONG_PRESS_MS = 380L
private val AUTO_SCROLL_EDGE = 64.dp
private val AUTO_SCROLL_MAX_STEP = 18.dp
private val GAP_TOLERANCE = 12.dp

/** Lazy item key marking a layout item's first selectable index. */
fun dragSelectKey(firstSelectableIndex: Int): String =
    DRAG_SELECT_KEY_PREFIX + firstSelectableIndex

private fun parseDragSelectKey(key: Any?): Int? =
    (key as? String)
        ?.takeIf { it.startsWith(DRAG_SELECT_KEY_PREFIX) }
        ?.removePrefix(DRAG_SELECT_KEY_PREFIX)
        ?.toIntOrNull()

/**
 * Drag-select for a [androidx.compose.foundation.lazy.LazyColumn].
 *
 * [columns] > 1 covers the app's chunked-row grids (Browse / Recent /
 * Trash render grid mode as rows of 3 cells inside a LazyColumn):
 * the column comes from the finger's x position across the row.
 * [horizontalPadding] is the list's contentPadding start/end, used
 * only for that column split; cell spacing makes the split
 * approximate by a few dp, which is fine for a finger target.
 */
@Composable
fun Modifier.dragSelectList(
    state: LazyListState,
    totalCount: Int,
    columns: Int = 1,
    horizontalPadding: Dp = 0.dp,
    enabled: Boolean = true,
    isSelected: (Int) -> Boolean,
    onDragStart: (anchor: Int, select: Boolean) -> Unit = { _, _ -> },
    onDragRange: (range: IntRange, select: Boolean) -> Unit,
    onDragEnd: () -> Unit = {}
): Modifier {
    val haptic = LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val enabledState = rememberUpdatedState(enabled)
    val totalCountState = rememberUpdatedState(totalCount)
    val columnsState = rememberUpdatedState(columns)
    val paddingState = rememberUpdatedState(horizontalPadding)
    val isSelectedState = rememberUpdatedState(isSelected)
    val onDragStartState = rememberUpdatedState(onDragStart)
    val onDragRangeState = rememberUpdatedState(onDragRange)
    val onDragEndState = rememberUpdatedState(onDragEnd)
    return this.pointerInput(state, haptic) {
        val gapTolerancePx = GAP_TOLERANCE.toPx()
        dragSelectLoop(
            scope = scope,
            haptic = haptic,
            enabled = { enabledState.value },
            indexAt = { position, snap ->
                listIndexAt(
                    state = state,
                    position = position,
                    snap = snap,
                    columns = columnsState.value,
                    horizontalPaddingPx = paddingState.value.toPx(),
                    widthPx = size.width,
                    totalCount = totalCountState.value,
                    gapTolerancePx = gapTolerancePx
                )
            },
            scrollBy = { delta -> state.scrollBy(delta) },
            isSelected = { index -> isSelectedState.value(index) },
            onDragStart = { anchor, select -> onDragStartState.value(anchor, select) },
            onDragRange = { range, select -> onDragRangeState.value(range, select) },
            onDragEnd = { onDragEndState.value() }
        )
    }
}

/**
 * Drag-select for a real
 * [androidx.compose.foundation.lazy.grid.LazyVerticalGrid] (Junk).
 * Each grid cell is one selectable item keyed with [dragSelectKey];
 * full-span headers carry no such key. Assumes no horizontal
 * contentPadding (Junk's grid has none); vertical contentPadding is
 * handled via the layout info.
 */
@Composable
fun Modifier.dragSelectGrid(
    state: LazyGridState,
    totalCount: Int,
    enabled: Boolean = true,
    isSelected: (Int) -> Boolean,
    onDragStart: (anchor: Int, select: Boolean) -> Unit = { _, _ -> },
    onDragRange: (range: IntRange, select: Boolean) -> Unit,
    onDragEnd: () -> Unit = {}
): Modifier {
    val haptic = LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val enabledState = rememberUpdatedState(enabled)
    val totalCountState = rememberUpdatedState(totalCount)
    val isSelectedState = rememberUpdatedState(isSelected)
    val onDragStartState = rememberUpdatedState(onDragStart)
    val onDragRangeState = rememberUpdatedState(onDragRange)
    val onDragEndState = rememberUpdatedState(onDragEnd)
    return this.pointerInput(state, haptic) {
        val gapTolerancePx = GAP_TOLERANCE.toPx()
        dragSelectLoop(
            scope = scope,
            haptic = haptic,
            enabled = { enabledState.value },
            indexAt = { position, snap ->
                gridIndexAt(
                    state = state,
                    position = position,
                    snap = snap,
                    totalCount = totalCountState.value,
                    gapTolerancePx = gapTolerancePx
                )
            },
            scrollBy = { delta -> state.scrollBy(delta) },
            isSelected = { index -> isSelectedState.value(index) },
            onDragStart = { anchor, select -> onDragStartState.value(anchor, select) },
            onDragRange = { range, select -> onDragRangeState.value(range, select) },
            onDragEnd = { onDragEndState.value() }
        )
    }
}

/**
 * Selectable index under [position] in a LazyColumn, or null.
 * Item offsets in the layout info exclude contentPadding, hence the
 * beforeContentPadding shift into item coordinates.
 *
 * [snap] = false is the anchor test: the finger must actually be on
 * (or within a small gap tolerance of) a selectable item, so
 * long-pressing a header, category tile or card stays inert.
 * [snap] = true is used mid-drag: the nearest selectable visible
 * item wins, so the range flows across section headers and keeps
 * extending while auto-scroll slides items under a still finger.
 */
private fun listIndexAt(
    state: LazyListState,
    position: Offset,
    snap: Boolean,
    columns: Int,
    horizontalPaddingPx: Float,
    widthPx: Int,
    totalCount: Int,
    gapTolerancePx: Float
): Int? {
    if (totalCount <= 0) return null
    val info = state.layoutInfo
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return null
    val y = position.y - info.beforeContentPadding

    fun selectableIndex(firstIndex: Int): Int {
        val column = if (columns <= 1) {
            0
        } else {
            val cellWidth = (widthPx - 2f * horizontalPaddingPx) / columns
            if (cellWidth <= 0f) 0
            else ((position.x - horizontalPaddingPx) / cellWidth).toInt()
                .coerceIn(0, columns - 1)
        }
        // Coerced for a partial last grid row: sliding over its empty
        // spacer cells anchors/extends to the last real item.
        return (firstIndex + column).coerceIn(0, totalCount - 1)
    }

    fun distanceTo(itemOffset: Int, itemSize: Int): Float = when {
        y < itemOffset -> itemOffset - y
        y >= itemOffset + itemSize -> y - (itemOffset + itemSize)
        else -> 0f
    }

    val byDistance = visible.sortedBy { distanceTo(it.offset, it.size) }
    if (!snap) {
        val nearest = byDistance.first()
        if (distanceTo(nearest.offset, nearest.size) > gapTolerancePx) return null
        val first = parseDragSelectKey(nearest.key) ?: return null
        return selectableIndex(first)
    }
    for (item in byDistance) {
        val first = parseDragSelectKey(item.key) ?: continue
        return selectableIndex(first)
    }
    return null
}

/** Grid twin of [listIndexAt]; each cell is one selectable item. */
private fun gridIndexAt(
    state: LazyGridState,
    position: Offset,
    snap: Boolean,
    totalCount: Int,
    gapTolerancePx: Float
): Int? {
    if (totalCount <= 0) return null
    val info = state.layoutInfo
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return null
    val x = position.x
    val y = position.y - info.beforeContentPadding

    fun distanceTo(offsetX: Int, offsetY: Int, width: Int, height: Int): Float {
        val dx = max(max(offsetX - x, x - (offsetX + width)), 0f)
        val dy = max(max(offsetY - y, y - (offsetY + height)), 0f)
        return dx + dy
    }

    val byDistance = visible.sortedBy {
        distanceTo(it.offset.x, it.offset.y, it.size.width, it.size.height)
    }
    if (!snap) {
        val nearest = byDistance.first()
        val distance = distanceTo(
            nearest.offset.x, nearest.offset.y,
            nearest.size.width, nearest.size.height
        )
        if (distance > gapTolerancePx) return null
        val index = parseDragSelectKey(nearest.key) ?: return null
        return index.coerceIn(0, totalCount - 1)
    }
    for (item in byDistance) {
        val index = parseDragSelectKey(item.key) ?: continue
        return index.coerceIn(0, totalCount - 1)
    }
    return null
}

/**
 * The gesture itself, shared by list and grid. Runs for the life of
 * the modifier; each iteration handles one pointer down.
 *
 * Nothing is consumed before the long-press fires, so taps, the
 * ⋮ pill, checkboxes and quick-swipe scrolling all keep working.
 * Once it fires, this pointer's moves and up are consumed in the
 * Initial pass (before children and the list's own scrollable see
 * them in the Main pass), so the finger selects instead of
 * scrolling or clicking on release.
 */
private suspend fun PointerInputScope.dragSelectLoop(
    scope: CoroutineScope,
    haptic: HapticFeedback,
    enabled: () -> Boolean,
    indexAt: (position: Offset, snap: Boolean) -> Int?,
    scrollBy: suspend (Float) -> Float,
    isSelected: (Int) -> Boolean,
    onDragStart: (anchor: Int, select: Boolean) -> Unit,
    onDragRange: (range: IntRange, select: Boolean) -> Unit,
    onDragEnd: () -> Unit
) {
    val touchSlop = viewConfiguration.touchSlop
    val edgePx = AUTO_SCROLL_EDGE.toPx()
    val maxStepPx = AUTO_SCROLL_MAX_STEP.toPx()
    awaitPointerEventScope {
        while (true) {
            val down = awaitPointerEvent(PointerEventPass.Initial).changes
                .firstOrNull { it.changedToDown() } ?: continue
            if (!enabled()) continue
            if (down.type != PointerType.Touch && down.type != PointerType.Stylus) continue
            val anchor = indexAt(down.position, false) ?: continue
            val pointerId = down.id
            val downPosition = down.position
            var lastPosition = down.position

            // Wait out the long-press: an up (tap) or a move past
            // touch slop (scroll) aborts without consuming anything.
            val aborted = withTimeoutOrNull(LONG_PRESS_MS) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointerId }
                        ?: continue
                    lastPosition = change.position
                    if (!change.pressed) return@withTimeoutOrNull true
                    if ((change.position - downPosition).getDistance() > touchSlop) {
                        return@withTimeoutOrNull true
                    }
                }
            }
            if (aborted != null) continue

            // Long-press fired: this pointer now drag-selects.
            val select = !isSelected(anchor)
            var current = anchor
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onDragStart(anchor, select)
            onDragRange(anchor..anchor, select)

            fun updateCurrent(position: Offset) {
                val index = indexAt(position, true) ?: return
                if (index == current) return
                current = index
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onDragRange(minOf(anchor, current)..maxOf(anchor, current), select)
            }

            try {
                run {
                    // Edge auto-scroll: while the finger sits in an
                    // edge zone, scroll proportionally to proximity
                    // and re-map the still finger to whatever item
                    // slid under it. Only this child scrolls; the
                    // drag loop below stays the single awaiter of
                    // pointer events.
                    val autoScroll = scope.launch {
                        while (isActive) {
                            delay(16)
                            val y = lastPosition.y
                            val height = size.height.toFloat()
                            val step = when {
                                y < edgePx ->
                                    -maxStepPx * (1f - (y / edgePx).coerceIn(0f, 1f))
                                y > height - edgePx ->
                                    maxStepPx *
                                        (1f - ((height - y) / edgePx).coerceIn(0f, 1f))
                                else -> 0f
                            }
                            if (step != 0f) {
                                scrollBy(step)
                                updateCurrent(lastPosition)
                            }
                        }
                    }
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes
                                .firstOrNull { it.id == pointerId } ?: continue
                            lastPosition = change.position
                            change.consume()
                            if (!change.pressed) break
                            updateCurrent(change.position)
                        }
                    } finally {
                        autoScroll.cancel()
                    }
                }
            } finally {
                onDragEnd()
            }
        }
    }
}
