package com.hizvoice.filemanger.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * V1.5.17 radial option menu. The ring itself is Compose
 * (phone-verified); the pure logic pinned here is the stored
 * menu-style parsing (Pill must stay the safe default) and
 * the ring contents per entry type.
 */
class V1517Test {

    @Test
    fun menuStyleDefaultsToPill() {
        // Missing or unknown stored values can never strand
        // the user without the familiar pill menu.
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored(null))
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored(""))
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored("CIRCLE"))
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored("pill"))
    }

    @Test
    fun menuStyleRoundTripsByName() {
        for (style in MenuStyle.entries) {
            assertEquals(style, MenuStyle.fromStored(style.name))
        }
        assertEquals(MenuStyle.RADIAL, MenuStyle.fromStored("RADIAL"))
    }

    @Test
    fun fileRingHasAllSixActionsInOrder() {
        assertEquals(
            listOf(
                RadialAction.SELECT, RadialAction.COPY,
                RadialAction.MOVE, RadialAction.SHARE,
                RadialAction.RENAME, RadialAction.MORE
            ),
            radialActions(isDirectory = false)
        )
    }

    @Test
    fun folderRingDropsShareOnly() {
        // Share is files-only (existing rule); everything else
        // stays, in the same ring order.
        assertEquals(
            listOf(
                RadialAction.SELECT, RadialAction.COPY,
                RadialAction.MOVE, RadialAction.RENAME,
                RadialAction.MORE
            ),
            radialActions(isDirectory = true)
        )
    }

    @Test
    fun ringNeverDuplicatesActions() {
        for (isDirectory in listOf(false, true)) {
            val ring = radialActions(isDirectory)
            assertEquals(ring.size, ring.toSet().size)
            assertFalse(ring.isEmpty())
        }
    }
}
