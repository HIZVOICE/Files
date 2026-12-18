package com.hizvoice.filemanger.data

import com.hizvoice.filemanger.ui.components.OperationProgressRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** V1.5.15: category order, release-notes markdown, progress rules. */
class V1515Test {

    @Test
    fun categoryOrderDefaultsAndResolves() {
        assertEquals(
            listOf(
                "IMAGES", "VIDEOS", "AUDIO", "DOCUMENTS",
                "APKS", "ARCHIVES", "VAULT", "BOOKMARKS"
            ),
            CategoryOrder.DEFAULT_IDS
        )
        assertEquals(
            CategoryOrder.DEFAULT_IDS,
            CategoryOrder.resolve(null)
        )
        assertEquals(
            CategoryOrder.DEFAULT_IDS,
            CategoryOrder.resolve("garbage,,")
        )
        // Saved partial order: kept first, missing appended,
        // duplicates and unknown ids dropped.
        assertEquals(
            listOf(
                "BOOKMARKS", "IMAGES", "VIDEOS", "AUDIO",
                "DOCUMENTS", "APKS", "ARCHIVES", "VAULT"
            ),
            CategoryOrder.resolve("BOOKMARKS,IMAGES,BOOKMARKS,NOPE")
        )
        assertEquals(
            "VAULT,IMAGES,VIDEOS,AUDIO,DOCUMENTS,APKS,ARCHIVES,BOOKMARKS",
            CategoryOrder.serialize(listOf("VAULT"))
        )
    }

    @Test
    fun categoryOrderMoveAndDragTarget() {
        val ids = CategoryOrder.DEFAULT_IDS
        assertEquals("BOOKMARKS", CategoryOrder.move(ids, "BOOKMARKS", 0).first())
        assertEquals(ids, CategoryOrder.move(ids, "NOPE", 0))
        assertEquals(ids, CategoryOrder.move(ids, "IMAGES", 0))
        // Clamped targets.
        assertEquals("IMAGES", CategoryOrder.move(ids, "IMAGES", 99).last())
        // Drag: one cell right, one row down from index 0 in 2 cols.
        assertEquals(1, CategoryOrder.dragTargetIndex(0, 0.6f, 0f, 8))
        assertEquals(2, CategoryOrder.dragTargetIndex(0, 0f, 0.6f, 8))
        assertEquals(0, CategoryOrder.dragTargetIndex(0, -3f, -3f, 8))
        assertEquals(7, CategoryOrder.dragTargetIndex(6, 5f, 5f, 8))
        // Sub-half-cell drags do not reorder yet.
        assertEquals(3, CategoryOrder.dragTargetIndex(3, 0.4f, -0.4f, 8))
    }

    @Test
    fun releaseNotesStripMarkdown() {
        val blocks = ReleaseNotes.parse(
            """
            Files 1.5.15 — file manager.

            ## What's new in 1.5.15
            - **Delete** now shows `progress`
            - See [the release](https://example.com) for *details*
            1. Numbered item

            ## Install
            Download the APK below.
            """.trimIndent()
        )
        assertEquals(
            listOf(
                ReleaseNotes.Block.Paragraph(
                    "Files 1.5.15 — file manager."
                ),
                ReleaseNotes.Block.Heading("What's new in 1.5.15"),
                ReleaseNotes.Block.Bullet("Delete now shows progress"),
                ReleaseNotes.Block.Bullet(
                    "See the release for details"
                ),
                ReleaseNotes.Block.Bullet("Numbered item"),
                ReleaseNotes.Block.Heading("Install"),
                ReleaseNotes.Block.Paragraph(
                    "Download the APK below."
                )
            ),
            blocks
        )
        // No raw markdown symbols survive anywhere.
        blocks.forEach { block ->
            val text = when (block) {
                is ReleaseNotes.Block.Heading -> block.text
                is ReleaseNotes.Block.Bullet -> block.text
                is ReleaseNotes.Block.Paragraph -> block.text
            }
            assertFalse(text.contains("##"))
            assertFalse(text.contains("**"))
            assertFalse(text.contains("`"))
        }
    }

    @Test
    fun progressDisplayRules() {
        // Small instant op: no dialog unless it runs long.
        assertFalse(OperationProgressRules.shouldShow(1, 1024, 0))
        assertFalse(OperationProgressRules.shouldShow(3, 1024, 100))
        assertTrue(OperationProgressRules.shouldShow(1, 1024, 400))
        // Many items or large total: dialog immediately.
        assertTrue(OperationProgressRules.shouldShow(4, 0, 0))
        assertTrue(
            OperationProgressRules.shouldShow(
                1, OperationProgressRules.LARGE_BYTES, 0
            )
        )
        // Fraction by bytes, else by count, always clamped.
        assertEquals(
            0.5f,
            OperationProgressRules.fraction(1, 4, 50, 100),
            0.001f
        )
        assertEquals(
            0.25f,
            OperationProgressRules.fraction(1, 4, 0, 0),
            0.001f
        )
        assertEquals(
            1f,
            OperationProgressRules.fraction(9, 4, 200, 100),
            0.001f
        )
        assertEquals(
            0f,
            OperationProgressRules.fraction(0, 0, 0, 0),
            0.001f
        )
    }
}
