package com.hizvoice.filemanger.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * V1.5.19: top ⋮ sheet redesign. The duplicate View section
 * (List / Grid / Apply view to all — the toggle icon already
 * sits in the top bar) is removed, and a Menu style Pill /
 * Radial quick switch takes its place. Sheet rendering is
 * Compose (phone-verified); pinned here is the shared setting
 * contract both surfaces rely on: the sheet chips and
 * Settings -> Menu style read/write the same persisted
 * MenuStyle by name, so a switch in one shows in the other.
 */
class V1519Test {

    @Test
    fun menuStyleOptionsArePillThenRadial() {
        assertEquals(
            listOf(MenuStyle.PILL, MenuStyle.RADIAL),
            MenuStyle.entries.toList()
        )
    }

    @Test
    fun menuStyleStoredNameRoundTrips() {
        // Sheet chip tap persists name; Settings row and the
        // next file menu read it back through fromStored.
        for (style in MenuStyle.entries) {
            assertEquals(style, MenuStyle.fromStored(style.name))
        }
    }

    @Test
    fun menuStyleUnknownOrMissingFallsBackToPill() {
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored(null))
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored(""))
        assertEquals(MenuStyle.PILL, MenuStyle.fromStored("VIEW"))
    }
}
