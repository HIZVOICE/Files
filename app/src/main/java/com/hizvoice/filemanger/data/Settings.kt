package com.hizvoice.filemanger.data

import android.content.Context

/** V1.5.35 themes (Hizvoice): Default (SYSTEM, follows
 *  phone), Dark, and AMOLED true black. The old Dual Pane
 *  theme choice migrates to Dark (see themeMode()). */
enum class ThemeMode { SYSTEM, DARK, AMOLED }

/** Browse/Recent/archive layout (V1.0.7 grid toggle). */
enum class ViewMode { LIST, GRID }

/**
 * V1.5.17: per-file/folder option menu style. PILL is the
 * floating pill above the tab bar (default, unchanged);
 * RADIAL opens the circular menu around the file thumbnail.
 * Persisted by name; unknown/missing values fall back to PILL
 * so an upgrade can never strand the user without a menu.
 */
enum class MenuStyle {
    PILL, RADIAL;

    companion object {
        fun fromStored(name: String?): MenuStyle =
            entries.firstOrNull { it.name == name } ?: PILL
    }
}

/** Actions on the radial menu ring, in ring order from the top. */
enum class RadialAction {
    SELECT, COPY, MOVE, SHARE, RENAME, MORE
}

/**
 * Ring contents for one entry. Share is files-only (existing
 * rule), so folders get a five-action ring. Delete is never on
 * the ring: it sits separate at the bottom, away from the
 * thumb path (Hizvoice's destructive-control rule).
 */
/**
 * V1.5.18 radial sizes (dp). Hizvoice's phone verdict on
 * V1.5.17: the ring was too big, eating half the screen.
 * Every dimension shrinks ~30% from V1.5.17 (item 68->48,
 * ring radius 122->86, center 112->80) while icon + word
 * labels stay. Pure constants so tests can pin the shrink.
 */
object RadialSizes {
    const val ITEM_DP = 48
    const val RADIUS_DP = 86
    const val CENTER_DP = 80
    const val CENTER_THUMB_DP = 28
    const val TRIGGER_DP = 56
}

/** Actions on the radial selection ring, in ring order. */
enum class SelectionRadialAction {
    SELECT_ALL, COPY, CUT, VAULT, SHARE, BOOKMARK, DEV, CLOSE
}

/**
 * Selection ring contents: every action the old selection bar
 * carries, so switching to Radial loses nothing (Bookmark and
 * Dev included). Delete is never on the ring: separate red at
 * the bottom, same rule as the per-file radial menu.
 */
fun selectionRadialActions(): List<SelectionRadialAction> = listOf(
    SelectionRadialAction.SELECT_ALL,
    SelectionRadialAction.COPY,
    SelectionRadialAction.CUT,
    SelectionRadialAction.VAULT,
    SelectionRadialAction.SHARE,
    SelectionRadialAction.BOOKMARK,
    SelectionRadialAction.DEV,
    SelectionRadialAction.CLOSE
)

fun radialActions(isDirectory: Boolean): List<RadialAction> =
    if (isDirectory) {
        listOf(
            RadialAction.SELECT, RadialAction.COPY,
            RadialAction.MOVE, RadialAction.RENAME,
            RadialAction.MORE
        )
    } else {
        listOf(
            RadialAction.SELECT, RadialAction.COPY,
            RadialAction.MOVE, RadialAction.SHARE,
            RadialAction.RENAME, RadialAction.MORE
        )
    }

/**
 * V1.4.3 per-context view modes: every list screen (and every
 * Browse sub-context) remembers its own List/Grid choice under
 * one of these keys instead of sharing one global mode. Defaults
 * are supplied by each call site; [ALL] is the write set for the
 * Browse ⋮ "Apply view to all" tick. Tools/Clean home tiles are
 * always grid and deliberately have no key.
 */
object ViewContexts {
    const val BROWSE_FOLDERS = "browse_folders"
    const val SEARCH = "search"
    const val RECENT = "recent"
    const val BOOKMARKS = "bookmarks"
    const val ARCHIVE = "archive"
    const val JUNK = "junk"
    const val TRASH = "trash"
    const val DUPLICATES = "duplicates"
    const val GROUP_FILES = "group_files"
    const val SMART_CLEANER = "smart_cleaner"
    const val REMOTE = "remote"

    /** One key per category, so Images can be grid while
     *  Documents stays list (etc.). */
    fun category(category: FileCategory): String =
        "category_" + category.name.lowercase()

    val ALL: List<String> = listOf(
        BROWSE_FOLDERS, SEARCH, RECENT, BOOKMARKS, ARCHIVE,
        JUNK, TRASH, DUPLICATES, GROUP_FILES, SMART_CLEANER,
        REMOTE
    ) + FileCategory.entries.map { category(it) }
}

/**
 * Small SharedPreferences-backed settings store:
 * theme mode, dynamic colour, Browse sort order, and (V1.0) whether
 * hidden files/folders are shown, so choices survive tab switches
 * and app restarts.
 */
enum class LeftTab { RECENT, CMD, DUAL, ROOT;
    companion object { fun fromStored(v:String?) = entries.firstOrNull{it.name==v} }
}
enum class DualStart { INTERNAL, ROOT, LAST;
    companion object { fun fromStored(v:String?) = entries.firstOrNull{it.name==v} ?: INTERNAL }
}

object Settings {

    private const val PREFS = "files_prefs"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_DYNAMIC_COLOR = "dynamic_color"
    private const val KEY_REDUCE_EFFECTS = "reduce_effects"
    private const val KEY_SORT_ORDER = "sort_order"
    private const val KEY_SHOW_HIDDEN = "show_hidden"
    private const val KEY_CATEGORY_COUNTS = "category_counts_cache"
    private const val KEY_CATEGORY_SIZES = "category_sizes_cache"
    private const val KEY_ROOT_ENABLED = "root_enabled"
    private const val KEY_BACKGROUND_VIDEO = "background_video"
    private const val KEY_BACKGROUND_PLAY = "background_play"
    private const val KEY_CONTINUE_PLAY = "continue_play"
    private const val KEY_RESUME_POSITION = "resume_position"
    private const val KEY_VIEW_MODE = "view_mode"
    private const val KEY_VIEW_MODE_PREFIX = "view_mode_"
    private const val KEY_APPLY_VIEW_TO_ALL = "view_apply_to_all"
    private const val KEY_BOOKMARKS = "bookmarks"
    private const val KEY_PIN_TOOLS_TAB = "pin_tools_tab"
    private const val KEY_CMD_TAB = "cmd_tab_replaces_recent"
    private const val KEY_ADB_AUTO = "adb_auto_reconnect"
    private const val KEY_CATEGORY_ORDER = "category_order"
    private const val KEY_MENU_STYLE = "menu_style"
    private const val KEY_AUTO_PIP = "auto_pip"
    private const val KEY_V1520_MIGRATED = "v1520_migrated"
    private const val KEY_LEFT_TAB = "left_tab"
    private const val KEY_DUAL_START = "dual_start"
    private const val KEY_DUAL_DIR_A = "dual_dir_a"
    private const val KEY_DUAL_DIR_B = "dual_dir_b"
    private const val KEY_AUTO_UPDATE = "auto_update_check"
    private const val KEY_LAST_UPDATE_CHECK = "last_update_check_ms"
    private const val KEY_TRASH_RETENTION = "trash_retention_days"
    private const val KEY_TRASH_MIGRATED = "v1529_trash_migrated"

    /** V1.5.29 update settings: auto-check on app start
     *  (throttled, GitHub Releases) + manual Check now. */
    fun autoUpdateCheck(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_UPDATE, true)
    fun setAutoUpdateCheck(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply()
    }
    fun lastUpdateCheckMs(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getLong(KEY_LAST_UPDATE_CHECK, 0L)
    fun setLastUpdateCheckMs(context: Context, ms: Long) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong(KEY_LAST_UPDATE_CHECK, ms).apply()
    }
    /** Auto-check at most every 12h; manual check always runs. */
    fun autoUpdateDue(context: Context, nowMs: Long): Boolean =
        autoUpdateCheck(context) &&
            nowMs - lastUpdateCheckMs(context) >= 12L * 60 * 60 * 1000

    /** V1.5.29 Recycle Bin retention: 7/15/30, default 15
     *  (was fixed 30; existing items are kept on migration,
     *  countdown recomputes, purge applies from next start). */
    fun trashRetentionDays(context: Context): Int =
        TrashRetention.normalize(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(KEY_TRASH_RETENTION, TrashRetention.DEFAULT_DAYS)
        )
    fun setTrashRetentionDays(context: Context, days: Int) {
        val normalized = TrashRetention.normalize(days)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_TRASH_RETENTION, normalized).apply()
        TrashRepository.configureRetention(normalized)
    }
    /** True once: first V1.5.29 start keeps existing trash
     *  (no surprise purge under the new 15-day default). */
    fun consumeTrashMigrationGrace(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_TRASH_MIGRATED, false)) return false
        prefs.edit().putBoolean(KEY_TRASH_MIGRATED, true).apply()
        return true
    }

    /** V1.5.17 option-menu style; PILL unless RADIAL was chosen. */
    fun menuStyle(context: Context): MenuStyle =
        MenuStyle.fromStored(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_MENU_STYLE, MenuStyle.PILL.name)
        )

    fun setMenuStyle(context: Context, style: MenuStyle) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MENU_STYLE, style.name)
            .apply()
    }

    fun themeMode(context: Context): ThemeMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME_MODE, ThemeMode.SYSTEM.name)
        // V1.5.35: saved Dual Pane theme migrates to Dark
        // and is persisted (Hizvoice: it was just a black
        // theme, so name it honestly). Older removed themes
        // migrate to Default below.
        if (name == "DUAL_PANE") {
            setThemeMode(context, ThemeMode.DARK)
            return ThemeMode.DARK
        }
        val mode = ThemeMode.entries.firstOrNull { it.name == name }
        if (mode == null) {
            setThemeMode(context, ThemeMode.SYSTEM)
            return ThemeMode.SYSTEM
        }
        return mode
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

    /** V1.5.26: Reduce effects — glass without blur/morph (camellia perf). */
    fun reduceEffects(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_REDUCE_EFFECTS, false)

    fun setReduceEffects(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_REDUCE_EFFECTS, enabled).apply()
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

    /**
     * The old single global mode (pre-V1.4.3), kept as the
     * fallback for contexts with no saved choice of their own
     * and as the apply-to-all target. Default GRID when unset.
     */
    fun viewMode(context: Context): ViewMode {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VIEW_MODE, ViewMode.GRID.name)
        return ViewMode.entries.firstOrNull { it.name == name } ?: ViewMode.GRID
    }

    /**
     * V1.4.3: the remembered mode for one [ViewContexts] key.
     * Resolution: this context's saved choice, else the old
     * global choice if the user ever made one (so upgrading
     * keeps their layout until they toggle a context), else
     * the context's own [default] on a fresh install.
     */
    fun viewMode(context: Context, key: String, default: ViewMode): ViewMode {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY_VIEW_MODE_PREFIX + key, null)
        ViewMode.entries.firstOrNull { it.name == saved }?.let { return it }
        if (prefs.contains(KEY_VIEW_MODE)) return viewMode(context)
        return default
    }

    /** Write the old global mode only (apply-to-all target). */
    fun setViewMode(context: Context, mode: ViewMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VIEW_MODE, mode.name)
            .apply()
    }

    /**
     * V1.4.3: persist a toggle for one context. Normally only
     * that context's key is written; while "Apply view to all"
     * is ticked the same mode is written to every context key
     * plus the global fallback, so every screen follows.
     */
    fun setViewMode(context: Context, key: String, mode: ViewMode) {
        val editor = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
        if (applyViewToAll(context)) {
            editor.putString(KEY_VIEW_MODE, mode.name)
            ViewContexts.ALL.forEach {
                editor.putString(KEY_VIEW_MODE_PREFIX + it, mode.name)
            }
        }
        editor.putString(KEY_VIEW_MODE_PREFIX + key, mode.name)
        editor.apply()
    }

    /**
     * V1.4.3: Browse ⋮ "Apply view to all" tick — OFF by
     * default (per-context modes). Ticking it alone rewrites
     * nothing; the next List/Grid toggle anywhere applies to
     * every context (see [setViewMode] with a key).
     */
    fun applyViewToAll(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_APPLY_VIEW_TO_ALL, false)

    /**
     * V1.5.20 upgrade migration, run once: clear the orphaned
     * "Apply view to all" flag (its only switch was removed
     * in V1.5.19 while the flag stayed honoured, so a tick
     * from before made every List/Grid change apply
     * everywhere with no way to untick). Per-context view
     * modes themselves are kept exactly as stored.
     */
    fun migrateV1520(context: Context) {
        val prefs = context.getSharedPreferences(
            PREFS, Context.MODE_PRIVATE
        )
        if (prefs.getBoolean(KEY_V1520_MIGRATED, false)) return
        prefs.edit()
            .putBoolean(KEY_APPLY_VIEW_TO_ALL, false)
            .putBoolean(KEY_V1520_MIGRATED, true)
            .apply()
    }

    /** V1.5.20: auto PiP on Home while video plays. */
    fun autoPip(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUTO_PIP, true)

    fun setAutoPip(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUTO_PIP, enabled)
            .apply()
    }

    fun setApplyViewToAll(context: Context, applyToAll: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_APPLY_VIEW_TO_ALL, applyToAll)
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
     * V1.5.0 migration: background play is ON by default for both
     * video and audio. The old V1.0.5 key ("background_video",
     * default OFF) is kept readable: [backgroundVideo] now
     * defaults to TRUE when the key was never written, while an
     * explicit saved OFF (user toggled it off pre-V1.5.0) is
     * still respected, because getBoolean returns the stored
     * value whenever the key exists. Users who never touched
     * the old toggle therefore flip from pause-on-leave to
     * keep-playing — that is the intended new default.
     */
    fun backgroundVideo(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_BACKGROUND_VIDEO, true)

    fun setBackgroundVideo(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BACKGROUND_VIDEO, enabled)
            .apply()
    }

    /**
     * V1.5.0: unified background play (video + audio), toggled
     * from the player's ⋮ menu, ON by default. Resolution: the
     * new key if written, else the migrated [backgroundVideo]
     * value above (so a pre-V1.5.0 explicit OFF carries over).
     * OFF pauses playback when leaving the player screen or
     * backgrounding the app, for audio as well as video.
     */
    fun backgroundPlay(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_BACKGROUND_PLAY)) {
            return prefs.getBoolean(KEY_BACKGROUND_PLAY, true)
        }
        return backgroundVideo(context)
    }

    fun setBackgroundPlay(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_BACKGROUND_PLAY, enabled)
            // Keep the legacy key in sync so any older reader
            // (or a downgrade) sees the same choice.
            .putBoolean(KEY_BACKGROUND_VIDEO, enabled)
            .apply()
    }

    /**
     * V1.5.0: audio continue-play, ON by default (auto-advance
     * to the next track at track end, the pre-V1.5.0 behavior).
     * OFF pauses at the end of each audio track instead of
     * auto-advancing; manual Next still works. Enforced in
     * PlaybackService via ExoPlayer.pauseAtEndOfMediaItems.
     */
    fun continuePlay(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_CONTINUE_PLAY, true)

    fun setContinuePlay(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_CONTINUE_PLAY, enabled)
            .apply()
    }

    /**
     * V1.5.0: resume saved position, ON by default (the
     * pre-V1.5.0 behavior). OFF starts every track from the
     * beginning and never seeks to a saved position; positions
     * keep being saved, so turning it back on resumes again.
     */
    fun resumePosition(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_RESUME_POSITION, true)

    fun setResumePosition(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_RESUME_POSITION, enabled)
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

    /** V1.5.22 legacy; migrated into leftTab. */
    fun cmdTabReplacesRecent(context: Context): Boolean =
        leftTab(context) == LeftTab.CMD

    fun setCmdTabReplacesRecent(context: Context, enabled: Boolean) {
        setLeftTab(context, if (enabled) LeftTab.CMD else LeftTab.RECENT)
    }

    /** V1.5.27 left bottom tab. Default Recent; migrates CMD-replace. */
    fun leftTab(context: Context): LeftTab {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        LeftTab.fromStored(prefs.getString(KEY_LEFT_TAB, null))?.let { return it }
        return if (prefs.getBoolean(KEY_CMD_TAB, false)) LeftTab.CMD else LeftTab.RECENT
    }
    fun setLeftTab(context: Context, tab: LeftTab) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LEFT_TAB, tab.name)
            .putBoolean(KEY_CMD_TAB, tab == LeftTab.CMD).apply()
    }
    fun dualStart(context: Context): DualStart =
        DualStart.fromStored(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DUAL_START, null))
    fun setDualStart(context: Context, start: DualStart) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DUAL_START, start.name).apply()
    }
    fun dualDir(context: Context, pane: Int): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(if (pane==0) KEY_DUAL_DIR_A else KEY_DUAL_DIR_B, null)
    fun setDualDir(context: Context, pane: Int, path: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(if (pane==0) KEY_DUAL_DIR_A else KEY_DUAL_DIR_B, path).apply()
    }

    /** V1.5.23: adb auto-reconnect on CMD open. Default on. */
    fun adbAutoReconnect(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ADB_AUTO, true)

    fun setAdbAutoReconnect(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ADB_AUTO, enabled).apply()
    }

    fun setToolsTabPinned(context: Context, pinned: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_PIN_TOOLS_TAB, pinned)
            .apply()
    }

    /**
     * V1.5.15: Browse-home tile order (long-press drag on a
     * category tile). Stored as joined tile ids; resolution
     * (unknown/missing tiles) lives in [CategoryOrder].
     */
    fun categoryOrder(context: Context): List<String> =
        CategoryOrder.resolve(
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CATEGORY_ORDER, null)
        )

    fun setCategoryOrder(context: Context, ids: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CATEGORY_ORDER, CategoryOrder.serialize(ids))
            .apply()
    }

    fun resetCategoryOrder(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_CATEGORY_ORDER)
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
