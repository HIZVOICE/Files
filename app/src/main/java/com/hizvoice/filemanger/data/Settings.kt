package com.hizvoice.filemanger.data

import android.content.Context

/** Theme choice from Settings. SYSTEM follows the phone; PURE_BLACK is the AMOLED true-black variant (V0.1.5). */
enum class ThemeMode { SYSTEM, LIGHT, DARK, PURE_BLACK, LIQUID_GLASS, LIQUID_GLASS_LIGHT, LIQUID_GLASS_DARK }

/** Browse/Recent/archive layout (V1.0.7 grid toggle). */
enum class ViewMode { LIST, GRID }

/**
 * Small SharedPreferences-backed settings store:
 * theme mode, dynamic colour, Browse sort order, and (V1.0) whether
 * hidden files/folders are shown, so choices survive tab switches
 * and app restarts.
 */
object Settings {

    private const val PREFS = "files_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_SORT_ORDER = "sort_order"
    private const val KEY_SHOW_HIDDEN = "show_hidden"
    private const val KEY_CATEGORY_COUNTS = "category_counts_cache"
    private const val KEY_CATEGORY_SIZES = "category_sizes_cache"
    private const val KEY_ROOT_ENABLED = "root_enabled"
    private const val KEY_BACKGROUND_VIDEO = "background_video"
    private const val KEY_VIEW_MODE = "view_mode"
    private const val KEY_BOOKMARKS = "bookmarks"
    private const val KEY_PIN_TOOLS_TAB = "pin_tools_tab"

    fun themeMode(context: Context): ThemeMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
        return ThemeMode.entries.firstOrNull { it.name == name } ?: ThemeMode.SYSTEM
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME_MODE, mode.name)
            .apply()
    }

    fun dynamicColor(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_DYNAMIC_COLOR, true)

    fun setDynamicColor(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DYNAMIC_COLOR, enabled)
            .apply()
    }

    fun sortOrder(context: Context): SortOrder {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SORT_ORDER, SortOrder.NAME.name)
        return SortOrder.entries.firstOrNull { it.name == name } ?: SortOrder.NAME
    }

    fun setSortOrder(context: Context, order: SortOrder) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SORT_ORDER, order.name)
            .apply()
    }

    /** V1.0: hidden (dot) files/folders are hidden by default everywhere. */
    fun viewMode(context: Context): ViewMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VIEW_MODE, ViewMode.GRID.name)
        // Default GRID on fresh install / unset (Hizvoice);
        // a persisted user choice still wins.
        return ViewMode.entries.firstOrNull { it.name == name } ?: ViewMode.GRID
    }

    fun setViewMode(context: Context, mode: ViewMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VIEW_MODE, mode.name)
            .apply()
    }

    fun showHidden(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SHOW_HIDDEN, false)

    fun setShowHidden(context: Context, show: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOW_HIDDEN, show)
            .apply()
    }

    /**
     * V1.0.3: root mode (su) — OFF by default. Only set after the
     * root grant check passed in Settings; Browse re-reads it on
     * return from Settings like the hidden-files toggle.
     */
    fun rootEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ROOT_ENABLED, false)

    /**
     * V1.0.5: background video playback — OFF by default (video
     * pauses when leaving the player/app). ON keeps the video's
     * audio playing via the media session service + notification,
     * like audio; returning reattaches the video surface.
     */
    fun backgroundVideo(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BACKGROUND_VIDEO, false)

    fun setBackgroundVideo(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BACKGROUND_VIDEO, enabled)
            .apply()
    }

    /**
     * V1.4.3: Tools bottom tab — OFF by default (new key, so
     * existing users with no saved choice get Browse/Recent/Clean
     * and open Tools from the Browse top ⋮ menu; a saved choice
     * is respected). ON pins Tools as the fourth bottom tab.
     */
    fun toolsTabPinned(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_PIN_TOOLS_TAB, false)

    fun setToolsTabPinned(context: Context, pinned: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PIN_TOOLS_TAB, pinned)
            .apply()
    }

    fun setRootEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ROOT_ENABLED, enabled)
            .apply()
    }

    /**
     * V1.0.1: last-known category counts, persisted so Browse can show
     * real numbers instantly on cold start and when returning from the
     * player/readers (Browse leaves composition while those are open,
     * which used to reset the grid to "0 files" until the recount
     * finished). Fresh counts replace the cache in the background.
     */
    fun cachedCategoryCounts(context: Context): Map<FileCategory, Int>? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CATEGORY_COUNTS, null) ?: return null
        val result = mutableMapOf<FileCategory, Int>()
        raw.split(";").forEach { part ->
            val pieces = part.split("=")
            if (pieces.size == 2) {
                val category = FileCategory.entries.firstOrNull { it.name == pieces[0] }
                val count = pieces[1].toIntOrNull()
                if (category != null && count != null) result[category] = count
            }
        }
        return result.ifEmpty { null }
    }

    /** V1.1.0: cached category total sizes, same pattern as counts. */
    fun cachedCategorySizes(context: Context): Map<FileCategory, Long>? {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CATEGORY_SIZES, null) ?: return null
        val result = mutableMapOf<FileCategory, Long>()
        raw.split(";").forEach { part ->
            val pieces = part.split("=")
            if (pieces.size == 2) {
                val category = FileCategory.entries.firstOrNull { it.name == pieces[0] }
                val size = pieces[1].toLongOrNull()
                if (category != null && size != null) result[category] = size
            }
        }
        return result.ifEmpty { null }
    }

    fun setCachedCategorySizes(context: Context, sizes: Map<FileCategory, Long>) {
        val raw = sizes.entries.joinToString(";") { "${it.key.name}=${it.value}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CATEGORY_SIZES, raw)
            .apply()
    }

    fun setCachedCategoryCounts(context: Context, counts: Map<FileCategory, Int>) {
        val raw = counts.entries.joinToString(";") { "${it.key.name}=${it.value}" }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CATEGORY_COUNTS, raw)
            .apply()
    }

    /**
     * V1.0.8 bookmarks, extended V1.2.0 to individual files as
     * well as folders: pinned paths, newline-joined. The store
     * was always path-based, so file bookmarks need no migration;
     * whether a path opens as a folder or a file is decided at
     * open time from the live filesystem.
     */
    fun bookmarks(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_BOOKMARKS, "")
            ?.lines()?.filter { it.isNotBlank() } ?: emptyList()

    fun setBookmarks(context: Context, paths: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_BOOKMARKS, paths.distinct().joinToString("\n"))
            .apply()
    }

    /** Toggle one file/folder bookmark; true if now bookmarked. */
    fun toggleBookmark(context: Context, path: String): Boolean {
        val current = bookmarks(context)
        return if (path in current) {
            setBookmarks(context, current - path)
            false
        } else {
            setBookmarks(context, current + path)
            true
        }
    }

    /**
     * Toggle a selection (selection-bar Bookmark): adds every
     * path not already pinned, or — when every selected path is
     * already pinned — removes them all. Returns added to removed
     * so the caller can say exactly what happened.
     */
    fun toggleBookmarks(
        context: Context,
        paths: List<String>
    ): Pair<Int, Int> {
        val distinct = paths.distinct()
        if (distinct.isEmpty()) return 0 to 0
        val current = bookmarks(context)
        val missing = distinct.filter { it !in current }
        return if (missing.isEmpty()) {
            setBookmarks(context, current - distinct.toSet())
            0 to distinct.size
        } else {
            setBookmarks(context, current + missing)
            missing.size to 0
        }
    }
}
