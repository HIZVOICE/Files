package com.hizvoice.filemanger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V1.5.18: radial shrink + radial selection actions.
 * Hizvoice's V1.5.17 phone verdict: ring too big, and the
 * selection bar stayed old in Radial mode. Ring rendering is
 * Compose (phone-verified); pinned here are the size constants
 * (~30% shrink, labels kept) and the selection ring contents
 * (every old-bar action present, Delete never on the ring).
 */
class V1518Test {

    @Test
    fun radialSizesShrankAboutThirtyPercent() {
        // V1.5.17: item 68, radius 122, center 112, thumb 40.
        assertTrue(RadialSizes.ITEM_DP <= 50)
        assertTrue(RadialSizes.RADIUS_DP <= 88)
        assertTrue(RadialSizes.CENTER_DP <= 82)
        assertTrue(RadialSizes.CENTER_THUMB_DP <= 30)
        // Still tappable / readable, not shrunk to nothing.
        assertTrue(RadialSizes.ITEM_DP >= 44)
        assertTrue(RadialSizes.TRIGGER_DP >= 48)
        // Whole ring diameter: was ~312dp, now ~220dp.
        val diameter = RadialSizes.RADIUS_DP * 2 + RadialSizes.ITEM_DP
        assertTrue(diameter <= 224)
    }

    @Test
    fun selectionRingCarriesEveryOldBarAction() {
        assertEquals(
            listOf(
                SelectionRadialAction.SELECT_ALL,
                SelectionRadialAction.COPY,
                SelectionRadialAction.CUT,
                SelectionRadialAction.VAULT,
                SelectionRadialAction.SHARE,
                SelectionRadialAction.BOOKMARK,
                SelectionRadialAction.DEV,
                SelectionRadialAction.CLOSE
            ),
            selectionRadialActions()
        )
    }

    @Test
    fun selectionRingHasNoDuplicates() {
        val ring = selectionRadialActions()
        assertEquals(ring.size, ring.toSet().size)
        assertFalse(ring.isEmpty())
    }
}
