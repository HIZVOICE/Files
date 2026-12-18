package com.hizvoice.filemanger.data

/**
 * V1.5.15: Browse-home tile order (long-press drag rearrange).
 * Tiles are the category tiles (Downloads has no tile, V1.0.9)
 * plus Vault and Bookmarks, so the whole grid rearranges as one.
 * Pure logic here so persistence parsing/reordering is unit
 * tested; Settings only stores the joined id string.
 */
object CategoryOrder {

    const val VAULT_ID = "VAULT"
    const val BOOKMARKS_ID = "BOOKMARKS"

    /** Current shipped layout: categories in enum order
     *  (Downloads excluded), then Vault, then Bookmarks. */
    val DEFAULT_IDS: List<String> =
        FileCategory.entries
            .filter { it != FileCategory.DOWNLOADS }
            .map { it.name } + listOf(VAULT_ID, BOOKMARKS_ID)

    /**
     * Resolve a persisted order: unknown/duplicate ids drop,
     * missing tiles append in default order (a future tile can
     * never vanish because an old order was saved), empty or
     * corrupt input falls back to the default layout.
     */
    fun resolve(saved: String?): List<String> {
        if (saved.isNullOrBlank()) return DEFAULT_IDS
        val known = DEFAULT_IDS.toSet()
        val kept = saved.split(",")
            .map { it.trim() }
            .filter { it in known }
            .distinct()
        if (kept.isEmpty()) return DEFAULT_IDS
        return kept + DEFAULT_IDS.filter { it !in kept }
    }

    fun serialize(ids: List<String>): String =
        resolve(ids.joinToString(",")).joinToString(",")

    /** Move [id] to [targetIndex] (clamped); unknown id = no-op. */
    fun move(ids: List<String>, id: String, targetIndex: Int): List<String> {
        val from = ids.indexOf(id)
        if (from < 0) return ids
        val to = targetIndex.coerceIn(0, ids.lastIndex)
        if (from == to) return ids
        val result = ids.toMutableList()
        result.removeAt(from)
        result.add(to, id)
        return result
    }

    /**
     * Drag target for a 2-column grid: whole cells crossed from
     * the drag start, clamped to the grid. [dxCells]/[dyCells]
     * are fractional cell offsets (drag px / cell px).
     */
    fun dragTargetIndex(
        startIndex: Int,
        dxCells: Float,
        dyCells: Float,
        count: Int,
        columns: Int = 2
    ): Int {
        if (count <= 0) return 0
        val colDelta = kotlin.math.round(dxCells).toInt()
        val rowDelta = kotlin.math.round(dyCells).toInt()
        return (startIndex + colDelta + rowDelta * columns)
            .coerceIn(0, count - 1)
    }
}
