package com.hizvoice.filemanger.ui.browse

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.PillItem
import com.hizvoice.filemanger.ui.components.dragSelectKey
import com.hizvoice.filemanger.ui.components.dragSelectList
import com.hizvoice.filemanger.ui.components.PillButton
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.webkit.MimeTypeMap
import com.hizvoice.filemanger.ui.components.FilesBackHandler as BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SdCard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import kotlinx.coroutines.withTimeoutOrNull
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.hizvoice.filemanger.data.CategoryOrder
import com.hizvoice.filemanger.data.FileCategory
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.MediaStoreRepository
import com.hizvoice.filemanger.data.MenuStyle
import com.hizvoice.filemanger.data.Subcategories
import com.hizvoice.filemanger.data.Permissions
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.SortOrder
import com.hizvoice.filemanger.data.StorageInfo
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.archive.ArchiveSupport
import com.hizvoice.filemanger.heavy.KitchenActions
import com.hizvoice.filemanger.ui.heavy.KitchenActionSheet
import com.hizvoice.filemanger.heavy.ScriptRunner
import com.hizvoice.filemanger.ui.heavy.ScriptRunSheet
// TASK-C: AXML magic detection + home-screen shortcuts.
import com.hizvoice.filemanger.archive.Axml
import com.hizvoice.filemanger.system.HomeShortcuts
import com.hizvoice.filemanger.rom.PayloadBin
import com.hizvoice.filemanger.root.RootFiles
import com.hizvoice.filemanger.root.RootShell
import com.hizvoice.filemanger.ui.components.FileLeadingVisual
import com.hizvoice.filemanger.ui.components.OperationProgressDialog
import com.hizvoice.filemanger.ui.components.rememberOperationProgress
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import com.hizvoice.filemanger.ui.player.isMediaFile
import com.hizvoice.filemanger.ui.share.copyPathToClipboard
import com.hizvoice.filemanger.ui.share.shareFilesDirect
import com.hizvoice.filemanger.ui.tools.BatchRenameDialog
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import com.hizvoice.filemanger.ui.tools.ChecksumDialog
import com.hizvoice.filemanger.ui.tools.CreateArchiveDialog
import com.hizvoice.filemanger.tasks.BackgroundTasks
import com.hizvoice.filemanger.tasks.TaskProgressDialog
import com.hizvoice.filemanger.tasks.TaskStatus
import com.hizvoice.filemanger.tasks.rememberNotificationGate
import com.hizvoice.filemanger.ui.tools.PermissionEditorDialog
import com.hizvoice.filemanger.ui.tools.SplitMergeDialog
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Browse (V0.1.6):
 * - Top ⋮ opens a bottom sheet: Sort by chips (Name / Newest / Largest,
 *   persisted) + Settings. File/folder ⋮ opens a chip-grid action sheet
 *   with text-only chips (no icons).
 * - Categories grid + FTP chip (opens the FTP screen)
 * - MediaStore-backed categories / Search (deep media counts right).
 *   Recent moved to its own tab (RecentScreen).
 * - Per-file overflow menu: Open with, Copy, Move, Select, Share (files
 *   only — folders dropped Share), Rename, Delete, Properties; clipboard
 *   with Paste bar + progress. Rows show only the ⋮ button.
 * - APK tap installs via the system installer; missing Install-unknown-
 *   apps permission routes to its system settings page first.
 * - Back-gesture ladder; bottom bar hides on scroll down, returns on up
 */
/** V1.5.1 navigation-history entry: the exact Browse state
 * (folder + category + search query) Back should return to. */
private data class BrowseNavState(
    val dir: File,
    val category: FileCategory?,
    val query: String
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowseScreen(
    handlers: OpenHandlers,
    onBarVisibilityChange: (Boolean) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenSystem: (String) -> Unit = {},
    jumpDir: File? = null,
    onJumpConsumed: () -> Unit = {},
    // V1.4.2 Open file location: jump to parent + highlight file.
    jumpFile: File? = null,
    onJumpFileConsumed: () -> Unit = {},
    // V1.4.1 Dev tab request: legacy "root" (V1.5.1 root
    // browsing is the Root bottom tab; nothing sends this now,
    // kept as a harmless fallback).
    openRequest: String? = null,
    onOpenRequestConsumed: () -> Unit = {},
    // V1.5.0: Browse bottom-tab re-tap. FilesApp bumps this
    // nonce; each bump is one Back step (up one folder, or the
    // equivalent ladder step in category/search/selection).
    retapBackNonce: Int = 0,
    // V1.4.3: Dev is opt-in as a bottom tab (default off); the
    // top ⋮ sheet opens it and carries the pin toggle.
    onOpenTools: () -> Unit = {},
    toolsTabPinned: Boolean = false,
    onToolsTabPinnedChange: (Boolean) -> Unit = {},
    // V1.5.1 Root tab: start at "/" with no categories home;
    // Back at "/" falls through to FilesApp (back to Browse).
    startAtRoot: Boolean = false,
    // V1.5.3: Move to Vault (selection bar, pill menu, chip
    // sheet, Bookmarks) — FilesApp owns the vault overlay so a
    // locked/not-set-up vault prompts first, then completes.
    onMoveToVault: (List<File>) -> Unit = {},
    // V1.5.3: false while a viewer/tool overlay covers Browse
    // (player, photo, vault, …): Browse's BackHandler must not
    // compete with the overlay's, or one Back could unwind the
    // folder/category underneath instead of closing the viewer.
    inputEnabled: Boolean = true,
    // V1.5.3: bumped by FilesApp after an overlay mutated files
    // (vault move, player/photo delete + undo) so the list
    // underneath refreshes instead of showing stale entries.
    externalRefreshNonce: Int = 0
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    // V1.5.15: delete-to-trash / permanent-delete progress.
    val operationProgress = rememberOperationProgress()

    var refreshKey by remember { mutableIntStateOf(0) }
    val volumes = remember(refreshKey) { FileRepository.storageVolumes(context) }
    val internalRoot = volumes.firstOrNull()?.root ?: FileRepository.internalStorageRoot()
    val roots = remember(volumes) { volumes.map { it.root } }

    var currentDir by remember {
        mutableStateOf(if (startAtRoot) File("/") else internalRoot)
    }
    var query by remember { mutableStateOf("") }
    var searchExpanded by remember { mutableStateOf(false) }
    var categoryFilter by remember { mutableStateOf<FileCategory?>(null) }
    // V1.5.0: APKs category tabs — APK files (the category list)
    // / Installed apps (the old App manager, embedded). Only
    // meaningful while categoryFilter == APKS; reset below when
    // the category changes so re-entering APKs starts on files.
    var apkInstalledTab by remember { mutableStateOf(false) }
    // V1.5.1 navigation history: opening a folder from a
    // category/search/home (or selecting a category) pushes the
    // previous state, so Back returns to that category/search/
    // home instead of the folder's parent. Jump entries
    // (jumpDir/jumpFile/openRequest) clear the stack — they land
    // from outside Browse and own no history.
    val navHistory = remember { mutableStateListOf<BrowseNavState>() }
    fun pushHistory() {
        val state = BrowseNavState(currentDir, categoryFilter, query)
        if (navHistory.lastOrNull() == state) return
        while (navHistory.size >= 50) navHistory.removeAt(0)
        navHistory.add(state)
    }
    // After an explicit clear (category/query X), drop a history
    // top that now equals the current state, so Back at home
    // exits instead of popping a no-visible-change entry.
    fun pruneHistoryTopIfCurrent() {
        if (navHistory.lastOrNull() ==
            BrowseNavState(currentDir, categoryFilter, query)
        ) {
            navHistory.removeAt(navHistory.lastIndex)
        }
    }
    // V1.0.8: extract "Open" jumps Browse to the extracted folder.
    LaunchedEffect(jumpDir?.absolutePath) {
        if (jumpDir != null) {
            navHistory.clear()
            currentDir = jumpDir
            onJumpConsumed()
        }
    }
    var highlightPath by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(jumpFile?.absolutePath) {
        if (jumpFile != null) {
            navHistory.clear()
            categoryFilter = null
            query = ""
            searchExpanded = false
            currentDir = jumpFile.parentFile ?: internalRoot
            highlightPath = jumpFile.absolutePath
            onJumpFileConsumed()
        }
    }
    var sort by remember { mutableStateOf(Settings.sortOrder(context)) }
    // V1.4.3 per-context view mode: Browse is three contexts in
    // one screen — search results (LIST default), each category
    // (GRID default: Images/Videos/Audio/Documents/APKs/
    // Archives/Downloads alike) and folder browsing (LIST
    // default). Search wins over category, matching the entries
    // load below. remember(viewContextKey) reloads the mode
    // synchronously when the sub-context switches, so a grid
    // category never flashes into a list folder (or back); the
    // top-bar toggle and ⋮ View chips persist only this key
    // (or every key while "Apply view to all" is ticked).
    val viewContextKey = when {
        query.isNotBlank() -> ViewContexts.SEARCH
        categoryFilter != null -> ViewContexts.category(categoryFilter!!)
        else -> ViewContexts.BROWSE_FOLDERS
    }
    val viewContextDefault = when {
        query.isNotBlank() -> ViewMode.LIST
        categoryFilter != null -> ViewMode.GRID
        else -> ViewMode.LIST
    }
    var viewMode by remember(viewContextKey) {
        mutableStateOf(
            Settings.viewMode(context, viewContextKey, viewContextDefault)
        )
    }
    // V1.5.19: Menu style quick switch in the top ⋮ sheet.
    // Same persisted setting as Settings -> Menu style; Browse
    // leaves composition while Settings is open, so this
    // re-reads on return and the two stay in sync both ways.
    var menuStyle by remember {
        mutableStateOf(Settings.menuStyle(context))
    }
    // V1.0: hidden files off by default; Settings toggle reveals them.
    // Browse leaves composition while Settings is open, so this re-reads
    // the preference when the user comes back.
    val showHidden = remember { Settings.showHidden(context) }
    // V1.0.3: root mode (Settings toggle, grant-checked there).
    // Re-read on return from Settings like showHidden.
    val rootEnabled = remember { Settings.rootEnabled(context) }
    var showTopSheet by remember { mutableStateOf(false) }

    fun setSort(order: SortOrder) {
        sort = order
        Settings.setSortOrder(context, order)
    }
    var subcategory by remember { mutableStateOf<String?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }
    var shareFiles by remember { mutableStateOf<List<File>?>(null) }
    val selected = remember { mutableStateListOf<File>() }
    // Drag-select (V1.2.0): selection snapshot captured when a
    // long-press drag starts; every range update is recomputed from
    // it (snapshot + range, or snapshot - range when the anchor was
    // already selected), so sliding back restores items.
    var dragSnapshot by remember { mutableStateOf<List<File>>(emptyList()) }
    // Floating selection bar slide: 0dp = fully shown, 96dp = hidden
    // below the bottom edge (AnimatedVisibility's ColumnScope
    // overload clashes inside the list Box, so animate the offset).
    val selectionBarOffset by animateDpAsState(
        targetValue = if (selected.isNotEmpty()) 0.dp else 96.dp,
        label = "selectionBarOffset"
    )

    // Clipboard for Copy / Move -> Paste
    var clipboard by remember { mutableStateOf<List<File>>(emptyList()) }
    var clipboardMove by remember { mutableStateOf(false) }
    // V1.2.0: paste runs in BackgroundTasks (app scope + foreground
    // service). Before, Hide only hid the dialog — the job lived in
    // this composition, so leaving Browse/tab-switching cancelled
    // the copy and there was no Cancel in the notification. Now
    // Hide truly backgrounds it; returning to Browse reattaches
    // to a still-running paste and shows its progress again.
    val withNotifications = rememberNotificationGate()
    var pasteTaskId by remember {
        mutableStateOf(BackgroundTasks.findRunning("paste:")?.id)
    }
    var pasteHandledTaskId by remember { mutableStateOf<Long?>(null) }
    val pasteTask = pasteTaskId?.let { BackgroundTasks.tasks[it] }

    var renameTarget by remember { mutableStateOf<FileEntry?>(null) }
    // V1.0.5: floating pill menu target (⋮ tap) + full chip sheet
    // target (pill's More). Long-press starts drag-select.
    var pillEntry by remember { mutableStateOf<FileEntry?>(null) }
    var sheetEntry by remember { mutableStateOf<FileEntry?>(null) }
    var deleteTargets by remember { mutableStateOf<List<File>?>(null) }
    // V1.0.3: root-path items that could not move to the Recycle
    // Bin (e.g. /sys pseudo-files) wait here for the explicit
    // permanent-delete confirmation.
    var permanentDeleteTargets by remember { mutableStateOf<List<File>?>(null) }
    var propertiesTarget by remember { mutableStateOf<FileEntry?>(null) }
    var showNewFolder by remember { mutableStateOf(false) }
    var extractTarget by remember { mutableStateOf<FileEntry?>(null) }
    // V1.0.8 developer tools targets
    var checksumTarget by remember { mutableStateOf<File?>(null) }
    var compareFirst by remember { mutableStateOf<File?>(null) }
    var compressSources by remember { mutableStateOf<List<File>?>(null) }
    var batchRenameTargets by remember { mutableStateOf<List<File>?>(null) }
    var splitMergeTarget by remember { mutableStateOf<File?>(null) }
    var showBookmarks by remember { mutableStateOf(false) }
    // Bookmarks shares this composition; if its toggle ran with
    // "Apply view to all" ticked, Browse's mode changed under
    // it — re-read on return. (Tab switches dispose Browse, so
    // Recent/Clean toggles are picked up on re-entry anyway.)
    LaunchedEffect(showBookmarks) {
        if (!showBookmarks) {
            viewMode = Settings.viewMode(
                context, viewContextKey, viewContextDefault
            )
        }
    }
    var symlinkTarget by remember { mutableStateOf<FileEntry?>(null) }
    LaunchedEffect(openRequest) {
        when (openRequest) {
            "root" -> {
                navHistory.clear()
                categoryFilter = null; query = ""
                searchExpanded = false
                currentDir = File("/")
                onOpenRequestConsumed()
            }
        }
    }
    var permissionTarget by remember { mutableStateOf<File?>(null) }
    var showSelectionTools by remember { mutableStateOf(false) }
    var selectionKitchenFile by remember { mutableStateOf<File?>(null) }
    var selectionScriptFile by remember { mutableStateOf<File?>(null) }
    // A paste reattached on tab return stays hidden (the user
    // already hid it); the notification is its progress display.
    var pasteHidden by remember { mutableStateOf(pasteTaskId != null) }

    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    // V1.0.1: entries/loadedKey are screen-local remember state, so
    // they reset whenever Browse leaves composition; without the
    // process-lifetime BrowseEntriesCache (bottom of this file) every
    // return rendered entries=emptyList() as "Nothing here" until the
    // load landed. shownEntries only ever holds the list for the
    // exact current key, so a folder can never show the previous
    // folder's files, and "Nothing here" renders only after a load
    // for that key has completed. (Fix ported from the verified
    // counts-fix prep, 2026-12-11.)
    var loadedKey by remember { mutableStateOf<BrowseEntriesKey?>(null) }
    // V1.4.0 crash fix: a failed entries load (MediaStore provider
    // death, OOM materialising 300 rows, a throwing folder walk)
    // used to propagate out of the LaunchedEffect and exit the
    // app — the Audio/Videos/Images "Loading… -> home" crash.
    // Now the failure lands here, keyed to the exact list it
    // belongs to, and renders as an error + Retry instead.
    var entriesError by remember { mutableStateOf<String?>(null) }
    var entriesErrorKey by remember { mutableStateOf<BrowseEntriesKey?>(null) }
    // V1.0.1: start from the persisted counts so the grid shows real
    // numbers instantly (cold start and returns from the player); the
    // recount below refreshes silently. countsLoaded only gates the
    // very first load, which shows "…" instead of a false "0 files".
    var categoryCounts by remember {
        mutableStateOf(Settings.cachedCategoryCounts(context) ?: emptyMap())
    }
    var countsLoaded by remember { mutableStateOf(categoryCounts.isNotEmpty()) }
    var categorySizes by remember {
        mutableStateOf(Settings.cachedCategorySizes(context) ?: emptyMap())
    }

    LaunchedEffect(categoryFilter) {
        subcategory = null
        if (categoryFilter != FileCategory.APKS) {
            apkInstalledTab = false
        }
    }
    // State, not a plain val: granting All Files Access in system
    // Settings must drop the banner and refresh counts on return
    // (the ON_RESUME observer below re-checks). entriesKey carries
    // hasAccess, so flipping it also reloads the entry list.
    var hasAccess by remember { mutableStateOf(Permissions.hasAllFilesAccess()) }
    // Root tab has no home: categories/storage cards never show
    // there, even if the user navigates to internal storage.
    // V1.5.34 SD fix: home is INTERNAL root only. Before,
    // any storage root counted as home, so tapping the SD
    // card set currentDir to the SD root and redrew home —
    // the card showed but never opened. SD root now opens
    // as a normal folder (path header + Up arrow).
    val atHome = !startAtRoot && query.isBlank() &&
        categoryFilter == null &&
        currentDir.absolutePath == internalRoot.absolutePath

    // One key captures every input the entries load depends on, so
    // the cache lookup, the load effect and the "loaded" flag can
    // never disagree about which list is current. Sort, the hidden
    // toggle, the mounted roots and the access grant are all in the
    // key: changing any of them is a different list, never a stale
    // one shown as current.
    val entriesKey = BrowseEntriesKey(
        folderPath = currentDir.absolutePath,
        query = query,
        category = categoryFilter,
        sort = sort,
        showHidden = showHidden,
        hasAccess = hasAccess,
        rootsKey = roots.joinToString("|") { it.absolutePath },
        rootEnabled = rootEnabled
    )
    val cachedEntries = BrowseEntriesCache.get(entriesKey)
    // The load error for this exact key only; an error recorded
    // for a previous folder/category never leaks into this one.
    val currentEntriesError =
        if (entriesErrorKey == entriesKey) entriesError else null
    // True once any load for this exact key has completed — either
    // in this composition (loadedKey) or earlier in this process
    // (cache hit). Only then may an empty list read "Nothing here".
    // A failed load also counts as loaded: it renders the error +
    // Retry, never "Loading…" forever.
    val entriesLoaded = loadedKey == entriesKey || cachedEntries != null ||
        currentEntriesError != null
    val allShownEntries =
        if (loadedKey == entriesKey) entries else cachedEntries ?: emptyList()
    // V1.1.0 subcategory source tabs filter the category list only;
    // selection/pill/grid all read the filtered list.
    val shownEntries = if (categoryFilter != null) {
        Subcategories.filter(allShownEntries, subcategory)
    } else {
        allShownEntries
    }

    fun showMessage(message: String) {
        scope.launch { snackbarHostState.showSnackbar(message) }
    }

    fun refresh() {
        // refresh() runs only after a mutation (paste / rename /
        // delete), and a mutation can change any list — folder,
        // category or search — so drop every cached list. The
        // current list stays on screen via entries/loadedKey until
        // the reload lands; no other view can serve a pre-mutation
        // list afterwards.
        BrowseEntriesCache.clear()
        FolderStatsCache.clear()
        refreshKey++
    }

    // Paste terminal handling: refresh either way (the folder
    // changed under the user); snackbar only when the dialog was
    // not hidden — hidden completion is the notification's job.
    LaunchedEffect(pasteTask?.id, pasteTask?.status) {
        val task = pasteTask ?: return@LaunchedEffect
        if (task.isRunning || pasteHandledTaskId == task.id) {
            return@LaunchedEffect
        }
        pasteHandledTaskId = task.id
        clipboard = emptyList()
        selected.clear()
        refresh()
        if (!pasteHidden) {
            showMessage(
                when (task.status) {
                    TaskStatus.SUCCEEDED ->
                        task.resultMessage ?: "Paste done"
                    TaskStatus.CANCELLED -> "Paste cancelled"
                    TaskStatus.FAILED ->
                        "Paste failed: ${task.resultMessage}"
                    TaskStatus.RUNNING -> return@LaunchedEffect
                }
            )
        }
        pasteHidden = false
    }

    // Returning from system Settings after granting (or revoking)
    // All Files Access: re-check on resume and, only if it changed,
    // refresh so the banner, category counts/sizes and entries
    // update immediately instead of staying at their pre-permission
    // values (category tiles stuck at "0 files · 0 B"). Changed-only
    // also means the observer's initial ON_RESUME dispatch and
    // ordinary resumes trigger no reload, so no refresh loop.
    val lifecycleOwner = LocalLifecycleOwner.current
    val hasAccessNow by rememberUpdatedState(hasAccess)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val granted = Permissions.hasAllFilesAccess()
                if (granted != hasAccessNow) {
                    hasAccess = granted
                    FolderStatsCache.clear()
                    refreshKey++
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Silent background refresh: the cached list for this key (if
    // any) stays on screen until the fresh one lands, then swaps in
    // and re-caches. entriesKey already carries currentDir / query /
    // sort / categoryFilter / roots / showHidden / hasAccess.
    LaunchedEffect(entriesKey, refreshKey) {
        try {
            val fresh = withContext(Dispatchers.IO) {
                when {
                    query.isNotBlank() -> {
                        val fromStore = MediaStoreRepository.search(context, query, showHidden = showHidden)
                        val fromWalk = roots.flatMap { FileRepository.search(it, query, showHidden = showHidden) }
                        (fromStore + fromWalk).distinctBy { it.file.absolutePath }
                    }
                    categoryFilter != null -> {
                        val fromStore = MediaStoreRepository.category(context, categoryFilter!!, showHidden = showHidden)
                        val list = fromStore.ifEmpty {
                            FileRepository.filesByCategory(roots, categoryFilter!!, sort, showHidden = showHidden)
                        }
                        FileRepository.sortEntries(list, sort)
                            .distinctBy { it.file.absolutePath }
                    }
                    else -> RootFiles.listDirSmart(currentDir, sort, showHidden, rootEnabled, roots)
                }
            }
            BrowseEntriesCache.put(entriesKey, fresh)
            entries = fresh
            loadedKey = entriesKey
            entriesError = null
            entriesErrorKey = null
        } catch (e: CancellationException) {
            // Leaving the screen / a newer key superseding this
            // load is not an error and must stay cancellable.
            throw e
        } catch (t: Throwable) {
            // V1.4.0: never crash, never spin on "Loading…".
            // With no cached list for this key the list is empty
            // and the error + Retry renders; with a cached list
            // the good list stays on screen and the error renders
            // above it (a failed silent refresh must not wipe it).
            if (BrowseEntriesCache.get(entriesKey) == null &&
                loadedKey != entriesKey
            ) {
                entries = emptyList()
                loadedKey = entriesKey
            }
            entriesError = "Couldn't load this list " +
                "(${t.javaClass.simpleName}" +
                (t.message?.takeIf { it.isNotBlank() }
                    ?.let { ": ${it.take(120)}" } ?: "") + ")"
            entriesErrorKey = entriesKey
        }
    }
    LaunchedEffect(refreshKey, showHidden) {
        try {
            val (freshCounts, freshSizes) = withContext(Dispatchers.IO) {
                val fromStore = MediaStoreRepository.countsAndSizes(context, showHidden)
                if (fromStore.values.all { it.first == 0 }) {
                    FileRepository.categoryCounts(roots, showHidden = showHidden) to
                        FileRepository.categorySizes(roots, showHidden = showHidden)
                } else {
                    fromStore.mapValues { it.value.first } to
                        fromStore.mapValues { it.value.second }
                }
            }
            categoryCounts = freshCounts
            categorySizes = freshSizes
            countsLoaded = true
            Settings.setCachedCategoryCounts(context, freshCounts)
            Settings.setCachedCategorySizes(context, freshSizes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Keep the cached/persisted counts on failure (V1.4.0):
            // stale numbers beat a crash or tiles stuck on "…".
            countsLoaded = true
        }
    }

    // ---- Back-gesture ladder -------------------------------------------
    // One Back step, shared by the Back gesture and the V1.5.0
    // Browse-tab re-tap: pill -> Installed apps tab -> search ->
    // selection -> query -> navigation history -> category -> up
    // one folder. (V1.5.1: query clears before history so a
    // search typed inside a folder unwinds to that folder first;
    // history pops before category/folder-up so category ->
    // folder -> Back returns to the category, not the parent.)
    // At home every branch is false, so re-tap there is a no-op
    // and can never exit the app. On the Root tab at "/" the
    // same holds, so Back falls through to FilesApp -> Browse.
    fun navigateUp() {
        val parent = currentDir.parentFile
        currentDir = when {
            parent == null ->
                if (startAtRoot) File("/") else internalRoot
            // Up from an SD root goes home, not /storage.
            roots.any {
                it.absolutePath == currentDir.absolutePath &&
                    it.absolutePath != internalRoot.absolutePath
            } && !rootEnabled -> internalRoot
            // Root browsing walks up through /sys, /data, … to "/".
            rootEnabled -> parent
            roots.none { currentDir.absolutePath.startsWith(it.absolutePath) } ->
                internalRoot
            else -> parent
        }
        // The up-arrow path: if history's top is exactly where
        // we just landed, it is spent — drop it so the next Back
        // does not pop a no-visible-change entry.
        pruneHistoryTopIfCurrent()
    }
    fun goBackOne() {
        when {
            pillEntry != null -> pillEntry = null
            apkInstalledTab -> apkInstalledTab = false
            searchExpanded -> searchExpanded = false
            selected.isNotEmpty() -> selected.clear()
            query.isNotBlank() -> query = ""
            navHistory.isNotEmpty() -> {
                // Pop to the previous state, skipping entries
                // that already equal the current one.
                while (navHistory.isNotEmpty()) {
                    val prev = navHistory.removeAt(navHistory.lastIndex)
                    if (prev != BrowseNavState(
                            currentDir, categoryFilter, query
                        )
                    ) {
                        currentDir = prev.dir
                        categoryFilter = prev.category
                        query = prev.query
                        searchExpanded = false
                        break
                    }
                }
            }
            categoryFilter != null -> categoryFilter = null
            !atHome &&
                !(startAtRoot && currentDir.absolutePath == "/") ->
                navigateUp()
        }
    }
    val canGoBack = pillEntry != null || apkInstalledTab ||
        searchExpanded || selected.isNotEmpty() ||
        categoryFilter != null || query.isNotBlank() ||
        navHistory.isNotEmpty() ||
        (!atHome && !(startAtRoot && currentDir.absolutePath == "/"))
    BackHandler(enabled = canGoBack && inputEnabled) { goBackOne() }
    // V1.5.0: Browse tab re-tap = one Back step (up one folder
    // in folder browsing). The nonce lives in FilesApp and
    // survives Browse leaving composition (tab switch, Settings,
    // player), so only a change seen by THIS composition counts
    // — returning to Browse must not fire a stale re-tap.
    var lastExternalRefreshNonce by remember {
        mutableIntStateOf(externalRefreshNonce)
    }
    LaunchedEffect(externalRefreshNonce) {
        if (externalRefreshNonce != lastExternalRefreshNonce) {
            lastExternalRefreshNonce = externalRefreshNonce
            refresh()
        }
    }
    var lastRetapNonce by remember {
        mutableIntStateOf(retapBackNonce)
    }
    LaunchedEffect(retapBackNonce) {
        if (retapBackNonce != lastRetapNonce) {
            lastRetapNonce = retapBackNonce
            goBackOne()
        }
    }

    // ---- Auto-hide bottom bar on scroll --------------------------------
    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    // V1.4.2 Open location: scroll the highlighted file into
    // view once its folder list has loaded (header items shift
    // the index a little; the highlight makes it findable).
    LaunchedEffect(highlightPath, shownEntries, viewMode) {
        val path = highlightPath ?: return@LaunchedEffect
        val index = shownEntries.indexOfFirst { it.file.absolutePath == path }
        if (index >= 0) {
            val item = if (viewMode == ViewMode.GRID) index / 3 else index
            runCatching { listState.animateScrollToItem(item) }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { (index, offset) ->
                if (listState.isScrollInProgress) {
                    // V1.0.5: scrolling dismisses the pill menu.
                    pillEntry = null
                    // Reached the very top by scrolling: the bar
                    // belongs back (direction-consistent, and a
                    // short list can never strand it hidden).
                    if (index == 0 && offset == 0) {
                        onBarVisibilityChange(true)
                    }
                }
            }
    }
    // Entering this tab always starts with the bar shown (it
    // may have been hidden on the previous tab / a long list;
    // a short list here might offer no scroll to bring it back).
    LaunchedEffect(Unit) { onBarVisibilityChange(true) }
    // V1.5.4 tab-bar show/hide, strictly by scroll direction.
    // The old snapshotFlow compared firstVisibleItem index/offset,
    // but hiding/showing the bar resizes this list's viewport
    // (Scaffold bottomBar), which itself moves the first visible
    // item -- so the bar could flip itself back, pop in at the
    // end of the list and cover the last file. Nested-scroll
    // deltas only come from the user's finger/fling, never from
    // a layout resize, so the feedback loop cannot happen:
    // content moving up (delta < 0, scrolling down) hides the
    // bar, content moving down (delta > 0, scrolling up) shows
    // it, and only after ~48px accumulated in one direction so
    // jitter / end-of-list overscroll never toggles it. Nothing
    // is consumed (Offset.Zero): the list scrolls exactly as
    // before, drag-select included.
    val tabBarScrollConnection = remember {
        object : NestedScrollConnection {
            private var accumulated = 0f
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                val dy = available.y
                if (dy != 0f) {
                    if ((accumulated > 0f && dy < 0f) ||
                        (accumulated < 0f && dy > 0f)
                    ) accumulated = 0f
                    accumulated += dy
                    when {
                        accumulated <= -48f -> {
                            accumulated = 0f
                            onBarVisibilityChange(false)
                        }
                        accumulated >= 48f -> {
                            accumulated = 0f
                            onBarVisibilityChange(true)
                        }
                    }
                }
                return Offset.Zero
            }
        }
    }

    fun openEntry(entry: FileEntry) {
        if (entry.isDirectory) {
            // Push the category/search/home we came from, then
            // land in the folder itself (query cleared, or the
            // search results would keep winning over the folder).
            pushHistory()
            currentDir = entry.file
            categoryFilter = null
            query = ""
            searchExpanded = false
        } else if (rootEnabled && RootFiles.needsRoot(entry.file, roots)) {
            // Protected file: copy to cache with root first, then
            // open the readable copy (built-in viewers read Files
            // directly and would fail on the protected original).
            scope.launch {
                val copy = withContext(Dispatchers.IO) { RootFiles.copyToCache(context, entry.file) }
                if (copy != null) {
                    openFile(context, FileEntry(copy), handlers, { infoMessage = it }, listOf(copy))
                } else {
                    infoMessage = "Could not read ${entry.name} with root."
                }
            }
        } else {
            // Queue = this list's media files in displayed order.
            val mediaQueue = shownEntries.filter { !it.isDirectory && isMediaFile(it.file) }
                .map { it.file }
            val imageQueue = shownEntries.filter {
                !it.isDirectory &&
                    com.hizvoice.filemanger.ui.reader.isImageFile(it.file)
            }.map { it.file }
            openFile(
                context, entry, handlers, { infoMessage = it },
                mediaQueue, imageQueue
            )
        }
    }

    fun openWithReadable(entry: FileEntry) {
        // Installing an APK needs Install-unknown-apps; route to its
        // system page instead of letting the installer fail silently.
        if (entry.extension == "apk" && !Permissions.canInstallUnknownApps(context)) {
            infoMessage = "Allow Files to install unknown apps, then tap the APK again."
            context.startActivity(Permissions.installUnknownAppsIntent(context))
            return
        }
        try {
            val uri = FileProvider.getUriForFile(
                context, "${context.packageName}.fileprovider", entry.file
            )
            val mime = context.contentResolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(entry.extension)
                ?: "*/*"
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Open with"))
        } catch (_: ActivityNotFoundException) {
            infoMessage = "No app found to open ${entry.name}."
        } catch (_: IllegalArgumentException) {
            infoMessage = "Cannot open ${entry.name} from this location."
        }
    }

    fun openWith(entry: FileEntry) {
        if (entry.isDirectory) { openEntry(entry); return }
        if (rootEnabled && RootFiles.needsRoot(entry.file, roots)) {
            scope.launch {
                val copy = withContext(Dispatchers.IO) { RootFiles.copyToCache(context, entry.file) }
                if (copy != null) openWithReadable(FileEntry(copy))
                else infoMessage = "Could not read ${entry.name} with root."
            }
            return
        }
        openWithReadable(entry)
    }

    /** Share entry point: protected files are copied to cache first. */
    fun shareSmart(files: List<File>) {
        val needsCopy = rootEnabled && files.any { !it.isDirectory && RootFiles.needsRoot(it, roots) }
        if (!needsCopy) {
            shareFiles = files
            return
        }
        scope.launch {
            val prepared = withContext(Dispatchers.IO) {
                files.map { file ->
                    if (!file.isDirectory && RootFiles.needsRoot(file, roots)) {
                        RootFiles.copyToCache(context, file)
                    } else {
                        file
                    }
                }
            }
            val ready = prepared.filterNotNull()
            if (ready.isEmpty()) {
                infoMessage = "Could not prepare the selected file(s) for sharing with root."
            } else {
                if (ready.size < files.size) {
                    showMessage("${files.size - ready.size} file(s) could not be read with root")
                }
                shareFiles = ready
            }
        }
    }

    fun startPaste() {
        val sources = clipboard
        if (sources.isEmpty() || pasteTask?.isRunning == true) return
        val move = clipboardMove
        val destDir = currentDir
        val title = (if (move) "Move " else "Copy ") +
            if (sources.size == 1) {
                sources.first().name
            } else {
                "${sources.size} items"
            }
        withNotifications {
            pasteHidden = false
            pasteHandledTaskId = null
            pasteTaskId = BackgroundTasks.start(
                context = context,
                title = title,
                key = "paste:" + destDir.absolutePath
            ) { handle ->
                // Root engine when any source or the destination
                // needs the root shell; plain engine otherwise.
                val useRoot = rootEnabled &&
                    (sources.any { RootFiles.needsRoot(it, roots) } ||
                        RootFiles.destNeedsRoot(destDir, roots))
                if (useRoot) {
                    RootFiles.pasteRoot(
                        sources, destDir, move, roots, rootEnabled
                    ) { name, doneBytes, totalBytes ->
                        handle.progress(name, doneBytes, totalBytes)
                    }
                } else {
                    pasteFiles(sources, destDir, move) { progress ->
                        handle.progress(
                            progress.currentName,
                            progress.copiedBytes,
                            progress.totalBytes
                        )
                    }
                }
            }
        }
    }

    fun rowActions(entry: FileEntry) = RowActions(
        onOpen = { openEntry(entry) },
        onOpenWith = { openWith(entry) },
        onCopy = {
            clipboard = listOf(entry.file); clipboardMove = false
            showMessage("Copied — open a folder and tap Paste")
        },
        onMove = {
            clipboard = listOf(entry.file); clipboardMove = true
            showMessage("Move ready — open the destination and tap Paste")
        },
        onSelect = { if (!selected.contains(entry.file)) selected.add(entry.file) },
        onShare = { shareSmart(listOf(entry.file)) },
        onRename = { renameTarget = entry },
        onDelete = { deleteTargets = listOf(entry.file) },
        onProperties = { propertiesTarget = entry },
        onExtract = { extractTarget = entry },
        onChecksum = { checksumTarget = entry.file },
        onEdit = { handlers.onText(entry.file) },
        onHex = { handlers.onHex(entry.file) },
        onCompare = { compareFirst = entry.file },
        onCompress = { compressSources = listOf(entry.file) },
        onSplitMerge = { splitMergeTarget = entry.file },
        onSymlink = { symlinkTarget = entry },
        // Files and folders alike (V1.2.0): the chip sheet used
        // to gate Bookmark to folders only.
        onBookmark = {
            if (Settings.toggleBookmark(context, entry.file.absolutePath)) {
                showMessage("Bookmarked ${entry.name}")
            } else {
                showMessage("Bookmark removed")
            }
        },
        onCopyPath = { copyPathToClipboard(context, entry.file.absolutePath) },
        // TASK-C
        onAddToHome = {
            showMessage(HomeShortcuts.requestPin(context, entry.file))
        },
        onMoveToVault = {
            selected.clear()
            pillEntry = null
            onMoveToVault(listOf(entry.file))
        },
        onTerminalHere = {
            val dir = if (entry.isDirectory) entry.file else entry.file.parentFile
            onOpenSystem("terminal:" + (dir?.absolutePath ?: "/sdcard/Download"))
        },
        onOpenLocation = {
            pushHistory()
            categoryFilter = null
            query = ""
            searchExpanded = false
            currentDir = entry.file.parentFile ?: internalRoot
            highlightPath = entry.file.absolutePath
        }
    )

    // Selection-bar Bookmark (V1.2.0): pins every selected file /
    // folder not already pinned; if all are pinned, unpins them.
    fun bookmarkSelected() {
        val paths = selected.map { it.absolutePath }
        if (paths.isEmpty()) return
        val (added, removed) = Settings.toggleBookmarks(context, paths)
        showMessage(
            when {
                removed > 0 ->
                    "Bookmark removed from $removed item(s)"
                added == paths.size ->
                    "Bookmarked $added item(s)"
                else ->
                    "Bookmarked $added item(s), " +
                        "${paths.size - added} already pinned"
            }
        )
        selected.clear()
    }

    // Drag-select range application, shared by the main list and the
    // search-results list (both show shownEntries).
    val onDragSelectRange: (IntRange, Boolean) -> Unit = { range, select ->
        val rangeFiles = range.mapNotNull { shownEntries.getOrNull(it)?.file }
        val rangeSet = rangeFiles.toSet()
        selected.clear()
        selected.addAll(
            if (select) (dragSnapshot + rangeFiles).distinct()
            else dragSnapshot.filterNot { it in rangeSet }
        )
    }
    val dragSelectIsSelected: (Int) -> Boolean = { index ->
        shownEntries.getOrNull(index)?.file?.let { it in selected } == true
    }

    // V1.5.0 APKs category tabs, shown identically on both tabs:
    // APK files (category list below) / Installed apps (the old
    // App manager embedded). Switching clears the APK-file
    // selection/pill so they cannot leak across tabs.
    @Composable
    fun ApkCategoryTabs() {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(
                label = "APK files",
                onClick = { apkInstalledTab = false },
                filled = !apkInstalledTab
            )
            PillButton(
                label = "Installed apps",
                onClick = {
                    selected.clear()
                    pillEntry = null
                    apkInstalledTab = true
                },
                filled = apkInstalledTab
            )
        }
    }

    // V1.5.0: Installed apps tab — full-height embedded App
    // manager (its own list/search/selection), not a LazyColumn
    // item, so there is no nested same-direction scroll. Back
    // and Browse re-tap return to APK files via goBackOne();
    // AppManager's own selection BackHandler still wins while
    // selecting. Browse dialogs/snackbar queue behind this
    // branch and show on return to APK files (the snackbar host
    // below keeps messages visible here too).
    if (categoryFilter == FileCategory.APKS && apkInstalledTab) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 8.dp)
            ) {
                IconButton(onClick = { apkInstalledTab = false }) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = "Back to APK files"
                    )
                }
                Text(
                    "APKs",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f)
                )
                if (rootEnabled) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer
                    ) {
                        Text(
                            "ROOT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme
                                .onErrorContainer,
                            modifier = Modifier.padding(
                                horizontal = 8.dp, vertical = 4.dp
                            )
                        )
                    }
                }
            }
            Box(
                modifier = Modifier.padding(
                    start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp
                )
            ) {
                ApkCategoryTabs()
            }
            Box(modifier = Modifier.weight(1f)) {
                com.hizvoice.filemanger.ui.system.AppManagerScreen(
                    onBack = { apkInstalledTab = false },
                    embedded = true
                )
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(16.dp)
                )
            }
        }
        return
    }

    // ---- V1.5.15 folder-only predictive swipe-back -----------------
    // Telegram-style: edge swipe drags the current FOLDER screen
    // with the finger (slight scale + rounded corners), the
    // previous screen is revealed underneath, release past the
    // threshold completes one Back step, release short cancels.
    // Folders only (Hizvoice): never in the player, viewers,
    // settings, categories, search or selection — those keep
    // their own gestures. System predictive back is enabled in
    // the manifest for Android 13+; this Compose edge gesture
    // is the in-folder animation on every version. The detector
    // lives on a narrow left-edge strip so list scrolling and
    // drag-select elsewhere are untouched.
    val folderSwipeOffset = remember { Animatable(0f) }
    var folderSwipeWidthPx by remember { mutableIntStateOf(0) }
    // V1.5.35: Android 13+ system predictive back owns the
    // edge (FilesBackHandler + root transform); the custom
    // folder strip stays for older versions only, so the two
    // never fight over one swipe.
    val folderSwipeAvailable = inputEnabled &&
        Build.VERSION.SDK_INT < 33 && !atHome &&
        categoryFilter == null && query.isBlank() && !searchExpanded &&
        selected.isEmpty() && pillEntry == null && canGoBack
    val folderSwipePreviousLabel = when {
        navHistory.lastOrNull()?.category != null ->
            navHistory.last().category!!.label
        navHistory.lastOrNull()?.query?.isNotBlank() == true -> "Search"
        navHistory.isNotEmpty() ->
            navHistory.last().dir.name.ifBlank { "Home" }
        currentDir.parentFile != null &&
            roots.none {
                currentDir.parentFile!!.absolutePath == it.absolutePath
            } -> currentDir.parentFile!!.name.ifBlank { "Home" }
        else -> "Home"
    }
    val folderSwipeFraction = if (folderSwipeWidthPx > 0) {
        (folderSwipeOffset.value / folderSwipeWidthPx).coerceIn(0f, 1f)
    } else 0f
    Box(
        modifier = Modifier.fillMaxSize()
            .onSizeChanged { folderSwipeWidthPx = it.width }
    ) {
        if (folderSwipeOffset.value > 0f) {
            // Previous screen revealed underneath.
            Box(
                modifier = Modifier.fillMaxSize()
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant
                    )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 24.dp)
                ) {
                    Icon(
                        Icons.Filled.ArrowBack,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                    Text(
                        "  Back to $folderSwipePreviousLabel",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
            }
        }
    Column(
        modifier = Modifier.fillMaxSize()
            .graphicsLayer {
                translationX = folderSwipeOffset.value
                val scale = 1f - 0.02f * folderSwipeFraction
                scaleX = scale
                scaleY = scale
                shadowElevation = 24f * folderSwipeFraction
                shape = RoundedCornerShape(
                    (24 * folderSwipeFraction).dp
                )
                clip = folderSwipeOffset.value > 0f
            }
            .background(
                // Solid even in Liquid Glass (transparent bg),
                // so the revealed previous screen never bleeds
                // through the folder screen being dragged.
                MaterialTheme.colorScheme.background
                    .takeIf { it.alpha >= 0.99f }
                    ?: MaterialTheme.colorScheme.surface
                        .copy(alpha = 1f)
            )
    ) {
        // ---- Top bar: title + ⋮ menu (Sort by / Settings) --------------
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp)
        ) {
            Text(
                if (startAtRoot) "Root" else "Files",
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f)
            )
            // V1.0.3: persistent root indicator while root mode is on.
            if (rootEnabled) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Text(
                        "ROOT",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            ViewModeToggle(viewMode, viewContextKey) { viewMode = it }
            IconButton(onClick = { showTopSheet = true }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "More options")
            }
        }

        // V0.1.5: top ⋮ opens a bottom sheet — sort as chips (the old
        // dropdown rendered pure black in dark mode and looked broken).
        if (showTopSheet) {
            ModalBottomSheet(
                onDismissRequest = { showTopSheet = false },
                sheetState = rememberModalBottomSheetState(),
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                ) {
                    // V1.5.19: Sort / Menu style / Dev (Dev tab
                    // is opt-in, default off — this sheet is its
                    // unpinned entry point). The old View section
                    // (List / Grid / Apply view to all) is gone:
                    // the List/Grid toggle icon already sits in
                    // the top bar, so the sheet copies were pure
                    // duplicates. Top-bar toggle + per-context
                    // view persistence are untouched.
                    Text("Sort by", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SortChip("Name", sort == SortOrder.NAME) {
                            setSort(SortOrder.NAME); showTopSheet = false
                        }
                        SortChip("Newest", sort == SortOrder.DATE_NEWEST) {
                            setSort(SortOrder.DATE_NEWEST); showTopSheet = false
                        }
                        SortChip("Largest", sort == SortOrder.SIZE) {
                            setSort(SortOrder.SIZE); showTopSheet = false
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Menu style", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // Quick switch, same persisted setting as
                        // Settings -> Menu style. Sheet stays open
                        // so the tick state is visible, like
                        // Pin Dev tab below; the next file menu
                        // opened uses the new style.
                        SortChip("Pill", menuStyle == MenuStyle.PILL) {
                            menuStyle = MenuStyle.PILL
                            Settings.setMenuStyle(context, MenuStyle.PILL)
                        }
                        SortChip("Radial", menuStyle == MenuStyle.RADIAL) {
                            menuStyle = MenuStyle.RADIAL
                            Settings.setMenuStyle(context, MenuStyle.RADIAL)
                        }
                        SortChip("Settings", false) {
                            showTopSheet = false; onOpenSettings()
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Dev", style = MaterialTheme.typography.titleMedium)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SortChip("Dev", false) {
                            showTopSheet = false; onOpenTools()
                        }
                        // Toggle: sheet stays open so the check
                        // state (and the Dev tab appearing or
                        // disappearing behind it) is visible.
                        SortChip("Pin Dev tab", toolsTabPinned) {
                            onToolsTabPinnedChange(!toolsTabPinned)
                        }
                        SortChip("Terminal here", false) {
                            showTopSheet = false
                            onOpenSystem("terminal:" + currentDir.absolutePath)
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }

        // V1.5.13 crash fix: SearchBar must NOT live inside a
        // LazyColumn item. Expanded Material3 search measures its
        // content with the item's unbounded height, overflowing
        // Compose Constraints (height 661538247 crash on tap
        // Search, V1.5.12). Pinned here in the Column, expanded
        // search is bounded by the screen height.
        SearchBar(
            inputField = {
                SearchBarDefaults.InputField(
                    query = query,
                    onQueryChange = { query = it },
                    onSearch = { searchExpanded = false },
                    expanded = searchExpanded,
                    onExpandedChange = { searchExpanded = it },
                    placeholder = { Text("Search files") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = {
                            query = ""
                            pruneHistoryTopIfCurrent()
                        }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    }
                )
            },
            expanded = searchExpanded,
            onExpandedChange = { searchExpanded = it },
                // V1.5.4: expanded search is a full-screen
                // overlay; its default container is
                // surfaceContainerHigh, 94% alpha in Liquid
                // Glass, so the list underneath bled through.
                // Solid container, no alpha glass.
            colors = SearchBarDefaults.colors(
                containerColor = MaterialTheme.colorScheme
                    .surfaceContainerHigh.copy(alpha = 1f)
            ),
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            if (query.isBlank()) {
                Text(
                    "Type to search across storage",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
            } else if (shownEntries.isEmpty()) {
                    // Same rule as the main list: "Nothing here"
                    // only after this query's load has landed;
                    // a failed load says so instead of spinning.
                Text(
                    when {
                        currentEntriesError != null -> currentEntriesError
                        entriesLoaded -> "Nothing here"
                        else -> "Loading…"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    LazyColumn(
                        state = searchListState,
                        modifier = Modifier.fillMaxSize().dragSelectList(
                            state = searchListState,
                            totalCount = shownEntries.size,
                            columns = if (viewMode == ViewMode.GRID) 3 else 1,
                            horizontalPadding = 16.dp,
                            isSelected = dragSelectIsSelected,
                            onDragStart = { _, _ ->
                                dragSnapshot = selected.toList()
                            },
                            onDragRange = onDragSelectRange
                        ),
                            // V1.5.4: same >= tab-bar bottom
                            // clearance as the main list.
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, top = 8.dp,
                            bottom = if (selected.isNotEmpty()) 92.dp else 72.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (viewMode == ViewMode.GRID) {
                            itemsIndexed(
                                shownEntries.chunked(3),
                                key = { index, _ -> dragSelectKey(index * 3) }
                            ) { _, rowEntries ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (entry in rowEntries) {
                                            Box(modifier = Modifier.weight(1f)) {
                                                FileGridCell(
                                                    entry = entry,
                                                    isSelected = selected.contains(entry.file),
                                                    selectionMode = selected.isNotEmpty(),
                                                    onToggleSelect = {
                                                        if (selected.contains(entry.file)) selected.remove(entry.file)
                                                        else selected.add(entry.file)
                                                    },
                                                    showHidden = showHidden,
                                                    rootEnabled = rootEnabled,
                                                    roots = roots,
                                                    actions = rowActions(entry).copy(onOpen = {
                                                        searchExpanded = false
                                                        openEntry(entry)
                                                    }),
                                                    onPill = { pillEntry = it },
                                                    highlighted = entry.file.absolutePath == highlightPath
                                                )
                                            }
                                        }
                                        repeat(3 - rowEntries.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            } else {
                                itemsIndexed(
                                    shownEntries,
                                    key = { index, _ -> dragSelectKey(index) }
                                ) { _, entry ->
                                    FileRow(
                                        entry = entry,
                                        isSelected = selected.contains(entry.file),
                                        selectionMode = selected.isNotEmpty(),
                                        onToggleSelect = {
                                            if (selected.contains(entry.file)) selected.remove(entry.file)
                                            else selected.add(entry.file)
                                        },
                                        showHidden = showHidden, rootEnabled = rootEnabled, roots = roots,
                                        actions = rowActions(entry).copy(onOpen = {
                                            searchExpanded = false
                                            openEntry(entry)
                                        }),
                                        onPill = { pillEntry = it }
                                    )
                                }
                            }
                        }
                        if (selectionBarOffset < 96.dp) {
                            SelectionBarOrRadial(
                                showCountBadge = false,
                                count = selected.size,
                                onSelectAll = {
                                    shownEntries.forEach {
                                        if (!selected.contains(it.file)) selected.add(it.file)
                                    }
                                },
                                onCopy = {
                                    clipboard = selected.toList(); clipboardMove = false
                                    selected.clear()
                                    showMessage("Copied — open a folder and tap Paste")
                                },
                                onMove = {
                                    clipboard = selected.toList(); clipboardMove = true
                                    selected.clear()
                                    showMessage("Move ready — open the destination and tap Paste")
                                },
                                onShare = { shareSmart(selected.toList()) },
                                onDelete = { deleteTargets = selected.toList() },
                                onClear = { selected.clear() },
                                onTools = { showSelectionTools = true },
                                onBookmark = { bookmarkSelected() },
                                onMoveToVault = {
                                    val targets = selected.toList()
                                    selected.clear()
                                    onMoveToVault(targets)
                                },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .offset(y = selectionBarOffset)
                                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                            )
                        }
                        // V1.5.1: count badge above the
                        // selection bar's right side (the New
                        // folder FAB is hidden in search).
                        if (selected.isNotEmpty() && Settings.menuStyle(context) != com.hizvoice.filemanger.data.MenuStyle.RADIAL) {
                            SelectionCountBadge(
                                count = selected.size,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(end = 16.dp, bottom = 72.dp)
                            )
                        }
                        PillMenuOverlay(
                            pillEntry = pillEntry,
                            actionsFor = { rowActions(it) },
                            onMore = { sheetEntry = it; pillEntry = null },
                            onDismiss = { pillEntry = null },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

        Box(modifier = Modifier.weight(1f)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                .nestedScroll(tabBarScrollConnection)
                .dragSelectList(
                state = listState,
                totalCount = shownEntries.size,
                columns = if (viewMode == ViewMode.GRID) 3 else 1,
                horizontalPadding = 16.dp,
                isSelected = dragSelectIsSelected,
                onDragStart = { _, _ -> dragSnapshot = selected.toList() },
                onDragRange = onDragSelectRange
            ),
            // V1.5.4: bottom padding >= the 56dp tab bar (+16)
            // on folder list/grid AND categories (same list), so
            // when the bar pops back in on scroll-up the last
            // file can always scroll fully clear of it; selection
            // mode keeps its larger clearance for the floating
            // selection bar. (Scaffold already insets content by
            // the bar while it is shown -- this padding is what
            // survives the hide/show resize.)
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 16.dp, end = 16.dp, top = 16.dp,
                bottom = if (selected.isNotEmpty()) 92.dp else 72.dp
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!hasAccess && !rootEnabled) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("All Files Access needed", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Files needs All Files Access to list and copy files everywhere on Android 11+.",
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Button(
                                onClick = { context.startActivity(Permissions.allFilesAccessIntent(context)) },
                                modifier = Modifier.padding(top = 8.dp)
                            ) { Text("Grant access") }
                        }
                    }
                }
            }

            if (atHome) {
                // No Internal storage card: internal folders are already
                // listed below. Only removable volumes (SD) get a card,
                // since their folders are not in the internal list.
                val removableVolumes = volumes.filter { it.isRemovable }
                if (removableVolumes.isNotEmpty()) {
                    item { Text("Storage", style = MaterialTheme.typography.titleMedium) }
                    items(removableVolumes) { volume ->
                        StorageCard(volume) {
                            pushHistory()
                            currentDir = volume.root
                            categoryFilter = null
                        }
                    }
                }
                item { Text("Categories", style = MaterialTheme.typography.titleMedium) }
                item {
                    CategoryGrid(
                        counts = categoryCounts,
                        sizes = categorySizes,
                        countsLoaded = countsLoaded,
                        onCategory = { category ->
                            pushHistory()
                            categoryFilter = if (categoryFilter == category) null else category
                        },
                        onVault = { onOpenSystem("vault") },
                        bookmarkCount = Settings.bookmarks(context).size,
                        onBookmarks = { showBookmarks = true }
                    )
                }
            }

            // Sort lives in the top ⋮ menu (V0.1.4); this row only shows
            // the active category with a clear button.
            categoryFilter?.let { category ->
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(category.label, style = MaterialTheme.typography.labelLarge)
                        IconButton(onClick = {
                            categoryFilter = null
                            pruneHistoryTopIfCurrent()
                        }) {
                            Icon(Icons.Filled.Close, contentDescription = "Clear category")
                        }
                    }
                }
                // V1.5.0: APKs gains APK files / Installed apps
                // tabs (App manager moved here from Dev).
                if (category == FileCategory.APKS) {
                    item { ApkCategoryTabs() }
                }
                // V1.1.0 subcategory source tabs (All/Camera/
                // Screenshots/WhatsApp/…), horizontal scroll,
                // one pill size, counts on every tab.
                item {
                    val tabs = Subcategories.tabs(allShownEntries)
                    if (tabs.size > 1) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(
                                androidx.compose.foundation.rememberScrollState()
                            )
                        ) {
                            PillButton(
                                label = "All (${allShownEntries.count { !it.isDirectory }})",
                                onClick = { subcategory = null },
                                filled = subcategory == null
                            )
                            tabs.forEach { (label, count) ->
                                PillButton(
                                    label = "$label ($count)",
                                    onClick = { subcategory = label },
                                    filled = subcategory == label
                                )
                            }
                        }
                    }
                }
            }

            // Selection actions live in the floating bottom bar
            // (V1.0.2) — see FloatingSelectionBar overlay below.

            // V1.0.9: paste lives in the floating bottom pill
            // (FloatingPastePill overlay), not an in-list card.

            // V1.0.3: root quick-jumps + direct path entry, shown on
            // the root screen and inside protected folders.
            if (rootEnabled && categoryFilter == null && query.isBlank() &&
                (currentDir.absolutePath == "/" || RootFiles.needsRoot(currentDir, roots))
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PillButton(label = "pstore", onClick = { pushHistory(); currentDir = File("/sys/fs/pstore") })
                            PillButton(label = "/data/adb", onClick = { pushHistory(); currentDir = File("/data/adb") })
                            PillButton(label = "/", onClick = { pushHistory(); currentDir = File("/") })
                            PillButton(label = "Internal", onClick = { pushHistory(); currentDir = internalRoot })
                        }
                        var pathInput by remember(currentDir.absolutePath) {
                            mutableStateOf(currentDir.absolutePath)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = pathInput,
                                onValueChange = { pathInput = it },
                                singleLine = true,
                                label = { Text("Go to path") },
                                modifier = Modifier.weight(1f)
                            )
                            Button(onClick = {
                                val target = File(pathInput.trim())
                                scope.launch {
                                    val isDir = withContext(Dispatchers.IO) {
                                        RootFiles.smartIsDirectory(target, roots, rootEnabled)
                                    }
                                    if (isDir) {
                                        pushHistory()
                                        currentDir = target
                                        categoryFilter = null
                                    } else {
                                        infoMessage = "Not a folder: ${target.absolutePath}"
                                    }
                                }
                            }) { Text("Go") }
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (!atHome && categoryFilter == null && query.isBlank()) {
                        IconButton(onClick = { navigateUp() }) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Up")
                        }
                    }
                    Text(
                        when {
                            query.isNotBlank() -> "Search: $query"
                            categoryFilter != null -> categoryFilter!!.label
                            else -> currentDir.absolutePath
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (atHome) {
                item { Text("All files", style = MaterialTheme.typography.titleMedium) }
            }

            // V1.4.0: failed load renders the error + Retry (the
            // standard pill), whether the list behind it is empty
            // (first load failed) or a cached list kept on screen
            // (silent refresh failed). Retry clears the error and
            // bumps refreshKey, re-running the load effect.
            if (currentEntriesError != null) {
                item {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(vertical = 12.dp)
                    ) {
                        Text(
                            currentEntriesError,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        PillButton(
                            label = "Retry",
                            onClick = {
                                entriesError = null
                                entriesErrorKey = null
                                refreshKey++
                            },
                            filled = true
                        )
                    }
                }
            }

            if (shownEntries.isEmpty() && currentEntriesError == null) {
                item {
                    Text(
                        // "Nothing here" only once a load for this
                        // exact key has completed; before that the
                        // list is still loading, not empty.
                        when {
                            !hasAccess -> "Grant All Files Access to see files"
                            !entriesLoaded -> "Loading…"
                            else -> "Nothing here"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }

            if (viewMode == ViewMode.GRID) {
                itemsIndexed(
                    shownEntries.chunked(3),
                    key = { index, _ -> dragSelectKey(index * 3) }
                ) { _, rowEntries ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (entry in rowEntries) {
                            Box(modifier = Modifier.weight(1f)) {
                                FileGridCell(
                                    entry = entry,
                                    isSelected = selected.contains(entry.file),
                                    selectionMode = selected.isNotEmpty(),
                                    onToggleSelect = {
                                        if (selected.contains(entry.file)) selected.remove(entry.file)
                                        else selected.add(entry.file)
                                    },
                                    showHidden = showHidden,
                                    rootEnabled = rootEnabled,
                                    roots = roots,
                                    actions = rowActions(entry),
                                    onPill = { pillEntry = it },
                                    highlighted = entry.file.absolutePath == highlightPath
                                )
                            }
                        }
                        repeat(3 - rowEntries.size) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            } else {
                itemsIndexed(
                    shownEntries,
                    key = { index, _ -> dragSelectKey(index) }
                ) { _, entry ->
                    FileRow(
                        entry = entry,
                        isSelected = selected.contains(entry.file),
                        selectionMode = selected.isNotEmpty(),
                        onToggleSelect = {
                            if (selected.contains(entry.file)) selected.remove(entry.file)
                            else selected.add(entry.file)
                        },
                        showHidden = showHidden, rootEnabled = rootEnabled, roots = roots,
                        actions = rowActions(entry),
                        onPill = { pillEntry = it },
                        highlighted = entry.file.absolutePath == highlightPath
                    )
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
                .padding(bottom = if (selected.isNotEmpty() || pillEntry != null || clipboard.isNotEmpty()) 76.dp else 0.dp)
        )

        // V1.0.2: floating selection bar pinned at the bottom,
        // always visible while scrolling/selecting. It overlays the
        // list (bottom content padding keeps the last row clear) and
        // sits above the tab bar; tab-bar auto-hide never hides it.
        if (selectionBarOffset < 96.dp) {
            SelectionBarOrRadial(
                showCountBadge = false,
                count = selected.size,
                onSelectAll = {
                    shownEntries.forEach { if (!selected.contains(it.file)) selected.add(it.file) }
                },
                onCopy = {
                    clipboard = selected.toList(); clipboardMove = false
                    selected.clear()
                    showMessage("Copied — open a folder and tap Paste")
                },
                onMove = {
                    clipboard = selected.toList(); clipboardMove = true
                    selected.clear()
                    showMessage("Move ready — open the destination and tap Paste")
                },
                onShare = { shareSmart(selected.toList()) },
                onDelete = { deleteTargets = selected.toList() },
                onClear = { selected.clear() },
                onTools = { showSelectionTools = true },
                onBookmark = { bookmarkSelected() },
                onMoveToVault = {
                    val targets = selected.toList()
                    selected.clear()
                    onMoveToVault(targets)
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = selectionBarOffset)
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            )
        }

        // V1.0.9: floating Paste pill (Hizvoice: copy/paste was
        // pinned at the top). Words only, bottom, always visible
        // while navigating to the destination; selection bar and
        // pill menu take the same zone only outside clipboard use.
        if (clipboard.isNotEmpty() && selected.isEmpty()) {
            FloatingPastePill(
                count = clipboard.size,
                move = clipboardMove,
                onPaste = { startPaste() },
                onCancel = { clipboard = emptyList() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            )
        }

        // V1.0.5: floating pill menu (Share/Copy/Move/Delete/More)
        // above the tab bar. ⋮ only shows outside selection mode, so
        // it never collides with the floating selection bar.
        PillMenuOverlay(
            pillEntry = pillEntry,
            actionsFor = { rowActions(it) },
            onMore = { sheetEntry = it; pillEntry = null },
            onDismiss = { pillEntry = null },
            modifier = Modifier.fillMaxSize()
        )

        // V1.0.7: floating New folder button, always visible in a
        // folder context (words-only label). Sits above the
        // selection bar / pill / snackbar zone so nothing collides;
        // tab-bar auto-hide never hides it.
        if (categoryFilter == null && query.isBlank()) {
            ExtendedFloatingActionButton(
                onClick = { showNewFolder = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 16.dp,
                        bottom = if (selected.isNotEmpty() || pillEntry != null ||
                            clipboard.isNotEmpty()
                        ) {
                            92.dp
                        } else {
                            16.dp
                        }
                    )
            ) {
                Text("New folder")
            }
        }
        // V1.5.1: selection count badge, bottom-end. In a folder
        // it sits above the New folder FAB (FAB bottom 92dp while
        // selecting + ~56dp FAB height + 8dp gap); in a category
        // (FAB hidden) it sits above the selection bar's right
        // side. Search-expanded renders its own badge inside the
        // search overlay, so this one hides then.
        if (selected.isNotEmpty() && !searchExpanded && Settings.menuStyle(context) != com.hizvoice.filemanger.data.MenuStyle.RADIAL) {
            SelectionCountBadge(
                count = selected.size,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(
                        end = 16.dp,
                        bottom = if (categoryFilter == null &&
                            query.isBlank()
                        ) {
                            156.dp
                        } else {
                            72.dp
                        }
                    )
            )
        }
        }
    }
        if (folderSwipeAvailable) {
            // Left-edge detector strip (folders only, see above).
            Box(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(20.dp).fillMaxHeight()
                    .pointerInput(folderSwipeAvailable) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                scope.launch {
                                    folderSwipeOffset.snapTo(0f)
                                }
                            },
                            onDragEnd = {
                                val complete = folderSwipeWidthPx > 0 &&
                                    folderSwipeOffset.value >
                                    folderSwipeWidthPx * 0.32f
                                scope.launch {
                                    if (complete) {
                                        folderSwipeOffset.animateTo(
                                            folderSwipeWidthPx.toFloat(),
                                            tween(160)
                                        )
                                        goBackOne()
                                    }
                                    folderSwipeOffset.snapTo(0f)
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    folderSwipeOffset.animateTo(
                                        0f, tween(160)
                                    )
                                }
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val next = (folderSwipeOffset.value +
                                    dragAmount).coerceIn(
                                    0f,
                                    folderSwipeWidthPx.toFloat()
                                        .coerceAtLeast(0f)
                                )
                                scope.launch {
                                    folderSwipeOffset.snapTo(next)
                                }
                            }
                        )
                    }
            )
        }
    }

    OperationProgressDialog(operationProgress)

    // V1.0.9: Compare picker — second file from the current list.
    compareFirst?.let { first ->
        val candidates = shownEntries.filter {
            !it.isDirectory && it.file.absolutePath != first.absolutePath
        }
        FilesAlertDialog(
            onDismissRequest = { compareFirst = null },
            title = { Text("Compare ${first.name} with…") },
            text = {
                if (candidates.isEmpty()) {
                    Text("No other files in this folder.")
                } else {
                    LazyColumn {
                        items(candidates) { candidate ->
                            Text(
                                candidate.name,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        compareFirst = null
                                        handlers.onCompare(first, candidate.file)
                                    }
                                    .padding(vertical = 10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { compareFirst = null }) { Text("Cancel") }
            }
        )
    }

    // V1.0.5: pill's More opens the full chip sheet.
    sheetEntry?.let { entry ->
        ActionChipSheet(
            entry = entry,
            actions = rowActions(entry),
            onDismiss = { sheetEntry = null }
        )
    }

    // ---- Dialogs --------------------------------------------------------
    renameTarget?.let { entry ->
        var newName by remember(entry.file.absolutePath) { mutableStateOf(entry.name) }
        FilesAlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("New name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val trimmed = newName.trim()
                    renameTarget = null
                    if (trimmed.isBlank() || trimmed.contains('/') || trimmed == entry.name) {
                        showMessage("Rename cancelled")
                    } else {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                val dest = File(entry.file.parentFile, trimmed)
                                if (rootEnabled && RootFiles.needsRoot(entry.file, roots)) {
                                    RootShell.move(
                                        entry.file.absolutePath, dest.absolutePath,
                                        fixDestPerms = RootFiles.isUnderUserStorage(dest, roots)
                                    )
                                } else {
                                    entry.file.renameTo(dest)
                                }
                            }
                            if (ok) { refresh(); showMessage("Renamed to $trimmed") }
                            else showMessage("Rename failed")
                        }
                    }
                }) { Text("Rename") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }

    deleteTargets?.let { targets ->
        val rootTargets = if (rootEnabled) {
            targets.filter { RootFiles.needsRoot(it, roots) }
        } else {
            emptyList()
        }
        FilesAlertDialog(
            onDismissRequest = { deleteTargets = null },
            title = { Text("Move to Trash?") },
            text = {
                Text(
                    buildString {
                        append(
                            if (targets.size == 1) "\"${targets.first().name}\" will move to the Trash and stay there for ${Settings.trashRetentionDays(context)} days."
                            else "${targets.size} items will move to the Trash and stay there for ${Settings.trashRetentionDays(context)} days."
                        )
                        if (rootTargets.isNotEmpty()) {
                            append(
                                "\n\n${rootTargets.size} root-path item(s) will be moved with root. " +
                                    "Any that cannot be moved (e.g. /sys files) will need permanent deletion — you'll be asked separately."
                            )
                        }
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteTargets = null
                    scope.launch {
                        // V1.5.15: visible progress (count /
                        // current file / bytes) + named
                        // failures + Undo, never silent.
                        val normal = targets.filter { it !in rootTargets }
                        val (totalBytes, normalBytes) =
                            withContext(Dispatchers.IO) {
                                targets.sumOf {
                                    TrashRepository.totalSize(it)
                                } to normal.sumOf {
                                    TrashRepository.totalSize(it)
                                }
                            }
                        val (trashedItems, failedNormal, failedRoot) =
                            operationProgress.run(
                                title = "Moving to Trash…",
                                totalItems = targets.size,
                                totalBytes = totalBytes
                            ) { report ->
                                withContext(Dispatchers.IO) {
                                    val (normalItems, normalFailed) =
                                        TrashRepository
                                            .moveToTrashWithProgress(
                                                normal
                                            ) { name, done, _, dB, _ ->
                                                report(
                                                    name, done,
                                                    targets.size, dB,
                                                    totalBytes
                                                )
                                            }
                                    val (rootItems, rootFailed) =
                                        TrashRepository
                                            .moveToTrashRootWithProgress(
                                                rootTargets
                                            ) { name, done, _, dB, _ ->
                                                report(
                                                    name,
                                                    normal.size + done,
                                                    targets.size,
                                                    normalBytes + dB,
                                                    totalBytes
                                                )
                                            }
                                    Triple(
                                        normalItems + rootItems,
                                        normalFailed,
                                        rootFailed
                                    )
                                }
                            }
                        selected.clear()
                        refresh()
                        // Root failures keep their separate
                        // permanent-delete confirmation; normal
                        // failures are listed in the dialog.
                        operationProgress.finish(
                            failedNormal.map { it.name }
                        )
                        val message = "Moved ${trashedItems.size} " +
                            "item(s) to Trash" +
                            if (failedNormal.isNotEmpty()) {
                                " — ${failedNormal.size} failed"
                            } else ""
                        if (trashedItems.isNotEmpty()) {
                            val result = snackbarHostState.showSnackbar(
                                message = message,
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                val restored = withContext(
                                    Dispatchers.IO
                                ) {
                                    TrashRepository
                                        .restoreWithProgress(
                                            trashedItems
                                        ) { _, _, _, _, _ -> }.first
                                }
                                refresh()
                                showMessage(
                                    "Undone — $restored item(s) restored"
                                )
                            }
                        } else {
                            showMessage(message)
                        }
                        if (failedRoot.isNotEmpty()) {
                            permanentDeleteTargets = failedRoot
                        }
                    }
                }) { Text("Move") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargets = null }) { Text("Cancel") }
            }
        )
    }

    // V1.0.3: explicit permanent-delete confirmation for root-path
    // items the Trash move could not handle.
    permanentDeleteTargets?.let { targets ->
        FilesAlertDialog(
            onDismissRequest = { permanentDeleteTargets = null },
            title = { Text("Delete permanently (root path)?") },
            text = {
                Text(
                    "${targets.size} root-path item(s) could not move to the Trash:\n" +
                        targets.joinToString("\n") { it.absolutePath } +
                        "\n\nDeleting with root is permanent and cannot be undone."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    permanentDeleteTargets = null
                    scope.launch {
                        // V1.5.15: per-item progress + named
                        // failures for permanent deletion too.
                        val sizes = withContext(Dispatchers.IO) {
                            targets.map { TrashRepository.totalSize(it) }
                        }
                        val totalBytes = sizes.sum()
                        val failed = operationProgress.run(
                            title = "Deleting permanently…",
                            totalItems = targets.size,
                            totalBytes = totalBytes
                        ) { report ->
                            withContext(Dispatchers.IO) {
                                val failedItems = mutableListOf<File>()
                                var doneBytes = 0L
                                targets.forEachIndexed { index, file ->
                                    report(
                                        file.name, index,
                                        targets.size, doneBytes,
                                        totalBytes
                                    )
                                    if (RootFiles.deletePermanent(
                                            listOf(file)
                                        ) == 0
                                    ) {
                                        failedItems += file
                                    }
                                    doneBytes += sizes[index]
                                    report(
                                        file.name, index + 1,
                                        targets.size, doneBytes,
                                        totalBytes
                                    )
                                }
                                failedItems
                            }
                        }
                        selected.clear()
                        refresh()
                        operationProgress.finish(failed.map { it.name })
                        showMessage(
                            "Deleted ${targets.size - failed.size} " +
                                "item(s) permanently" +
                                if (failed.isNotEmpty()) {
                                    " — ${failed.size} failed"
                                } else ""
                        )
                    }
                }) { Text("Delete permanently") }
            },
            dismissButton = {
                TextButton(onClick = { permanentDeleteTargets = null }) { Text("Cancel") }
            }
        )
    }

    propertiesTarget?.let { entry ->
        var rootStat by remember(entry.file.absolutePath) {
            mutableStateOf<com.hizvoice.filemanger.root.RootStatInfo?>(null)
        }
        val isRootPath = rootEnabled && RootFiles.needsRoot(entry.file, roots)
        LaunchedEffect(entry.file.absolutePath) {
            if (isRootPath) {
                rootStat = withContext(Dispatchers.IO) {
                    RootShell.statInfo(entry.file.absolutePath)
                }
            }
        }
        var folderStats by remember(entry.file.absolutePath) {
            mutableStateOf<FolderStats?>(null)
        }
        LaunchedEffect(entry.file.absolutePath) {
            if (entry.isDirectory) {
                folderStats = withContext(Dispatchers.IO) {
                    folderStatsFor(entry.file, showHidden, rootEnabled, roots)
                }
            }
        }
        FilesAlertDialog(
            onDismissRequest = { propertiesTarget = null },
            title = { Text("Properties") },
            text = {
                Column {
                    Text("Name: ${entry.name}")
                    Text("Path: ${entry.file.absolutePath}")
                    if (entry.isDirectory) {
                        val stats = folderStats
                        if (stats == null) {
                            Text("Contents: counting…")
                        } else {
                            Text("Files: ${stats.fileCount}")
                            Text("Folders: ${stats.folderCount}")
                            Text("Total size: ${FileEntry.formatSize(stats.totalBytes)}")
                        }
                    } else {
                        Text("Size: ${entry.sizeText}")
                    }
                    Text("Modified: ${entry.dateTimeText}")
                    if (isRootPath) {
                        Text("Root path — operations use su")
                        rootStat?.let { stat ->
                            Text("Mode: ${stat.mode}")
                            Text("Owner: ${stat.owner}:${stat.group}")
                            if (stat.context.isNotBlank()) {
                                Text("SELinux: ${stat.context}")
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Row {
                    if (rootEnabled) {
                        TextButton(onClick = {
                            permissionTarget = entry.file
                            propertiesTarget = null
                        }) { Text("Edit permissions") }
                    }
                    TextButton(onClick = { propertiesTarget = null }) {
                        Text("Close")
                    }
                }
            }
        )
    }

    if (showNewFolder) {
        NewFolderDialog(
            parentDir = currentDir,
            rootEnabled = rootEnabled,
            roots = roots,
            onDismiss = { showNewFolder = false },
            onCreated = { name ->
                showNewFolder = false
                refresh()
                showMessage("Folder \"$name\" created")
            },
            onError = { showMessage(it) }
        )
    }

    extractTarget?.let { entry ->
        ExtractArchiveDialog(
            archiveFile = entry.file,
            onDismiss = { extractTarget = null },
            onOpenFolder = { dir ->
                extractTarget = null
                refresh()
                pushHistory()
                currentDir = dir
            },
            onDone = { message ->
                extractTarget = null
                refresh()
                showMessage(message)
            }
        )
    }

    pasteTask?.takeIf { it.isRunning && !pasteHidden }?.let { task ->
        TaskProgressDialog(
            state = task,
            onHide = {
                pasteHidden = true
                // Clear the clipboard so the paste bar cannot start
                // a duplicate of the now-background operation.
                clipboard = emptyList()
                selected.clear()
                showMessage("Continuing in notification panel")
            },
            onCancel = { BackgroundTasks.cancel(task.id) }
        )
    }

    // ---- V1.0.8 developer tools dialogs ------------------------------
    checksumTarget?.let { file ->
        ChecksumDialog(
            file = file,
            onDismiss = { checksumTarget = null },
            onMessage = { showMessage(it) }
        )
    }
    compressSources?.let { sources ->
        CreateArchiveDialog(
            sources = sources,
            destDir = currentDir,
            onDismiss = { compressSources = null },
            onDone = { message ->
                compressSources = null
                selected.clear()
                refresh()
                showMessage(message)
            }
        )
    }
    batchRenameTargets?.let { targets ->
        BatchRenameDialog(
            files = targets,
            onDismiss = { batchRenameTargets = null },
            onDone = { message ->
                batchRenameTargets = null
                selected.clear()
                refresh()
                showMessage(message)
            }
        )
    }
    splitMergeTarget?.let { file ->
        SplitMergeDialog(
            file = file,
            onDismiss = { splitMergeTarget = null },
            onDone = { message ->
                splitMergeTarget = null
                refresh()
                showMessage(message)
            }
        )
    }
    if (showBookmarks) {
        // V1.4.2: Bookmarks is a folder-style full screen, not a
        // dialog menu (Hizvoice).
        BookmarksScreen(
            currentDir = currentDir,
            handlers = handlers,
            onBack = { showBookmarks = false },
            onOpenFolder = { target ->
                showBookmarks = false
                pushHistory()
                categoryFilter = null
                query = ""
                searchExpanded = false
                currentDir = target
            },
            onOpenLocation = { target ->
                showBookmarks = false
                pushHistory()
                categoryFilter = null
                query = ""
                searchExpanded = false
                currentDir = target.parentFile ?: internalRoot
                highlightPath = target.absolutePath
            },
            onMessage = { showMessage(it) },
            onMoveToVault = { files ->
                showBookmarks = false
                onMoveToVault(files)
            }
        )
        return
    }
    symlinkTarget?.let { entry ->
        com.hizvoice.filemanger.ui.system.SymlinkDialog(
            entry = entry,
            rootEnabled = rootEnabled,
            onDismiss = { symlinkTarget = null },
            onMessage = { showMessage(it); refresh() }
        )
    }
    permissionTarget?.let { file ->
        PermissionEditorDialog(
            file = file,
            onDismiss = { permissionTarget = null },
            onMessage = { showMessage(it) }
        )
    }
    if (showSelectionTools) {
        FilesAlertDialog(
            onDismissRequest = { showSelectionTools = false },
            title = { Text("Dev (${selected.size} selected)") },
            text = {
                Column {
                    TextButton(onClick = {
                        compressSources = selected.toList()
                        showSelectionTools = false
                    }) { Text("Compress") }
                    TextButton(onClick = {
                        batchRenameTargets = selected.toList()
                        showSelectionTools = false
                    }) { Text("Batch rename") }
                    if (selected.size == 1 && selected.first().isFile) {
                        if (KitchenActions.isKitchenFile(selected.first())) {
                            TextButton(onClick = {
                                selectionKitchenFile = selected.first()
                                showSelectionTools = false
                            }) { Text("Kitchen") }
                        }
                        if (ScriptRunner.isScript(selected.first())) {
                            TextButton(onClick = {
                                selectionScriptFile = selected.first()
                                showSelectionTools = false
                            }) { Text("Run script") }
                        }
                        TextButton(onClick = {
                            checksumTarget = selected.first()
                            showSelectionTools = false
                        }) { Text("Checksum") }
                        TextButton(onClick = {
                            splitMergeTarget = selected.first()
                            showSelectionTools = false
                        }) { Text("Split/Merge") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSelectionTools = false }) {
                    Text("Close")
                }
            }
        )
    }

    selectionKitchenFile?.let { file ->
        KitchenActionSheet(
            file = file,
            onDismiss = { selectionKitchenFile = null }
        )
    }
    selectionScriptFile?.let { file ->
        ScriptRunSheet(
            file = file,
            onDismiss = { selectionScriptFile = null },
            onView = {
                selectionScriptFile = null; handlers.onText(file)
            },
            onEdit = {
                selectionScriptFile = null; handlers.onText(file)
            }
        )
    }

    // V1.4.1: Share goes straight to the system chooser.
    shareFiles?.let { files ->
        androidx.compose.runtime.LaunchedEffect(files) {
            shareFilesDirect(context, files) { infoMessage = it }
            shareFiles = null
        }
    }

    infoMessage?.let { message ->
        FilesAlertDialog(
            onDismissRequest = { infoMessage = null },
            title = { Text("Files") },
            text = { Text(message) },
            confirmButton = { PillButton(label = "OK", filled = true, onClick = { infoMessage = null }) }
        )
    }
}

// ---- Paste engine -------------------------------------------------------

internal data class PasteProgress(
    val currentName: String,
    val copiedBytes: Long,
    val totalBytes: Long
) {
    val fraction: Float
        get() = if (totalBytes > 0) (copiedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

private fun totalSize(file: File): Long =
    if (file.isDirectory) file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    else file.length()

private fun uniqueDest(destDir: File, name: String): File {
    var candidate = File(destDir, name)
    if (!candidate.exists()) return candidate
    val base = name.substringBeforeLast('.', name)
    val ext = name.substringAfterLast('.', "")
    var i = 1
    while (candidate.exists()) {
        candidate = File(destDir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
        i++
    }
    return candidate
}

private suspend fun copyFileChunked(
    src: File,
    dest: File,
    onChunk: suspend (Long) -> Unit
) {
    FileInputStream(src).use { input ->
        FileOutputStream(dest).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                coroutineContext.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                output.write(buffer, 0, read)
                onChunk(read.toLong())
            }
        }
    }
    dest.setLastModified(src.lastModified())
}

internal suspend fun pasteFiles(
    sources: List<File>,
    destDir: File,
    move: Boolean,
    onProgress: suspend (PasteProgress) -> Unit
): String {
    val total = sources.sumOf { totalSize(it) }.coerceAtLeast(1)
    var copied = 0L
    var done = 0
    var skipped = 0
    for (src in sources) {
        if (!src.exists()) { skipped++; continue }
        if (move && src.parentFile?.absolutePath == destDir.absolutePath) { skipped++; continue }
        val dest = uniqueDest(destDir, src.name)
        onProgress(PasteProgress(src.name, copied, total))
        if (move && src.renameTo(dest)) {
            copied += totalSize(dest)
            done++
            onProgress(PasteProgress(src.name, copied, total))
            continue
        }
        try {
            if (src.isDirectory) {
                dest.mkdirs()
                src.walkTopDown().forEach { item ->
                    val relative = item.relativeTo(src).path
                    if (relative.isEmpty()) return@forEach
                    val target = File(dest, relative)
                    if (item.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        copyFileChunked(item, target) { chunk ->
                            copied += chunk
                            onProgress(PasteProgress(item.name, copied, total))
                        }
                    }
                }
            } else {
                copyFileChunked(src, dest) { chunk ->
                    copied += chunk
                    onProgress(PasteProgress(src.name, copied, total))
                }
            }
            if (move) src.deleteRecursively()
            done++
        } catch (e: CancellationException) {
            dest.deleteRecursively()
            throw e
        } catch (_: Exception) {
            dest.deleteRecursively()
            skipped++
        }
    }
    val verb = if (move) "Moved" else "Copied"
    return if (skipped == 0) "$verb $done item(s)" else "$verb $done item(s), $skipped skipped"
}

// ---- Rows ---------------------------------------------------------------

internal data class RowActions(
    val onOpen: () -> Unit,
    val onOpenWith: () -> Unit,
    val onCopy: () -> Unit,
    val onMove: () -> Unit,
    val onSelect: () -> Unit,
    val onShare: () -> Unit,
    val onRename: () -> Unit,
    val onDelete: () -> Unit,
    val onProperties: () -> Unit,
    // V1.0.7: archives get a direct Extract action (pill + sheet).
    val onExtract: () -> Unit = {},
    // V1.0.8 developer tools.
    val onChecksum: () -> Unit = {},
    val onCompress: () -> Unit = {},
    val onSplitMerge: () -> Unit = {},
    val onBookmark: () -> Unit = {},
    // V1.0.9 editors.
    val onEdit: () -> Unit = {},
    val onHex: () -> Unit = {},
    val onCompare: () -> Unit = {},
    // V1.1.0 system stage.
    val onSymlink: () -> Unit = {},
    // V1.4.1: Copy path also in chip sheet (chooser action is 14+).
    val onCopyPath: () -> Unit = {},
    // V1.4.2: Open file location (parent folder + highlight).
    val onOpenLocation: () -> Unit = {},
    // TASK-C: pin to launcher home screen.
    val onAddToHome: () -> Unit = {},
    // V1.5.3: Move to Vault (files only; folders are skipped
    // honestly by the vault move flow).
    val onMoveToVault: () -> Unit = {},
    val onTerminalHere: () -> Unit = {}
)

@Composable
private fun StorageCard(volume: StorageInfo, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (volume.isRemovable) Icons.Filled.SdCard else Icons.Filled.PhoneAndroid,
                    contentDescription = null,
                    modifier = Modifier.size(28.dp)
                )
                Column(modifier = Modifier.padding(start = 12.dp)) {
                    Text(volume.label, style = MaterialTheme.typography.titleMedium)
                    Text(volume.freeText, style = MaterialTheme.typography.bodySmall)
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { volume.usedFraction },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryGrid(
    counts: Map<FileCategory, Int>,
    sizes: Map<FileCategory, Long> = emptyMap(),
    countsLoaded: Boolean,
    onCategory: (FileCategory) -> Unit,
    onVault: () -> Unit,
    bookmarkCount: Int = 0,
    onBookmarks: () -> Unit = {}
) {
    // V1.5.15 (Hizvoice): long-press a tile and drag to
    // rearrange the grid; order persists (Settings +
    // CategoryOrder) across restarts, reset lives in Settings.
    // V1.5.16 fix (phone-proven: long-press did nothing): ONE
    // custom gesture detector per tile owns tap, scroll-abort
    // and long-press drag. V1.5.15 stacked combinedClickable
    // (onLongClick = {}) on detectDragGesturesAfterLongPress;
    // combinedClickable consumed the long-press, so the drag
    // detector never armed. The detector is also unkeyed and
    // sits OUTSIDE graphicsLayer: keying it by tile id in
    // unkeyed chunked rows cancelled it when a reorder swapped
    // ids between slots, and pointer coordinates inside the
    // translated layer would cancel the drag delta. Category
    // tiles carry no drag-select key, so file drag-select
    // never sees this gesture. Fixed-height tiles (104dp,
    // V1.5.1) keep the cell math exact.
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    var order by remember {
        mutableStateOf(Settings.categoryOrder(context))
    }
    // Re-read on return (Settings reset happens while Browse
    // is disposed, so remember already reloads; this also
    // covers any same-composition reset path).
    val orderState by rememberUpdatedState(order)
    var draggingId by remember { mutableStateOf<String?>(null) }
    var pressedId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }
    var dragStartIndex by remember { mutableIntStateOf(0) }
    var gridWidthPx by remember { mutableIntStateOf(0) }
    val cellHeightPx = with(density) { 112.dp.toPx() } // 104 + 8 gap
    val cellWidthPx = if (gridWidthPx > 0) {
        (gridWidthPx - with(density) { 8.dp.toPx() }) / 2f
    } else 0f
    // The drag detector is keyed only by tile id (re-keying on
    // order would cancel the drag mid-reorder), so it must read
    // the live cell width through updated state.
    val cellWidthState by rememberUpdatedState(cellWidthPx)

    fun tileTitle(id: String): String = when (id) {
        CategoryOrder.VAULT_ID -> "Vault"
        CategoryOrder.BOOKMARKS_ID -> "Bookmarks"
        else -> FileCategory.entries
            .firstOrNull { it.name == id }?.label ?: id
    }
    fun tileSubtitle(id: String): String = when (id) {
        CategoryOrder.VAULT_ID -> "Encrypted private folder"
        CategoryOrder.BOOKMARKS_ID ->
            if (bookmarkCount == 1) "1 pinned item"
            else "$bookmarkCount pinned items"
        else -> {
            val category = FileCategory.entries
                .firstOrNull { it.name == id }
            if (category == null) "" else if (countsLoaded) {
                "${counts[category] ?: 0} files • " +
                    FileEntry.formatSize(sizes[category] ?: 0L)
            } else "…"
        }
    }
    fun tileIcon(id: String): ImageVector = when (id) {
        CategoryOrder.VAULT_ID -> Icons.Filled.Lock
        CategoryOrder.BOOKMARKS_ID -> Icons.Filled.Bookmark
        else -> FileCategory.entries
            .firstOrNull { it.name == id }
            ?.let { categoryIcon(it) } ?: Icons.Filled.Folder
    }
    fun openTile(id: String) {
        when (id) {
            CategoryOrder.VAULT_ID -> onVault()
            CategoryOrder.BOOKMARKS_ID -> onBookmarks()
            else -> FileCategory.entries
                .firstOrNull { it.name == id }
                ?.let { onCategory(it) }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.onSizeChanged { gridWidthPx = it.width }
    ) {
        order.chunked(2).forEach { rowIds ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowIds.forEach { id ->
                    val isDragging = draggingId == id
                    val isPressed = pressedId == id
                    // Live values for the unkeyed detector below:
                    // the slot composition survives reorders, so
                    // it must read the tile currently shown here
                    // and the current callbacks, never stale ones.
                    val idState by rememberUpdatedState(id)
                    val onOpenState by rememberUpdatedState(
                        newValue = { openTile(id) }
                    )
                    Card(
                        colors = if (isDragging) {
                            CardDefaults.cardColors(
                                containerColor = MaterialTheme
                                    .colorScheme.primaryContainer
                            )
                        } else {
                            CardDefaults.cardColors()
                        },
                        border = if (isDragging) {
                            BorderStroke(
                                2.dp,
                                MaterialTheme.colorScheme.primary
                            )
                        } else null,
                        elevation = CardDefaults.cardElevation(
                            defaultElevation =
                                if (isDragging) 12.dp else 1.dp
                        ),
                        modifier = Modifier.weight(1f).height(104.dp)
                            .zIndex(if (isDragging) 1f else 0f)
                            .semantics {
                                onClick {
                                    onOpenState()
                                    true
                                }
                            }
                            // Single gesture owner (V1.5.16): tap
                            // opens, move past slop before the
                            // long-press timeout aborts untouched
                            // (list scroll wins), holding lifts
                            // the tile and drags it. Nothing is
                            // consumed before the lift, so scroll
                            // and drag-select behaviour is
                            // unchanged; after the lift every
                            // move/up is consumed so the list
                            // cannot scroll and release cannot
                            // open the tile.
                            .pointerInput(Unit) {
                                val touchSlop =
                                    viewConfiguration.touchSlop
                                val longPressMs = viewConfiguration
                                    .longPressTimeoutMillis
                                awaitPointerEventScope {
                                    while (true) {
                                        val down = awaitPointerEvent(
                                            PointerEventPass.Initial
                                        ).changes.firstOrNull {
                                            it.changedToDown()
                                        } ?: continue
                                        val tileId = idState
                                        val pointerId = down.id
                                        val downPosition =
                                            down.position
                                        var lastPosition =
                                            down.position
                                        pressedId = tileId
                                        // 1 = tap, 2 = scroll/abort,
                                        // null = long-press fired.
                                        val outcome =
                                            withTimeoutOrNull(
                                                longPressMs
                                            ) {
                                                while (true) {
                                                    val event =
                                                        awaitPointerEvent(
                                                            PointerEventPass
                                                                .Initial
                                                        )
                                                    val change = event
                                                        .changes
                                                        .firstOrNull {
                                                            it.id ==
                                                                pointerId
                                                        } ?: continue
                                                    lastPosition =
                                                        change.position
                                                    if (!change.pressed) {
                                                        return@withTimeoutOrNull 1
                                                    }
                                                    if ((change.position -
                                                            downPosition)
                                                            .getDistance() >
                                                        touchSlop
                                                    ) {
                                                        return@withTimeoutOrNull 2
                                                    }
                                                }
                                                @Suppress("UNREACHABLE_CODE")
                                                2
                                            }
                                        pressedId = null
                                        when (outcome) {
                                            1 -> {
                                                onOpenState()
                                                continue
                                            }
                                            2 -> continue
                                        }
                                        // Long-press: lift now, even
                                        // before any movement.
                                        draggingId = tileId
                                        dragStartIndex =
                                            orderState.indexOf(tileId)
                                        dragOffset = Offset.Zero
                                        haptic.performHapticFeedback(
                                            HapticFeedbackType.LongPress
                                        )
                                        try {
                                            while (true) {
                                                val event =
                                                    awaitPointerEvent(
                                                        PointerEventPass
                                                            .Initial
                                                    )
                                                val change = event
                                                    .changes
                                                    .firstOrNull {
                                                        it.id ==
                                                            pointerId
                                                    } ?: continue
                                                change.consume()
                                                if (!change.pressed) {
                                                    break
                                                }
                                                val dragAmount =
                                                    change.position -
                                                        lastPosition
                                                lastPosition =
                                                    change.position
                                                dragOffset += dragAmount
                                                if (cellWidthState > 0f) {
                                                    val target =
                                                        CategoryOrder
                                                            .dragTargetIndex(
                                                                startIndex =
                                                                    dragStartIndex,
                                                                dxCells =
                                                                    dragOffset.x /
                                                                        cellWidthState,
                                                                dyCells =
                                                                    dragOffset.y /
                                                                        cellHeightPx,
                                                                count =
                                                                    orderState
                                                                        .size
                                                            )
                                                    val current =
                                                        orderState
                                                            .indexOf(
                                                                tileId
                                                            )
                                                    if (target !=
                                                        current &&
                                                        current >= 0
                                                    ) {
                                                        // Live reorder,
                                                        // then
                                                        // compensate
                                                        // the visual
                                                        // offset by
                                                        // the cell
                                                        // delta so
                                                        // the tile
                                                        // stays under
                                                        // the finger.
                                                        val colDelta =
                                                            (target % 2) -
                                                                (current % 2)
                                                        val rowDelta =
                                                            (target / 2) -
                                                                (current / 2)
                                                        order =
                                                            CategoryOrder
                                                                .move(
                                                                    orderState,
                                                                    tileId,
                                                                    target
                                                                )
                                                        dragStartIndex =
                                                            target
                                                        dragOffset =
                                                            Offset(
                                                                dragOffset.x -
                                                                    colDelta *
                                                                    cellWidthState,
                                                                dragOffset.y -
                                                                    rowDelta *
                                                                    cellHeightPx
                                                            )
                                                        haptic
                                                            .performHapticFeedback(
                                                                HapticFeedbackType
                                                                    .TextHandleMove
                                                            )
                                                    }
                                                }
                                            }
                                        } finally {
                                            draggingId = null
                                            dragOffset = Offset.Zero
                                            Settings.setCategoryOrder(
                                                context, orderState
                                            )
                                        }
                                    }
                                }
                            }
                            .graphicsLayer {
                                if (isDragging) {
                                    translationX = dragOffset.x
                                    translationY = dragOffset.y
                                    scaleX = 1.04f
                                    scaleY = 1.04f
                                    shadowElevation = 16f
                                } else if (isPressed) {
                                    scaleX = 0.98f
                                    scaleY = 0.98f
                                }
                            }
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Icon(
                                tileIcon(id),
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                tileTitle(id),
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                tileSubtitle(id),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (rowIds.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
        Text(
            "Long-press a tile and drag to rearrange",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun categoryIcon(category: FileCategory): ImageVector = when (category) {
    FileCategory.IMAGES -> Icons.Filled.Image
    FileCategory.VIDEOS -> Icons.Filled.VideoFile
    FileCategory.AUDIO -> Icons.Filled.AudioFile
    FileCategory.DOCUMENTS -> Icons.Filled.Description
    FileCategory.DOWNLOADS -> Icons.Filled.Download
    FileCategory.APKS -> Icons.Filled.Apps
    FileCategory.ARCHIVES -> Icons.Filled.Archive
}

/** Built-in openers wired by FilesApp (text / PDF / media / payload / split install). */
data class OpenHandlers(
    val onText: (File) -> Unit,
    val onPdf: (File) -> Unit,
    // V1.0.1: media opens carry the queue — the current list's media
    // files in displayed order — so the player can advance track to
    // track instead of stopping after one file.
    val onMedia: (File, List<File>) -> Unit,
    val onPayload: (File) -> Unit,
    val onInstallSplit: (File) -> Unit,
    // V1.0.5: archive browser (zip/tar/tar.gz/tar.xz/tar.bz2/7z).
    val onArchive: (File) -> Unit = {},
    // V1.0.8: image viewer with swipe queue.
    val onImage: (File, List<File>) -> Unit = { _, _ -> },
    // V1.0.9 editors stage.
    val onStructured: (File) -> Unit = {},
    val onHex: (File) -> Unit = {},
    val onCompare: (File, File) -> Unit = { _, _ -> },
    // V1.1.0 system stage: APK viewer + SQLite viewer.
    val onApk: (File) -> Unit = {},
    val onDatabase: (File) -> Unit = {},
    // V1.3.0 Heavy stage: dev formats + DEX.
    val onDev: (File) -> Unit = {},
    val onDex: (File) -> Unit = {},
    val onOffice: (File) -> Unit = {},
    // TASK-C: Android binary XML viewer.
    val onAxml: (File) -> Unit = {},
    // V1.5.46: .sh flashing runner preview (never auto-runs).
    val onScript: (File) -> Unit = {}
)

/**
 * Opens a file with its built-in handler (V1.0): text reader, PDF
 * reader, Media3 player, payload.bin reader, APK + split-APK install.
 * Without Install-unknown-apps permission the user is routed to that
 * system settings page first. Shared with Recent.
 */
internal fun openFile(
    context: android.content.Context,
    entry: FileEntry,
    handlers: OpenHandlers,
    onInfo: (String) -> Unit,
    mediaQueue: List<File> = emptyList(),
    imageQueue: List<File> = emptyList()
) {
    if (entry.isDirectory) return
    when {
        PayloadBin.isPayloadBin(entry.file) -> handlers.onPayload(entry.file)
        // V1.3.0: Android dev formats by magic bytes (.img is
        // everything; module/recovery zips before generic archive).
        entry.extension == "dex" -> handlers.onDex(entry.file)
        // V1.5.1: raw DTB/DTBO go to the Dev format viewer
        // (DevFormats detects the FDT magic).
        entry.extension in setOf("img", "bin", "dtb", "dtbo") ||
            entry.name.contains("scatter", ignoreCase = true) ->
            handlers.onDev(entry.file)
        entry.extension == "zip" &&
            com.hizvoice.filemanger.heavy.detectKind(entry.file) in setOf(
                com.hizvoice.filemanger.heavy.ImgKind.MODULE_ZIP,
                com.hizvoice.filemanger.heavy.ImgKind.RECOVERY_ZIP
            ) -> handlers.onDev(entry.file)
        // V1.1.0: APK/bundle tap opens the viewer (info first,
        // Install button inside) instead of installing blind.
        // TASK-C: before the archive branch — .apk is ZIP-kind so
        // the APK viewer can offer "Browse contents" (archive
        // browser, .xml entries decode as AXML there).
        entry.extension == "apk" -> handlers.onApk(entry.file)
        entry.extension in setOf("xapk", "apks", "apkm") -> handlers.onApk(entry.file)
        // V1.0.5: archives open in the built-in browser/extractor
        // (TASK-C: incl. .rar and split .7z.001).
        ArchiveSupport.isArchive(entry.file) -> handlers.onArchive(entry.file)
        entry.extension in setOf("gz", "xz", "bz2") ->
            onInfo("${entry.name} — single-file compression has no built-in viewer yet. Use ⋮ → Open with meanwhile.")
        // TASK-C: binary XML by magic, whatever the extension.
        Axml.isBinaryXml(entry.file) -> handlers.onAxml(entry.file)
        entry.extension in setOf("db", "sqlite", "sqlite3", "db3") ->
            handlers.onDatabase(entry.file)
        entry.extension == "pdf" -> handlers.onPdf(entry.file)
        com.hizvoice.filemanger.ui.reader.isImageFile(entry.file) ->
            handlers.onImage(
                entry.file,
                imageQueue.ifEmpty { listOf(entry.file) }
            )
        isMediaFile(entry.file) -> handlers.onMedia(
            entry.file,
            mediaQueue.ifEmpty { listOf(entry.file) }
        )
        com.hizvoice.filemanger.heavy.isOfficeFile(entry.file) ->
            handlers.onOffice(entry.file)
        entry.extension in setOf("doc", "ppt", "xls") ->
            onInfo("${entry.name} — legacy binary Office format; use ⋮ → Open with.")
        entry.extension in setOf("json", "xml") ->
            handlers.onStructured(entry.file)
        // V1.5.46: .sh tap -> script preview/run sheet,
        // never auto-run; View/Edit inside open the editor.
        entry.extension == "sh" -> handlers.onScript(entry.file)
        // V1.5.1: text-like extensions open the code editor
        // (.bat/.cmd/.ps1 scripts, more source languages,
        // subtitles, systemd units, …), plus the common
        // extensionless/dotfile names. .xml stays structured
        // above; .log/.conf were already here.
        entry.extension in setOf(
            "txt", "md", "log", "prop", "ini",
            "cfg", "conf", "csv", "yml", "yaml", "toml", "kt", "java",
            "c", "h", "cpp", "py", "js", "html", "css", "rc", "fstab",
            "bat", "cmd", "ps1", "psm1", "fish", "zsh", "bash",
            "hpp", "hh", "cc", "cxx", "cs", "go", "rs", "php", "rb",
            "pl", "lua", "sql", "gradle", "properties", "env",
            "gitignore", "dockerfile", "makefile", "cmake",
            "srt", "vtt", "ass", "reg", "inf", "desktop",
            "service", "timer", "mount"
        ) || entry.name.lowercase() in setOf(
            "dockerfile", "makefile", ".gitignore", ".env",
            ".dockerignore"
        ) -> handlers.onText(entry.file)
        else -> onInfo("${entry.name} — no built-in viewer for this type yet. Use ⋮ → Open with.")
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun FileRow(
    entry: FileEntry,
    isSelected: Boolean,
    actions: RowActions,
    selectionMode: Boolean = false,
    onToggleSelect: () -> Unit = {},
    // V1.0.7: folder count/size context (async + cached).
    showHidden: Boolean = false,
    rootEnabled: Boolean = false,
    roots: List<File> = emptyList(),
    // V1.0.5: when set, ⋮ opens the parent's floating pill menu
    // instead of this row's own chip sheet (More reopens the sheet
    // via the parent).
    onPill: ((FileEntry) -> Unit)? = null,
    highlighted: Boolean = false
) {
    var showActions by remember { mutableStateOf(false) }
    var showKitchen by remember { mutableStateOf(false) }
    var showScript by remember { mutableStateOf(false) }
    if (showKitchen) {
        KitchenActionSheet(
            file = entry.file,
            onDismiss = { showKitchen = false }
        )
    }
    if (showScript) {
        ScriptRunSheet(
            file = entry.file,
            onDismiss = { showScript = false },
            onView = { showScript = false; actions.onEdit() },
            onEdit = { showScript = false; actions.onEdit() }
        )
    }
    Card(
        colors = if (highlighted) {
            androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        } else {
            androidx.compose.material3.CardDefaults.cardColors()
        },
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                // In selection mode a tap toggles the checkbox instead
                // of opening the file (V1.0). No onLongClick: the
                // list-level drag-select modifier owns long-press
                // (long-press selects the anchor, sliding extends the
                // range); a row-level long-click would fire mid-drag
                // and toggle the anchor back off.
                onClick = { if (selectionMode) onToggleSelect() else actions.onOpen() }
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp)
        ) {
            if (selectionMode) {
                RoundCheckbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() }
                )
            }
            // V1.0.2: real thumbnails / per-type icons instead of one
            // generic document icon for everything.
            FileLeadingVisual(entry)
            Column(modifier = Modifier.weight(1f).padding(start = 12.dp)) {
                Text(entry.name, style = MaterialTheme.typography.bodyLarge)
                if (entry.isDirectory) {
                    FolderStatsText(entry.file, showHidden, rootEnabled, roots, entry.relativeDateText)
                } else {
                    Text(
                        "${entry.sizeText} • ${entry.relativeDateText}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            // Rows show only the ⋮ button (hidden in selection mode);
            // actions live in the sheet below.
            if (!selectionMode) {
                IconButton(onClick = {
                    if (onPill != null) onPill(entry) else showActions = true
                }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${entry.name}")
                }
            }
        }
    }

    // V0.1.5: ⋮ opens a chip-grid bottom sheet (the old dropdown rendered
    // pure black in dark mode). Same actions and semantics as before;
    // folders still have no Share.
    if (showActions) {
        ModalBottomSheet(
            onDismissRequest = { showActions = false },
            sheetState = rememberModalBottomSheetState(),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 8.dp)
            ) {
                Text(
                    entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2
                )
                Text(
                    if (entry.isDirectory) entry.relativeDateText
                    else "${entry.sizeText} • ${entry.relativeDateText}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(16.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!entry.isDirectory) {
                        ActionChip("Open with") {
                            showActions = false; actions.onOpenWith()
                        }
                    }
                    if (!entry.isDirectory && ArchiveSupport.isArchive(entry.file)) {
                        ActionChip("Extract") {
                            showActions = false; actions.onExtract()
                        }
                    }
                    if (!entry.isDirectory &&
                        KitchenActions.isKitchenFile(entry.file)
                    ) {
                        ActionChip("Kitchen") {
                            showActions = false; showKitchen = true
                        }
                    }
                    if (!entry.isDirectory &&
                        ScriptRunner.isScript(entry.file)
                    ) {
                        ActionChip("Run script") {
                            showActions = false; showScript = true
                        }
                    }
                    ActionChip("Copy") {
                        showActions = false; actions.onCopy()
                    }
                    ActionChip("Move") {
                        showActions = false; actions.onMove()
                    }
                    ActionChip("Select") {
                        showActions = false; actions.onSelect()
                    }
                    if (!entry.isDirectory) {
                        ActionChip("Share") {
                            showActions = false; actions.onShare()
                        }
                    }
                    ActionChip("Rename") {
                        showActions = false; actions.onRename()
                    }
                    ActionChip("Delete", destructive = true) {
                        showActions = false; actions.onDelete()
                    }
                    ActionChip("Properties") {
                        showActions = false; actions.onProperties()
                    }
                    if (!entry.isDirectory) {
                        ActionChip("Edit") {
                            showActions = false; actions.onEdit()
                        }
                        ActionChip("Hex") {
                            showActions = false; actions.onHex()
                        }
                        ActionChip("Compare") {
                            showActions = false; actions.onCompare()
                        }
                        ActionChip("Checksum") {
                            showActions = false; actions.onChecksum()
                        }
                        ActionChip("Split/Merge") {
                            showActions = false; actions.onSplitMerge()
                        }
                    }
                    ActionChip("Compress") {
                        showActions = false; actions.onCompress()
                    }
                    ActionChip("Bookmark") {
                        showActions = false; actions.onBookmark()
                    }
                    ActionChip("Open location") {
                        showActions = false; actions.onOpenLocation()
                    }
                    // TASK-C
                    ActionChip("Add to home screen") {
                        showActions = false; actions.onAddToHome()
                    }
                    ActionChip("Symlink") {
                        showActions = false; actions.onSymlink()
                    }
                }
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}


/**
 * V1.0.5: floating pill menu overlay (Hizvoice's reference: Share,
 * Copy, Cut, Delete, More — words only in a pill above the tab
 * bar). Shown on ⋮ tap; long-press still starts multi-select.
 * Share is files-only (existing rule), so folders show four items.
 * More opens the full chip sheet. Dismiss: outside tap (transparent
 * layer), back (parent ladder), scroll (parent), or any action.
 * Animated slide+fade; themed via surfaceContainerHigh so dark and
 * pure-black modes stay correct. The last entry is retained during
 * the exit animation so the pill doesn't blank while sliding out.
 */
@Composable
internal fun PillMenuOverlay(
    pillEntry: FileEntry?,
    actionsFor: (FileEntry) -> RowActions,
    onMore: (FileEntry) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // V1.5.17: Settings -> Menu style. Radial replaces the pill
    // on every surface that shows this overlay (Browse folders,
    // categories, search, Recent, Bookmarks); Pill is the
    // unchanged default. Read fresh on each recomposition so a
    // Settings change applies to the next menu opened.
    val context = LocalContext.current
    if (Settings.menuStyle(context) ==
        com.hizvoice.filemanger.data.MenuStyle.RADIAL
    ) {
        RadialMenuOverlay(
            pillEntry = pillEntry,
            actionsFor = actionsFor,
            onMore = onMore,
            onDismiss = onDismiss,
            modifier = modifier
        )
        return
    }
    var lastEntry by remember { mutableStateOf<FileEntry?>(null) }
    if (pillEntry != null) lastEntry = pillEntry
    val entry = pillEntry ?: lastEntry
    if (entry == null) return
    val actions = actionsFor(entry)
    // V1.5.45: Kitchen actions by magic-byte kind, direct
    // on the selected file (Browse/search/Recent/Bookmarks
    // all share this overlay).
    var kitchenFile by remember { mutableStateOf<File?>(null) }
    val isKitchen = remember(entry.file.absolutePath, entry.file.length()) {
        !entry.isDirectory && KitchenActions.isKitchenFile(entry.file)
    }
    kitchenFile?.let { file ->
        KitchenActionSheet(file = file, onDismiss = { kitchenFile = null })
    }
    var scriptFile by remember { mutableStateOf<File?>(null) }
    scriptFile?.let { file ->
        ScriptRunSheet(
            file = file,
            onDismiss = { scriptFile = null },
            onView = { scriptFile = null; actions.onEdit() },
            onEdit = { scriptFile = null; actions.onEdit() }
        )
    }
    Box(modifier = modifier.fillMaxSize()) {
        if (pillEntry != null) {
            // Outside-tap dismiss layer. It sits above the list but
            // below the pill; the pill's own clicks consume first.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember {
                            androidx.compose.foundation.interaction.MutableInteractionSource()
                        },
                        indication = null
                    ) { onDismiss() }
            )
        }
        AnimatedVisibility(
            visible = pillEntry != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
        ) {
            Surface(
                // V1.5.4: full width like the selection bar, so
                // the pinned More below always has room; the old
                // wrap-content Row overflowed phone width with
                // Share/Copy/Cut/Delete/Extract/Vault/More and
                // clipped More to "M" (Vault cut too).
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(36.dp),
                // Solid, not 94% glass: floating bars sit over
                // file names and must not let them bleed through.
                color = MaterialTheme.colorScheme.surfaceContainerHigh
                    .copy(alpha = 1f),
                tonalElevation = 3.dp,
                shadowElevation = 10.dp
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    // Actions scroll horizontally in the space
                    // left of More; Vault sits before Extract so
                    // it is fully visible without scrolling on
                    // phone widths.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState())
                    ) {
                        if (!entry.isDirectory) {
                            PillItem("Share", horizontalPadding = 10.dp) {
                                onDismiss(); actions.onShare()
                            }
                        }
                        PillItem("Copy", horizontalPadding = 10.dp) {
                            onDismiss(); actions.onCopy()
                        }
                        PillItem("Cut", horizontalPadding = 10.dp) {
                            onDismiss(); actions.onMove()
                        }
                        PillItem(
                            "Delete", destructive = true,
                            horizontalPadding = 10.dp
                        ) {
                            onDismiss(); actions.onDelete()
                        }
                        if (!entry.isDirectory) {
                            PillItem("Vault", horizontalPadding = 10.dp) {
                                onDismiss(); actions.onMoveToVault()
                            }
                        }
                        if (!entry.isDirectory &&
                            ArchiveSupport.isArchive(entry.file)
                        ) {
                            PillItem("Extract", horizontalPadding = 10.dp) {
                                onDismiss(); actions.onExtract()
                            }
                        }
                        if (isKitchen) {
                            PillItem("Kitchen", horizontalPadding = 10.dp) {
                                kitchenFile = entry.file
                                onDismiss()
                            }
                        }
                        if (!entry.isDirectory &&
                            ScriptRunner.isScript(entry.file)
                        ) {
                            PillItem("Run script", horizontalPadding = 10.dp) {
                                scriptFile = entry.file
                                onDismiss()
                            }
                        }
                    }
                    // More is pinned OUTSIDE the scroll area:
                    // always fully visible, never clipped.
                    PillItem("More", horizontalPadding = 10.dp) {
                        onMore(entry)
                    }
                }
            }
        }
    }
}


/**
 * Full action chip sheet (V0.1.5), extracted in V1.0.5 so the pill's
 * More can open it from the parent. Same actions/semantics; folders
 * have no Share/Open-with.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ActionChipSheet(
    entry: FileEntry,
    actions: RowActions,
    onDismiss: () -> Unit
) {
    var showKitchen by remember(entry.file.absolutePath) {
        mutableStateOf(false)
    }
    val isKitchen = remember(entry.file.absolutePath, entry.file.length()) {
        !entry.isDirectory && KitchenActions.isKitchenFile(entry.file)
    }
    if (showKitchen) {
        KitchenActionSheet(
            file = entry.file,
            onDismiss = { showKitchen = false }
        )
    }
    var showScript by remember(entry.file.absolutePath) {
        mutableStateOf(false)
    }
    if (showScript) {
        ScriptRunSheet(
            file = entry.file,
            onDismiss = { showScript = false },
            onView = { showScript = false; onDismiss(); actions.onEdit() },
            onEdit = { showScript = false; onDismiss(); actions.onEdit() }
        )
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp)
        ) {
            Text(entry.name, style = MaterialTheme.typography.titleMedium, maxLines = 2)
            Text(
                if (entry.isDirectory) entry.relativeDateText
                else "${entry.sizeText} • ${entry.relativeDateText}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(16.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!entry.isDirectory) {
                    ActionChip("Open with") { onDismiss(); actions.onOpenWith() }
                }
                if (!entry.isDirectory && ArchiveSupport.isArchive(entry.file)) {
                    ActionChip("Extract") { onDismiss(); actions.onExtract() }
                }
                if (isKitchen) {
                    ActionChip("Kitchen") { showKitchen = true }
                }
                if (!entry.isDirectory &&
                    ScriptRunner.isScript(entry.file)
                ) {
                    ActionChip("Run script") { showScript = true }
                }
                ActionChip("Copy") { onDismiss(); actions.onCopy() }
                ActionChip("Move") { onDismiss(); actions.onMove() }
                ActionChip("Select") { onDismiss(); actions.onSelect() }
                if (!entry.isDirectory) {
                    ActionChip("Share") { onDismiss(); actions.onShare() }
                }
                ActionChip("Rename") { onDismiss(); actions.onRename() }
                ActionChip("Delete", destructive = true) { onDismiss(); actions.onDelete() }
                ActionChip("Properties") { onDismiss(); actions.onProperties() }
                if (!entry.isDirectory) {
                    ActionChip("Edit") { onDismiss(); actions.onEdit() }
                    ActionChip("Hex") { onDismiss(); actions.onHex() }
                    ActionChip("Compare") { onDismiss(); actions.onCompare() }
                    ActionChip("Checksum") { onDismiss(); actions.onChecksum() }
                    ActionChip("Split/Merge") { onDismiss(); actions.onSplitMerge() }
                }
                if (!entry.isDirectory) {
                    ActionChip("Move to Vault") {
                        onDismiss(); actions.onMoveToVault()
                    }
                }
                ActionChip("Compress") { onDismiss(); actions.onCompress() }
                ActionChip("Bookmark") { onDismiss(); actions.onBookmark() }
                ActionChip("Copy path") { onDismiss(); actions.onCopyPath() }
                ActionChip("Open location") { onDismiss(); actions.onOpenLocation() }
                // TASK-C
                ActionChip("Add to home screen") { onDismiss(); actions.onAddToHome() }
                ActionChip("Symlink") { onDismiss(); actions.onSymlink() }
                ActionChip("Terminal here") { onDismiss(); actions.onTerminalHere() }
            }
            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

/**
 * V1.5.1 selection count badge: a floating pill reading
 * "N selected", rendered above the New folder FAB in Browse
 * folders, above the selection bar's right side in category/
 * search, and (via FloatingSelectionBar's wrapper) above the
 * bar in Recent.
 */
@Composable
internal fun SelectionCountBadge(
    count: Int,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp
    ) {
        Text(
            "$count selected",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        )
    }
}

/**
 * Floating selection bar (V1.0.2): pinned at the bottom above the
 * tab bar, always visible while scrolling/selecting. Carries
 * Select all, Copy, Move, Share, Bookmark (files and folders),
 * Delete (to Trash), Dev and Clear — actions only; the count
 * lives in SelectionCountBadge (V1.5.1). Shared by Browse
 * (incl. search results) and Recent. Browse passes
 * showCountBadge = false and places the badge itself (above
 * the New folder FAB); Recent keeps the default wrapper badge
 * above the bar's right side.
 */
@Composable
internal fun FloatingSelectionBar(
    count: Int,
    onSelectAll: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onClear: () -> Unit,
    onTools: () -> Unit = {},
    onBookmark: () -> Unit = {},
    onMoveToVault: () -> Unit = {},
    showCountBadge: Boolean = true,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.End
    ) {
        if (showCountBadge && count > 0) {
            SelectionCountBadge(count = count)
            Spacer(modifier = Modifier.height(8.dp))
        }
        // V1.0.6 (Hizvoice correction): words only, no icons, matching
        // the pill menu. Horizontally scrollable so Select all +
        // Copy/Cut/Share/Delete/Close fit small widths.
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            // Solid, not 94% glass (see pill menu, V1.5.4).
            color = MaterialTheme.colorScheme.surfaceContainerHigh
                .copy(alpha = 1f),
            tonalElevation = 3.dp,
            shadowElevation = 8.dp
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                // V1.5.4 overflow fix: actions scroll in the
                // space left of the pinned Close, at denser
                // 10dp padding, with Vault moved ahead of
                // Share/Bookmark so it is fully visible without
                // scrolling (it was cut at the edge before);
                // the rest are one swipe away, never clipped
                // mid-word at rest beyond the scroll edge.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState())
                ) {
                    PillItem("Select all", horizontalPadding = 10.dp) {
                        onSelectAll()
                    }
                    PillItem("Copy", horizontalPadding = 10.dp) { onCopy() }
                    PillItem("Cut", horizontalPadding = 10.dp) { onMove() }
                    PillItem("Vault", horizontalPadding = 10.dp) {
                        onMoveToVault()
                    }
                    PillItem("Share", horizontalPadding = 10.dp) { onShare() }
                    PillItem("Bookmark", horizontalPadding = 10.dp) {
                        onBookmark()
                    }
                    PillItem(
                        "Delete", destructive = true,
                        horizontalPadding = 10.dp
                    ) { onDelete() }
                    PillItem("Dev", horizontalPadding = 10.dp) { onTools() }
                }
                // Close pinned outside the scroll area: the way
                // out of selection is always fully visible.
                PillItem("Close", horizontalPadding = 10.dp) { onClear() }
            }
        }
    }
}

/**
 * V1.0.9 floating Paste pill: count + Paste/Cancel words, same
 * surface/shape as the floating selection bar.
 */
@Composable
internal fun FloatingPastePill(
    count: Int,
    move: Boolean,
    onPaste: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
            .copy(alpha = 1f),
        tonalElevation = 3.dp,
        shadowElevation = 8.dp
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            Text(
                "$count to ${if (move) "move" else "copy"}",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                modifier = Modifier.padding(start = 8.dp, end = 4.dp)
            )
            PillItem("Paste") { onPaste() }
            PillItem("Cancel") { onCancel() }
        }
    }
}

@Composable
internal fun SortChip(label: String, selected: Boolean, onClick: () -> Unit) {
    PillButton(
        label = if (selected) "✓ $label" else label,
        onClick = onClick,
        filled = selected
    )
}

// V0.1.6: text-only action chips (icons removed per phone feedback —
// "the icons aren't necessary, just words"). Delete keeps error styling.
@Composable
internal fun ActionChip(
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    // One pill size everywhere (ui/components/Pill.kt).
    PillButton(
        label = label,
        onClick = onClick,
        filled = destructive,
        destructive = destructive
    )
}

// ---- Entries cache (V1.0.1) ---------------------------------------------

/**
 * Everything one Browse list depends on. Two lists are the same
 * list only when every field matches, so a cached list can never be
 * shown for a different folder, query, category, sort, hidden
 * setting, mounted-root set or access state.
 */
private data class BrowseEntriesKey(
    val folderPath: String,
    val query: String,
    val category: FileCategory?,
    val sort: SortOrder,
    val showHidden: Boolean,
    val hasAccess: Boolean,
    val rootsKey: String,
    val rootEnabled: Boolean
)

/**
 * Last-known Browse lists for this process, keyed by
 * [BrowseEntriesKey]. An object (not remember state) so it
 * survives Browse leaving composition on tab/screen switches —
 * that reset is what flashed "Nothing here" on every return.
 * In-memory only, deliberately: folder/category/search lists are
 * too large and too volatile to persist like the category counts.
 * After a process restart the first load shows "Loading…" instead.
 *
 * Bounded: category lists cap at 300 entries and search at 200
 * (MediaStoreRepository / FileRepository limits), a folder list is
 * one directory's children, and at most [MAX_KEYS] lists are kept,
 * eldest evicted first. All access is on the main thread
 * (composition reads; the load effect writes after its IO block
 * returns), so no synchronisation is needed. Mutations clear the
 * whole cache via refresh() in BrowseScreen.
 */
private object BrowseEntriesCache {
    private const val MAX_KEYS = 24
    private val cache = linkedMapOf<BrowseEntriesKey, List<FileEntry>>()

    fun get(key: BrowseEntriesKey): List<FileEntry>? = cache[key]

    fun put(key: BrowseEntriesKey, entries: List<FileEntry>) {
        cache.remove(key)
        cache[key] = entries
        while (cache.size > MAX_KEYS) cache.remove(cache.keys.first())
    }

    fun clear() = cache.clear()
}

// ---- V1.0.7: folder stats, New folder, direct Extract -------------------

internal data class FolderStats(
    val fileCount: Int,
    val folderCount: Int,
    val totalBytes: Long
)

/** Process-lifetime cache so scrolling never recounts a folder. */
internal object FolderStatsCache {
    private val cache = mutableMapOf<String, FolderStats>()
    @Synchronized fun get(key: String): FolderStats? = cache[key]
    @Synchronized fun put(key: String, stats: FolderStats) {
        if (cache.size > 512) cache.clear()
        cache[key] = stats
    }
    @Synchronized fun clear() = cache.clear()
}

/**
 * Recursive contents count + size. Hidden entries follow the
 * Settings toggle. Root paths count via the root shell (find);
 * user-storage folders walk with plain File. Symlinks are not
 * followed (walkTopDown default), so loops cannot hang the count.
 */
internal fun folderStatsFor(
    dir: File,
    showHidden: Boolean,
    rootEnabled: Boolean,
    roots: List<File>
): FolderStats {
    val key = "${dir.absolutePath}|$showHidden|$rootEnabled"
    FolderStatsCache.get(key)?.let { return it }
    val stats = if (rootEnabled && RootFiles.needsRoot(dir, roots)) {
        val hiddenFilter = if (showHidden) "" else " ! -path '*/.*'"
        val result = RootShell.exec(
            "find ${RootShell.quote(dir.absolutePath)} -mindepth 1$hiddenFilter " +
                "-printf '%y %s\\n' 2>/dev/null | head -n 200000",
            timeoutMs = 30_000
        )
        var files = 0
        var folders = 0
        var bytes = 0L
        for (line in result.output.lineSequence()) {
            val parts = line.trim().split(" ")
            if (parts.size < 2) continue
            when (parts[0]) {
                "d" -> folders++
                "f" -> {
                    files++
                    bytes += parts[1].toLongOrNull() ?: 0L
                }
            }
        }
        FolderStats(files, folders, bytes)
    } else {
        var files = 0
        var folders = 0
        var bytes = 0L
        dir.walkTopDown()
            .onEnter { d ->
                d == dir || showHidden || !d.name.startsWith(".")
            }
            .forEach { item ->
                if (item == dir) return@forEach
                if (!showHidden && item.name.startsWith(".")) return@forEach
                if (item.isDirectory) {
                    folders++
                } else if (item.isFile) {
                    files++
                    bytes += item.length()
                }
            }
        FolderStats(files, folders, bytes)
    }
    FolderStatsCache.put(key, stats)
    return stats
}

@Composable
internal fun FolderStatsText(
    dir: File,
    showHidden: Boolean,
    rootEnabled: Boolean,
    roots: List<File>,
    dateText: String
) {
    var stats by remember(dir.absolutePath, showHidden, rootEnabled) {
        mutableStateOf<FolderStats?>(null)
    }
    LaunchedEffect(dir.absolutePath, showHidden, rootEnabled) {
        stats = withContext(Dispatchers.IO) {
            folderStatsFor(dir, showHidden, rootEnabled, roots)
        }
    }
    val current = stats
    Text(
        if (current == null) {
            dateText
        } else {
            "${current.fileCount + current.folderCount} item(s) • " +
                "${FileEntry.formatSize(current.totalBytes)} • $dateText"
        },
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1
    )
}

/** Create [name] inside [parentDir]; returns error text or null. */
internal fun createFolder(
    parentDir: File,
    name: String,
    rootEnabled: Boolean,
    roots: List<File>
): String? {
    val target = File(parentDir, name)
    val useRoot = rootEnabled && RootFiles.destNeedsRoot(parentDir, roots)
    val exists = if (useRoot) {
        RootShell.exists(target.absolutePath)
    } else {
        target.exists()
    }
    if (exists) return "\"$name\" already exists here."
    val ok = if (useRoot) {
        val made = RootShell.mkdirs(target.absolutePath)
        if (made && RootFiles.isUnderUserStorage(target, roots)) {
            RootShell.fixPerms(target.absolutePath, isDir = true)
        }
        made
    } else {
        target.mkdir()
    }
    return if (ok) null else "Could not create \"$name\" here."
}

@Composable
internal fun NewFolderDialog(
    parentDir: File,
    rootEnabled: Boolean,
    roots: List<File>,
    onDismiss: () -> Unit,
    onCreated: (String) -> Unit,
    onError: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    FilesAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New folder") },
        text = {
            Column {
                Text(
                    "In ${parentDir.absolutePath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; error = null },
                    singleLine = true,
                    label = { Text("Folder name") },
                    isError = error != null,
                    supportingText = error?.let { { Text(it) } }
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    val trimmed = name.trim()
                    when {
                        trimmed.isBlank() -> error = "Name cannot be empty."
                        trimmed.contains('/') -> error = "Name cannot contain /."
                        trimmed == "." || trimmed == ".." ->
                            error = "That name is reserved."
                        else -> {
                            busy = true
                            scope.launch {
                                val failure = withContext(Dispatchers.IO) {
                                    createFolder(parentDir, trimmed, rootEnabled, roots)
                                }
                                busy = false
                                if (failure == null) {
                                    onCreated(trimmed)
                                } else {
                                    error = failure
                                    onError(failure)
                                }
                            }
                        }
                    }
                }
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

/**
 * Direct extract without opening the archive browser (V1.0.7):
 * choose Extract all (subfolder named after the archive) or
 * Extract here (archive's own folder), then streaming progress
 * with Hide + Cancel — same engine and defaults as ArchiveScreen.
 *
 * V1.2.0: extraction runs in BackgroundTasks. Hide closes this
 * dialog (onDismiss) and the work continues with notification
 * progress + completion summary; reopening Extract on the same
 * archive reattaches to the running task. A visible dialog shows
 * the result with Open, as before.
 */
@Composable
internal fun ExtractArchiveDialog(
    archiveFile: File,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
    onOpenFolder: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val withNotifications = rememberNotificationGate()
    var taskId by remember {
        mutableStateOf(
            BackgroundTasks.findRunning(
                "extract:" + archiveFile.absolutePath
            )?.id
        )
    }
    var handledTaskId by remember { mutableStateOf<Long?>(null) }
    val task = taskId?.let { BackgroundTasks.tasks[it] }
    val extracting = task?.isRunning == true
    var resultMessage by remember { mutableStateOf<String?>(null) }
    var resultDest by remember { mutableStateOf<File?>(null) }
    var extractDest by remember { mutableStateOf<File?>(null) }
    // TASK-C: optional password for protected 7z/RAR.
    var archivePassword by remember { mutableStateOf("") }
    val parentDir = archiveFile.parentFile ?: File("/storage/emulated/0")
    val subfolder = File(parentDir, ArchiveSupport.baseName(archiveFile))
    // V1.5.46: ROM packages extract to FilesKitchen/Out.
    var isRom by remember { mutableStateOf(false) }
    LaunchedEffect(archiveFile.absolutePath) {
        isRom = withContext(Dispatchers.IO) {
            runCatching {
                com.hizvoice.filemanger.heavy.KitchenOutputs
                    .isRomArchive(
                        ArchiveSupport.listEntries(archiveFile)
                            .map { it.path }
                    )
            }.getOrDefault(false)
        }
    }
    fun extractDest(): File = if (isRom) {
        com.hizvoice.filemanger.heavy.KitchenOutputs.romExtractDir(
            android.os.Environment.getExternalStorageDirectory(),
            archiveFile
        )
    } else {
        subfolder
    }

    LaunchedEffect(task?.id, task?.status) {
        val current = task ?: return@LaunchedEffect
        if (current.isRunning || handledTaskId == current.id) {
            return@LaunchedEffect
        }
        handledTaskId = current.id
        resultDest = if (current.status == TaskStatus.SUCCEEDED) {
            extractDest
        } else {
            null
        }
        resultMessage = when (current.status) {
            TaskStatus.SUCCEEDED, TaskStatus.CANCELLED ->
                current.resultMessage
            TaskStatus.FAILED ->
                "Extract failed: ${current.resultMessage}"
            TaskStatus.RUNNING -> null
        }
    }

    fun start(destDir: File, label: String) {
        if (extracting) return
        withNotifications {
            handledTaskId = null
            extractDest = destDir
            taskId = BackgroundTasks.start(
                context = context,
                title = "$label ${archiveFile.name}",
                key = "extract:" + archiveFile.absolutePath
            ) { handle ->
                val pw = archivePassword
                    .takeIf { it.isNotEmpty() }?.toCharArray()
                val total = ArchiveSupport.listEntries(archiveFile, pw)
                    .filter { !it.isDirectory }
                    .sumOf { it.size }
                val result = ArchiveSupport.extract(
                    file = archiveFile,
                    destDir = destDir,
                    totalBytes = total,
                    password = pw,
                    isCancelled = { handle.isCancelled() },
                    onProgress = { entryName, done, tot ->
                        handle.progress(entryName, done, tot)
                    }
                )
                if (result.cancelled) handle.noteCancelled()
                buildString {
                    append(
                        if (result.cancelled) "$label cancelled. "
                        else "$label done. "
                    )
                    append(
                        "${result.extractedFiles} file(s), " +
                            "${FileEntry.formatSize(result.extractedBytes)} " +
                            "extracted to ${destDir.absolutePath}."
                    )
                    if (result.blockedEntries > 0) {
                        append(
                            " ${result.blockedEntries} unsafe entries blocked."
                        )
                    }
                }
            }
        }
    }

    FilesAlertDialog(
        onDismissRequest = { if (!extracting) onDismiss() },
        title = { Text(if (extracting) "Extracting…" else "Extract archive") },
        text = {
            val result = resultMessage
            val current = task
            if (result != null) {
                Text(result)
            } else if (extracting && current != null) {
                Column {
                    Text(
                        current.detail.ifBlank { "Preparing…" },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    if (current.totalBytes > 0) {
                        LinearProgressIndicator(
                            progress = {
                                (current.doneBytes.toFloat() /
                                    current.totalBytes.toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "${FileEntry.formatSize(current.doneBytes)} of " +
                                FileEntry.formatSize(current.totalBytes),
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        archiveFile.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2
                    )
                    // TASK-C
                    if (ArchiveSupport.mayNeedPassword(archiveFile)) {
                        OutlinedTextField(
                            value = archivePassword,
                            onValueChange = { archivePassword = it },
                            label = { Text("Password (if protected)") },
                            singleLine = true,
                            visualTransformation = androidx.compose.ui
                                .text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Button(
                        onClick = { start(extractDest(), "Extract all") },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (isRom) {
                                "Extract ROM → FilesKitchen/Out/" +
                                    archiveFile.nameWithoutExtension +
                                    "/extracted"
                            } else {
                                "Extract all → ${subfolder.name}/"
                            }
                        )
                    }
                    if (!isRom) {
                        androidx.compose.material3.OutlinedButton(
                            onClick = { start(parentDir, "Extract here") },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Extract here → ${parentDir.name}/") }
                    }
                }
            }
        },
        confirmButton = {
            if (extracting) {
                Row {
                    TextButton(onClick = onDismiss) { Text("Hide") }
                    TextButton(onClick = {
                        taskId?.let { BackgroundTasks.cancel(it) }
                    }) { Text("Cancel") }
                }
            } else if (resultMessage != null) {
                Row {
                    resultDest?.let { dest ->
                        TextButton(onClick = { onOpenFolder(dest) }) {
                            Text("Open folder")
                        }
                    }
                    TextButton(onClick = { onDone(resultMessage!!) }) {
                        Text("OK")
                    }
                }
            }
        },
        dismissButton = {
            if (!extracting && resultMessage == null) {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}

/**
 * V1.0.7 grid cell: thumbnail/icon, name, size + relative time
 * (folder count/size for folders), ⋮ pill access — same actions
 * as FileRow. Long-press multi-select is list-level drag-select.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileGridCell(
    entry: FileEntry,
    isSelected: Boolean,
    actions: RowActions,
    selectionMode: Boolean = false,
    onToggleSelect: () -> Unit = {},
    showHidden: Boolean = false,
    rootEnabled: Boolean = false,
    roots: List<File> = emptyList(),
    onPill: ((FileEntry) -> Unit)? = null,
    highlighted: Boolean = false
) {
    Card(
        colors = if (highlighted) {
            androidx.compose.material3.CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer
            )
        } else {
            androidx.compose.material3.CardDefaults.cardColors()
        },
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                // Long-press is owned by drag-select (see FileRow).
                onClick = { if (selectionMode) onToggleSelect() else actions.onOpen() }
            )
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 12.dp)
            ) {
                // Larger than the 44dp row visual: in a grid card
                // the thumbnail/artwork/icon IS the card's visual
                // (audio art + music badge, video frame, APK icon),
                // matching the Clean-tools grid previews.
                FileLeadingVisual(entry, size = 72.dp)
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    entry.name,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                if (entry.isDirectory) {
                    FolderStatsText(
                        entry.file, showHidden, rootEnabled, roots,
                        entry.relativeDateText
                    )
                } else {
                    Text(
                        "${entry.sizeText} • ${entry.relativeDateText}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
            }
            if (selectionMode) {
                RoundCheckbox(
                    checked = isSelected,
                    onCheckedChange = { onToggleSelect() },
                    modifier = Modifier.align(Alignment.TopStart)
                )
            } else if (onPill != null) {
                IconButton(
                    onClick = { onPill(entry) },
                    modifier = Modifier.align(Alignment.TopEnd)
                ) {
                    Icon(
                        Icons.Filled.MoreVert,
                        contentDescription = "More options for ${entry.name}"
                    )
                }
            }
        }
    }
}
