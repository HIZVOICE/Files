package com.hizvoice.filemanger.ui.clean

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hizvoice.filemanger.data.FileEntry
import com.hizvoice.filemanger.data.FileRepository
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.data.SmartCategory
import com.hizvoice.filemanger.data.SmartCleaner
import com.hizvoice.filemanger.data.SmartSuggestion
import com.hizvoice.filemanger.data.TrashRepository
import com.hizvoice.filemanger.data.ViewContexts
import com.hizvoice.filemanger.data.ViewMode
import com.hizvoice.filemanger.ui.components.OperationProgressDialog
import com.hizvoice.filemanger.ui.components.ViewModeToggle
import com.hizvoice.filemanger.ui.components.rememberOperationProgress
import com.hizvoice.filemanger.ui.components.PillButton
import com.hizvoice.filemanger.ui.components.RoundCheckbox
import com.hizvoice.filemanger.ui.components.dragSelectGrid
import com.hizvoice.filemanger.ui.components.dragSelectKey
import com.hizvoice.filemanger.ui.components.dragSelectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Smart Cleaner (V1.4.0): suggestion categories (duplicates,
 * watched videos, similar photos, old downloads, chat media,
 * big files, leftovers) from [SmartCleaner.scan].
 *
 * House rule: suggestions only — NOTHING is pre-checked and
 * nothing is deleted automatically. The user ticks items (or
 * Select all per category) and confirms; removal goes to the
 * Trash (retention in Settings), never straight to permanent delete.
 * keep=true items (e.g. the copy a duplicate set keeps) are
 * shown for context with a Keep badge and can never be
 * selected, including by drag-select.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartCleanerScreen(
    onBack: () -> Unit,
    onBarVisibilityChange: (Boolean) -> Unit = {}
) {
    val preview = rememberCleanPreview(onBarVisibilityChange)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf("Scanning…") }
    var suggestions by remember { mutableStateOf<List<SmartSuggestion>>(emptyList()) }
    val checked = remember { mutableStateListOf<File>() }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    var dragSnapshot by remember { mutableStateOf<List<File>>(emptyList()) }
    var message by remember { mutableStateOf<String?>(null) }
    // V1.5.15: move-to-trash progress.
    val operationProgress = rememberOperationProgress()
    var confirmTrash by remember { mutableStateOf(false) }
    var viewMode by remember {
        mutableStateOf(
            Settings.viewMode(context, ViewContexts.SMART_CLEANER, ViewMode.GRID)
        )
    }

    LaunchedEffect(Unit) {
        val roots = FileRepository.storageVolumes(context).map { it.root }
        suggestions = withContext(Dispatchers.IO) {
            SmartCleaner.scan(context, roots) { phase ->
                scope.launch(Dispatchers.Main) { status = phase }
            }
        }
        // Nothing pre-checked, ever — the user decides.
        checked.clear()
        scanning = false
    }

    val candidates = remember(suggestions) {
        suggestions.map { candidateEntry(it.file) }
    }

    if (CleanPreviewHost(preview)) return

    OperationProgressDialog(operationProgress)

    fun toggle(suggestion: SmartSuggestion) {
        if (suggestion.keep) return
        if (checked.contains(suggestion.file)) checked.remove(suggestion.file)
        else checked.add(suggestion.file)
    }

    // Own scaffold (ToolScaffold in CleanToolsScreens is private).
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Smart Cleaner", maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    ViewModeToggle(viewMode, ViewContexts.SMART_CLEANER) { viewMode = it }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                if (scanning) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(status, modifier = Modifier.padding(start = 12.dp))
                    }
                    return@Column
                }

                val reclaimable = suggestions
                    .filter { !it.keep }
                    .sumOf { it.sizeBytes }
                val selectedSize = suggestions
                    .filter { !it.keep && checked.contains(it.file) }
                    .sumOf { it.sizeBytes }
                // Summary header.
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Text(
                            "Up to ${FileEntry.formatSize(reclaimable)} reclaimable",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            "${suggestions.size} suggestions · " +
                                "nothing is deleted automatically",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                message?.let {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(it, color = MaterialTheme.colorScheme.primary)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Spacer(modifier = Modifier.height(12.dp))

                if (suggestions.isEmpty()) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "No suggestions. Storage looks tidy.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                } else {
                    // Sections in enum order, non-empty only.
                    // Drag-select index space = categories flattened
                    // in display order (headers carry no
                    // dragSelectKey); keep items occupy an index
                    // but can never become selected.
                    val sections = SmartCategory.values()
                        .map { category ->
                            category to suggestions.filter { it.category == category }
                        }
                        .filter { it.second.isNotEmpty() }
                    val flat = sections.flatMap { it.second }
                    val offsets = mutableMapOf<SmartCategory, Int>()
                    var running = 0
                    for ((category, sectionItems) in sections) {
                        offsets[category] = running
                        running += sectionItems.size
                    }
                    val isSelected: (Int) -> Boolean = { index ->
                        flat.getOrNull(index)?.let {
                            !it.keep && checked.contains(it.file)
                        } ?: false
                    }
                    val onDragStart: (Int, Boolean) -> Unit = { _, _ ->
                        dragSnapshot = checked.toList()
                    }
                    val onDragRange: (IntRange, Boolean) -> Unit = { range, select ->
                        val rangeFiles = range
                            .mapNotNull { flat.getOrNull(it) }
                            .filter { !it.keep }
                            .map { it.file }
                        val rangeSet = rangeFiles.toSet()
                        checked.clear()
                        checked.addAll(
                            if (select) (dragSnapshot + rangeFiles).distinct()
                            else dragSnapshot.filterNot { it in rangeSet }
                        )
                    }

                    if (viewMode == ViewMode.GRID) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            state = gridState,
                            modifier = Modifier.weight(1f).dragSelectGrid(
                                state = gridState,
                                totalCount = flat.size,
                                isSelected = isSelected,
                                onDragStart = onDragStart,
                                onDragRange = onDragRange
                            ),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            sections.forEach { (category, sectionItems) ->
                                item(span = { GridItemSpan(2) }) {
                                    SmartCategoryHeader(category, sectionItems, checked)
                                }
                                gridItemsIndexed(
                                    sectionItems,
                                    key = { index, _ ->
                                        dragSelectKey((offsets[category] ?: 0) + index)
                                    }
                                ) { _, suggestion ->
                                    val isChecked = !suggestion.keep &&
                                        checked.contains(suggestion.file)
                                    Card(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            toggle(suggestion)
                                        }
                                    ) {
                                        Column(modifier = Modifier.padding(8.dp)) {
                                            DeletionCandidateGridPreview(
                                                entry = candidateEntry(suggestion.file),
                                                onPreview = {
                                                    preview.open(
                                                        context,
                                                        candidateEntry(suggestion.file),
                                                        candidates
                                                    ) { message = it }
                                                },
                                                checked = if (suggestion.keep) null
                                                else isChecked,
                                                onToggle = if (suggestion.keep) null
                                                else ({ toggle(suggestion) })
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                suggestion.file.name,
                                                maxLines = 2,
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            Text(
                                                suggestion.reason,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme
                                                    .onSurfaceVariant
                                            )
                                            Row(
                                                verticalAlignment =
                                                    Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    FileEntry.formatSize(
                                                        suggestion.sizeBytes
                                                    ),
                                                    style = MaterialTheme.typography
                                                        .bodySmall,
                                                    color = MaterialTheme.colorScheme
                                                        .onSurfaceVariant
                                                )
                                                if (suggestion.keep) {
                                                    Spacer(Modifier.width(8.dp))
                                                    KeepBadge()
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.weight(1f).dragSelectList(
                                state = listState,
                                totalCount = flat.size,
                                columns = 1,
                                isSelected = isSelected,
                                onDragStart = onDragStart,
                                onDragRange = onDragRange
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            sections.forEach { (category, sectionItems) ->
                                item {
                                    SmartCategoryHeader(category, sectionItems, checked)
                                }
                                itemsIndexed(
                                    sectionItems,
                                    key = { index, _ ->
                                        dragSelectKey((offsets[category] ?: 0) + index)
                                    }
                                ) { _, suggestion ->
                                    val isChecked = !suggestion.keep &&
                                        checked.contains(suggestion.file)
                                    Card(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .clickable { toggle(suggestion) }
                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                        ) {
                                            if (suggestion.keep) {
                                                KeepBadge()
                                            } else {
                                                RoundCheckbox(
                                                    checked = isChecked,
                                                    onCheckedChange = { toggle(suggestion) }
                                                )
                                            }
                                            DeletionCandidateThumbnail(
                                                entry = candidateEntry(suggestion.file),
                                                onPreview = {
                                                    preview.open(
                                                        context,
                                                        candidateEntry(suggestion.file),
                                                        candidates
                                                    ) { message = it }
                                                }
                                            )
                                            Column(
                                                modifier = Modifier.weight(1f)
                                                    .padding(start = 12.dp)
                                            ) {
                                                Text(
                                                    suggestion.file.name,
                                                    style = MaterialTheme.typography
                                                        .bodyMedium
                                                )
                                                Text(
                                                    suggestion.reason,
                                                    style = MaterialTheme.typography
                                                        .bodySmall,
                                                    color = MaterialTheme.colorScheme
                                                        .onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                FileEntry.formatSize(suggestion.sizeBytes),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Button(
                    onClick = { confirmTrash = true },
                    enabled = checked.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        "Move selected to Trash " +
                            "(${FileEntry.formatSize(selectedSize)})"
                    )
                }

                if (confirmTrash) {
                    FilesAlertDialog(
                        onDismissRequest = { confirmTrash = false },
                        title = { Text("Move to Trash?") },
                        text = {
                            Text(
                                "Move ${checked.size} item(s) " +
                                    "(${FileEntry.formatSize(selectedSize)}) " +
                                    "to the Trash? They stay there for ${Settings.trashRetentionDays(context)} days " +
                                    "and can be restored."
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmTrash = false
                                scope.launch {
                                    val targets = checked.toList()
                                    val totalBytes =
                                        withContext(Dispatchers.IO) {
                                            targets.sumOf {
                                                TrashRepository
                                                    .totalSize(it)
                                            }
                                        }
                                    val (trashedItems, failed) =
                                        operationProgress.run(
                                            title = "Moving to Trash…",
                                            totalItems = targets.size,
                                            totalBytes = totalBytes
                                        ) { report ->
                                            withContext(Dispatchers.IO) {
                                                TrashRepository
                                                    .moveToTrashWithProgress(
                                                        targets, report
                                                    )
                                            }
                                        }
                                    operationProgress.finish(
                                        failed.map { it.name }
                                    )
                                    suggestions = suggestions.filter {
                                        !targets.contains(it.file) ||
                                            failed.contains(it.file)
                                    }
                                    checked.clear()
                                    message =
                                        "Moved ${trashedItems.size} " +
                                            "item(s) to the Trash" +
                                            if (failed.isNotEmpty()) {
                                                " — ${failed.size} failed"
                                            } else ""
                                }
                            }) { Text("Move to Trash") }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmTrash = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        }
    }
}

/** "Keep" pill for suggestions that must never be selected. */
@Composable
private fun KeepBadge() {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            "Keep",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/**
 * Section header: "<label> · <count> · <size>" plus a
 * Select all / Clear pill covering the selectable (!keep)
 * items of this category only.
 */
@Composable
private fun SmartCategoryHeader(
    category: SmartCategory,
    sectionItems: List<SmartSuggestion>,
    checked: MutableList<File>
) {
    val selectable = sectionItems.filter { !it.keep }
    val allSelected = selectable.isNotEmpty() &&
        selectable.all { checked.contains(it.file) }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "${category.label} · ${sectionItems.size} · " +
                FileEntry.formatSize(sectionItems.sumOf { it.sizeBytes }),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f)
        )
        if (selectable.isNotEmpty()) {
            PillButton(
                if (allSelected) "Clear" else "Select all",
                onClick = {
                    if (allSelected) {
                        checked.removeAll(selectable.map { it.file }.toSet())
                    } else {
                        selectable.forEach {
                            if (!checked.contains(it.file)) checked.add(it.file)
                        }
                    }
                }
            )
        }
    }
}
