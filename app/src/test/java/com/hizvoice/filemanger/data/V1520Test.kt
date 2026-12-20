package com.hizvoice.filemanger.data

import com.hizvoice.filemanger.media.VlcPlayer
import com.hizvoice.filemanger.ui.components.OperationProgressRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.videolan.libvlc.MediaPlayer

/**
 * V1.5.20 official everything: LibVLC promotion, aspect
 * fix, Vault makeover, global progress circle, auto PiP,
 * apply-view trap clear. Rendering/phone behaviour is
 * phone-verified; pinned here are the pure mappings.
 */
class V1520Test {

    @Test
    fun aspectModesMapToDistinctScaleAspectCrop() {
        val modes = listOf(
            "Best fit", "Fit screen", "Fill",
            "16:9", "4:3", "16:10", "Original"
        )
        val mapped = modes.map { VlcPlayer.videoScaleFor(it) }
        // Every mode is a distinct picture shape.
        assertEquals(modes.size, mapped.toSet().size)
        assertEquals(
            MediaPlayer.ScaleType.SURFACE_BEST_FIT,
            VlcPlayer.videoScaleFor("Best fit").first
        )
        assertEquals(
            MediaPlayer.ScaleType.SURFACE_FILL,
            VlcPlayer.videoScaleFor("Fill").first
        )
        // Fixed ratios also pin aspect + crop (VLC app does
        // all three; ScaleType alone looked like no change).
        assertEquals("16:9", VlcPlayer.videoScaleFor("16:9").second)
        assertEquals("16:9", VlcPlayer.videoScaleFor("16:9").third)
        assertEquals("4:3", VlcPlayer.videoScaleFor("4:3").second)
        assertEquals("16:10", VlcPlayer.videoScaleFor("16:10").third)
        // Free modes clear aspect/crop.
        assertNull(VlcPlayer.videoScaleFor("Best fit").second)
        assertNull(VlcPlayer.videoScaleFor("Original").third)
        // Unknown mode falls back to Best fit, never crashes.
        assertEquals(
            VlcPlayer.videoScaleFor("Best fit"),
            VlcPlayer.videoScaleFor("nonsense")
        )
    }

    @Test
    fun progressFractionClampsAndHandlesUnknownTotals() {
        assertEquals(
            0.5f,
            OperationProgressRules.fraction(1, 2, 0L, 0L)!!,
            0.001f
        )
        assertEquals(
            1f,
            OperationProgressRules.fraction(5, 2, 0L, 0L)!!,
            0.001f
        )
        assertTrue(
            (OperationProgressRules.fraction(0, 0, 50L, 100L)
                ?: 0f) in 0f..1f
        )
    }
}
