package com.hizvoice.filemanger.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * V1.5.16: category long-press drag fix. The gesture itself is
 * Compose pointer input (phone-verified), but the reorder math
 * it drives is pinned here as a multi-step drag sequence: the
 * V1.5.16 detector keeps dragging across live reorders, so
 * repeated move() steps must compose and serialize losslessly.
 */
class V1516Test {

    @Test
    fun multiStepDragAcrossRowsComposes() {
        var order = CategoryOrder.DEFAULT_IDS
        // Drag IMAGES (index 0) right one cell, then down a row,
        // then to the end — as successive live-reorder steps.
        order = CategoryOrder.move(order, "IMAGES", 1)
        assertEquals(
            listOf(
                "VIDEOS", "IMAGES", "AUDIO", "DOCUMENTS",
                "APKS", "ARCHIVES", "VAULT", "BOOKMARKS"
            ),
            order
        )
        order = CategoryOrder.move(order, "IMAGES", 3)
        assertEquals("IMAGES", order[3])
        order = CategoryOrder.move(order, "IMAGES", 7)
        assertEquals("IMAGES", order.last())
        // Dragging back to the start restores a full order with
        // no tile lost or duplicated at any step.
        order = CategoryOrder.move(order, "IMAGES", 0)
        assertEquals(CategoryOrder.DEFAULT_IDS.toSet(), order.toSet())
        assertEquals(8, order.size)
        assertEquals(
            order,
            CategoryOrder.resolve(CategoryOrder.serialize(order))
        )
    }

    @Test
    fun dragTargetFromEveryStartStaysInGrid() {
        for (start in 0..7) {
            // No movement: target is the start (lift without
            // moving must not reorder).
            assertEquals(
                start,
                CategoryOrder.dragTargetIndex(start, 0f, 0f, 8)
            )
            // Extreme drags clamp inside the grid.
            assertEquals(
                7,
                CategoryOrder.dragTargetIndex(start, 9f, 9f, 8)
            )
            assertEquals(
                0,
                CategoryOrder.dragTargetIndex(start, -9f, -9f, 8)
            )
        }
    }
}
