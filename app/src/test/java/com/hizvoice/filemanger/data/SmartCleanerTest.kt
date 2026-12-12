package com.hizvoice.filemanger.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartCleanerTest {

    /** 9x8 grayscale gradient, brighter towards the right. */
    private fun gradient(inverted: Boolean = false): IntArray =
        IntArray(9 * 8) { i ->
            val x = i % 9
            if (inverted) (8 - x) * 20 else x * 20
        }

    @Test
    fun dHashIdenticalGradientSameHash() {
        assertEquals(
            SmartCleaner.dHash(gradient(), 9, 8),
            SmartCleaner.dHash(gradient(), 9, 8)
        )
        // Strictly brightening left-to-right: no "darker" pair, hash 0.
        assertEquals(0L, SmartCleaner.dHash(gradient(), 9, 8))
    }

    @Test
    fun dHashInvertedGradientLargeDistance() {
        val normal = SmartCleaner.dHash(gradient(), 9, 8)
        val inverted = SmartCleaner.dHash(gradient(inverted = true), 9, 8)
        // Every adjacent pair flips: all 64 bits differ.
        assertEquals(64, SmartCleaner.hammingDistance(normal, inverted))
    }

    @Test
    fun dHashSamplesLargerImages() {
        // Same left-to-right gradient at 90x80 samples to the same hash.
        val big = IntArray(90 * 80) { i -> (i % 90) * 2 }
        assertEquals(
            SmartCleaner.dHash(gradient(), 9, 8),
            SmartCleaner.dHash(big, 90, 80)
        )
        assertEquals(0L, SmartCleaner.dHash(IntArray(0), 0, 0))
    }

    @Test
    fun hammingDistance() {
        assertEquals(0, SmartCleaner.hammingDistance(0L, 0L))
        assertEquals(0, SmartCleaner.hammingDistance(-1L, -1L))
        assertEquals(1, SmartCleaner.hammingDistance(0L, 1L))
        assertEquals(4, SmartCleaner.hammingDistance(0b1010L, 0b0101L))
        assertEquals(64, SmartCleaner.hammingDistance(0L, -1L))
    }

    @Test
    fun groupSimilarGroupsWithinThreshold() {
        val a = File("/storage/emulated/0/DCIM/a.jpg")
        val b = File("/storage/emulated/0/DCIM/b.jpg")
        val c = File("/storage/emulated/0/DCIM/c.jpg")
        val far = File("/storage/emulated/0/DCIM/far.jpg")
        // a~b (1 bit), b~c (6 bits from b, 7 from a): transitive group.
        // far is 64 bits from a, so it stays alone and is dropped.
        val groups = SmartCleaner.groupSimilar(
            listOf(
                a to 0L,
                b to 0b1L,
                c to 0b1111111L,
                far to -1L
            ),
            threshold = 6
        )
        assertEquals(listOf(listOf(a, b, c)), groups)
    }

    @Test
    fun groupSimilarRespectsThreshold() {
        val a = File("/storage/emulated/0/DCIM/a.jpg")
        val b = File("/storage/emulated/0/DCIM/b.jpg")
        // 7 bits apart: grouped at threshold 7, not at threshold 6.
        val hashes = listOf(a to 0L, b to 0b1111111L)
        assertTrue(SmartCleaner.groupSimilar(hashes, threshold = 6).isEmpty())
        assertEquals(
            listOf(listOf(a, b)),
            SmartCleaner.groupSimilar(hashes, threshold = 7)
        )
        assertTrue(SmartCleaner.groupSimilar(emptyList()).isEmpty())
        assertTrue(SmartCleaner.groupSimilar(listOf(a to 0L)).isEmpty())
    }

    private fun suggestion(
        path: String,
        size: Long,
        category: SmartCategory,
        keep: Boolean = false
    ) = SmartSuggestion(File(path), size, category, "reason", keep)

    @Test
    fun rankOrdersByCategoryThenSizeDescending() {
        val bigSmall = suggestion("/s/big-small.mkv", 100, SmartCategory.BIG_FILES)
        val bigLarge = suggestion("/s/big-large.mkv", 300, SmartCategory.BIG_FILES)
        val duplicate = suggestion("/s/dup.jpg", 50, SmartCategory.DUPLICATES)
        val watched = suggestion("/s/movie.mkv", 999, SmartCategory.WATCHED)
        val leftover = suggestion("/s/empty", 0, SmartCategory.LEFTOVERS)
        assertEquals(
            listOf(duplicate, watched, bigLarge, bigSmall, leftover),
            SmartCleaner.rank(listOf(bigSmall, leftover, watched, bigLarge, duplicate))
        )
    }

    @Test
    fun dedupeByPathCategoryPriorityWins() {
        val path = "/storage/emulated/0/Download/movie.mkv"
        val asBig = suggestion(path, 500, SmartCategory.BIG_FILES)
        val asWatched = suggestion(path, 500, SmartCategory.WATCHED)
        val asDuplicate = suggestion(path, 500, SmartCategory.DUPLICATES)
        // Input order does not matter; earliest category claims the path.
        assertEquals(
            listOf(asDuplicate),
            SmartCleaner.dedupeByPath(listOf(asBig, asWatched, asDuplicate))
        )
        assertEquals(
            listOf(asWatched),
            SmartCleaner.dedupeByPath(listOf(asBig, asWatched))
        )
    }

    @Test
    fun dedupeByPathKeepItemStillClaimsPath() {
        val path = "/storage/emulated/0/DCIM/photo.jpg"
        val keepDuplicate = suggestion(path, 10, SmartCategory.DUPLICATES, keep = true)
        val asSimilar = suggestion(path, 10, SmartCategory.SIMILAR_PHOTOS)
        val other = suggestion("/storage/emulated/0/DCIM/other.jpg", 10, SmartCategory.SIMILAR_PHOTOS)
        assertEquals(
            listOf(keepDuplicate, other),
            SmartCleaner.dedupeByPath(listOf(asSimilar, other, keepDuplicate))
        )
    }

    @Test
    fun dedupeByPathKeepsDistinctPaths() {
        val one = suggestion("/s/one.jpg", 1, SmartCategory.SIMILAR_PHOTOS)
        val two = suggestion("/s/two.jpg", 2, SmartCategory.SIMILAR_PHOTOS)
        assertEquals(
            listOf(one, two),
            SmartCleaner.dedupeByPath(listOf(one, two))
        )
        assertTrue(SmartCleaner.dedupeByPath(emptyList()).isEmpty())
    }
}
