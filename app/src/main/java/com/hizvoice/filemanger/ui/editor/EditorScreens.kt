package com.hizvoice.filemanger.ui.editor

import com.hizvoice.filemanger.ui.components.FilesAlertDialog

import com.hizvoice.filemanger.ui.components.PillButton
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.editor.ChunkedLines
import com.hizvoice.filemanger.editor.DiffKind
import com.hizvoice.filemanger.editor.EDITOR_HIGHLIGHT_MAX_CHARS
import com.hizvoice.filemanger.editor.EDITOR_MAX_EDIT_BYTES
import com.hizvoice.filemanger.editor.LARGE_TEXT_MAX_BYTES
import com.hizvoice.filemanger.editor.JsonNode
import com.hizvoice.filemanger.editor.JsonParser
import com.hizvoice.filemanger.editor.ParseError
import com.hizvoice.filemanger.editor.TokenKind
import com.hizvoice.filemanger.editor.XmlNode
import com.hizvoice.filemanger.editor.asciiRow
import com.hizvoice.filemanger.editor.countOccurrences
import com.hizvoice.filemanger.editor.backupFileFor
import com.hizvoice.filemanger.editor.diffLines
import com.hizvoice.filemanger.editor.hexOffset
import com.hizvoice.filemanger.editor.hexRow
import com.hizvoice.filemanger.editor.highlightTokens
import com.hizvoice.filemanger.editor.jsonPretty
import com.hizvoice.filemanger.editor.linesFromCappedBytes
import com.hizvoice.filemanger.editor.parseHexSearch
import com.hizvoice.filemanger.editor.parseOffset
import com.hizvoice.filemanger.editor.parseXml
import com.hizvoice.filemanger.editor.readLinesCapped
import com.hizvoice.filemanger.editor.writeWithBackup
import com.hizvoice.filemanger.editor.xmlPretty
import com.hizvoice.filemanger.root.RootFiles
import com.hizvoice.filemanger.root.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile

// ---------------------------------------------------------------------------
// Shared file IO (plain + root). Root read goes through base64 so the
// line-based su protocol cannot mangle content; root write copies a
// cache temp over the target (existing inode keeps owner/permissions),
// after a root-side backup copy.
// ---------------------------------------------------------------------------

/**
 * V1.5.4: bounded read — NEVER file.readBytes() on a user file.
 * Plain path streams at most [maxBytes] (+1 to detect overflow);
 * root path caps at the source with `head -c` before base64, so a
 * huge root-only file cannot OOM the app either. Returns the bytes
 * plus whether the file continues past the cap.
 */
internal fun readFileSmartCapped(
    file: File,
    rootEnabled: Boolean,
    maxBytes: Int
): Pair<ByteArray, Boolean> {
    try {
        file.inputStream().buffered(64 * 1024).use { input ->
            val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
            val buf = ByteArray(64 * 1024)
            var remaining = maxBytes + 1
            while (remaining > 0) {
                val read = input.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            val bytes = out.toByteArray()
            return if (bytes.size > maxBytes) {
                bytes.copyOf(maxBytes) to true
            } else {
                bytes to false
            }
        }
    } catch (e: Exception) {
        if (!rootEnabled) throw e
        val result = RootShell.exec(
            "head -c ${maxBytes + 1} -- ${RootShell.quote(file.absolutePath)} | base64",
            timeoutMs = 30_000
        )
        if (!result.ok) {
            throw IllegalStateException("Root read failed: ${result.output.trim()}")
        }
        val bytes = Base64.decode(
            result.output.replace(Regex("\\s+"), ""), Base64.DEFAULT
        )
        // `head | base64` masks head's exit code: empty output for
        // a non-empty file means the root read actually failed.
        if (bytes.isEmpty() && file.length() > 0) {
            throw IllegalStateException("Root read failed for ${file.absolutePath}")
        }
        return if (bytes.size > maxBytes) {
            bytes.copyOf(maxBytes) to true
        } else {
            bytes to false
        }
    }
}

/**
 * Whole-file read for the structured/diff viewers, hard-capped:
 * over [MAX_STRUCTURED_BYTES] this throws a clear error instead of
 * ANR/OOM-ing on a multi-MB JSON/XML/log.
 */
internal fun readFileSmart(file: File, rootEnabled: Boolean): ByteArray {
    val (bytes, truncated) = readFileSmartCapped(
        file, rootEnabled, MAX_STRUCTURED_BYTES
    )
    if (truncated) {
        throw IllegalStateException(
            "File is over ${MAX_STRUCTURED_BYTES / 1024} KB — too large " +
                "for this view. Open it as text (large-file reader) or Hex."
        )
    }
    return bytes
}

private const val MAX_STRUCTURED_BYTES = 2 * 1024 * 1024

internal fun writeFileSmart(
    context: android.content.Context,
    file: File,
    content: ByteArray,
    rootEnabled: Boolean
): String {
    return try {
        val backup = writeWithBackup(file, content)
        "Saved. Backup: ${backup.name}"
    } catch (e: Exception) {
        if (!rootEnabled) throw e
        val backup = backupFileFor(file)
        val cp = RootShell.exec(
            "cp -p -- ${RootShell.quote(file.absolutePath)} " +
                RootShell.quote(backup.absolutePath),
            timeoutMs = 30_000
        )
        if (!cp.ok) throw IllegalStateException("Root backup failed: ${cp.output.trim()}")
        val tmp = File(context.cacheDir, "editor-${System.currentTimeMillis()}.tmp")
        tmp.writeBytes(content)
        val ok = RootShell.copyFile(tmp.absolutePath, file.absolutePath, fixDestPerms = false)
        tmp.delete()
        if (!ok) throw IllegalStateException("Root write failed for ${file.absolutePath}")
        "Saved (root). Backup: ${backup.name}"
    }
}

// ---------------------------------------------------------------------------
// Code / text editor
//
// V1.5.4 (phone verdict: long lines didn't wrap, title overlapped
// text, 1.2 MB log ANR'd):
//  - Soft word-wrap ON by default (Wrap pill toggles); wrap mode
//    drops the line-number gutter (numbers can't align with
//    wrapped rows) and shows the line count in the status line.
//  - Opaque Scaffold + TopAppBar: title can never bleed/overlap.
//  - Load is chunked off the main thread with progress. Files up
//    to EDITOR_MAX_EDIT_BYTES (512 KB) open editable; larger files
//    open read-only in a virtualized LazyColumn of lines streamed
//    in 64 KB chunks (capped preview), so a 1.2 MB log is instant
//    and a 100 MB log cannot OOM/ANR the app.
// ---------------------------------------------------------------------------

private data class EditorLoad(
    val editableText: String?,
    val large: ChunkedLines?,
    val fileSize: Long,
    val error: String?
)

private fun loadEditorFile(
    file: File,
    rootEnabled: Boolean,
    onProgress: (Long, Long) -> Unit
): EditorLoad {
    val size = file.length()
    return try {
        if (size > EDITOR_MAX_EDIT_BYTES) {
            // Known-large: stream lines, never whole-file bytes.
            val large = try {
                readLinesCapped(file, onProgress = onProgress)
            } catch (e: Exception) {
                if (!rootEnabled) throw e
                val (bytes, truncated) = readFileSmartCapped(
                    file, rootEnabled, LARGE_TEXT_MAX_BYTES
                )
                linesFromCappedBytes(bytes, truncated)
            }
            EditorLoad(null, large, size, null)
        } else {
            val (bytes, truncated) = readFileSmartCapped(
                file, rootEnabled, EDITOR_MAX_EDIT_BYTES
            )
            if (!truncated) {
                EditorLoad(String(bytes, Charsets.UTF_8), null, size, null)
            } else {
                // Size unknown up front (root-only file): it is
                // large after all — re-read as capped lines.
                val large = try {
                    readLinesCapped(file, onProgress = onProgress)
                } catch (e: Exception) {
                    if (!rootEnabled) throw e
                    val (big, bigTruncated) = readFileSmartCapped(
                        file, rootEnabled, LARGE_TEXT_MAX_BYTES
                    )
                    linesFromCappedBytes(big, bigTruncated)
                }
                EditorLoad(null, large, size, null)
            }
        }
    } catch (e: Exception) {
        EditorLoad(null, null, size, "Could not open: ${e.message}")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CodeEditorScreen(file: File, rootEnabled: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var largeLines by remember { mutableStateOf<ChunkedLines?>(null) }
    var fileSize by remember { mutableStateOf(0L) }
    var loaded by remember { mutableStateOf(false) }
    var loadProgress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var readOnly by remember { mutableStateOf(false) }
    var wrap by remember { mutableStateOf(true) }
    var dirty by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var showSearch by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var replaceWith by remember { mutableStateOf("") }
    val undoStack = remember { mutableListOf<String>() }
    val redoStack = remember { mutableListOf<String>() }
    var confirmExit by remember { mutableStateOf(false) }
    val largeListState = rememberLazyListState()
    val isLarge = largeLines != null
    val syntax = remember { SyntaxTransformation() }

    LaunchedEffect(file.absolutePath) {
        // All IO + decoding on IO; only state assignment returns
        // to the main thread (the old code assigned Compose state
        // from the IO thread and laid out 1.2 MB in one field).
        val result = withContext(Dispatchers.IO) {
            loadEditorFile(file, rootEnabled) { read, total ->
                if (total > 0) {
                    loadProgress = (read.toFloat() / total).coerceIn(0f, 1f)
                }
            }
        }
        fileSize = result.fileSize
        error = result.error
        if (result.large != null) {
            largeLines = result.large
            readOnly = true
        } else if (result.editableText != null) {
            field = TextFieldValue(result.editableText)
        }
        loadProgress = null
        loaded = true
    }

    // Undo snapshots are whole-text references: cap depth by text
    // size so 100 x 512 KB snapshots can't pile up in RAM.
    fun pushUndo(text: String) {
        undoStack += text
        val cap = when {
            text.length > 128 * 1024 -> 10
            text.length > 32 * 1024 -> 30
            else -> 100
        }
        while (undoStack.size > cap) undoStack.removeAt(0)
    }

    fun applyEdit(newText: String) {
        if (newText == field.text) return
        pushUndo(field.text)
        redoStack.clear()
        field = TextFieldValue(newText)
        dirty = true
    }

    fun save() {
        val text = field.text
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    writeFileSmart(
                        context, file,
                        text.toByteArray(Charsets.UTF_8), rootEnabled
                    )
                } catch (e: Exception) {
                    "Save failed: ${e.message}"
                }
            }
            if (!msg.startsWith("Save failed")) dirty = false
            status = msg
        }
    }

    // alpha=1f: glass themes make surface translucent (bleed-through).
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Text(
                        file.name + if (dirty) " *" else "",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { if (dirty) confirmExit = true else onBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 1f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                PillButton(
                    label = if (wrap) "Wrap ✓" else "Wrap",
                    filled = wrap,
                    onClick = { wrap = !wrap }
                )
                PillButton(
                    label = "Undo",
                    enabled = !isLarge,
                    onClick = {
                        if (undoStack.isNotEmpty()) {
                            redoStack += field.text
                            field = TextFieldValue(
                                undoStack.removeAt(undoStack.lastIndex)
                            )
                            dirty = true
                        }
                    }
                )
                PillButton(
                    label = "Redo",
                    enabled = !isLarge,
                    onClick = {
                        if (redoStack.isNotEmpty()) {
                            pushUndo(field.text)
                            field = TextFieldValue(
                                redoStack.removeAt(redoStack.lastIndex)
                            )
                            dirty = true
                        }
                    }
                )
                PillButton(label = "Find", onClick = { showSearch = !showSearch })
                if (isLarge) {
                    PillButton(label = "Read-only", enabled = false, onClick = {})
                } else {
                    PillButton(
                        label = if (readOnly) "Edit" else "Read",
                        onClick = { readOnly = !readOnly }
                    )
                }
                PillButton(
                    label = "Save",
                    filled = true,
                    enabled = dirty && !readOnly && !isLarge,
                    onClick = { save() }
                )
            }
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 1f))
        ) {
            error?.let {
                Text(
                    it, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp)
                )
            }
            status?.let {
                Text(
                    it, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            if (isLarge) {
                val large = largeLines!!
                Text(
                    "Large file (${fileSize / 1024} KB) — read-only, " +
                        "${large.lines.size} lines" +
                        if (large.truncated) {
                            " shown (preview capped; use Hex for the rest)"
                        } else {
                            ""
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            if (showSearch) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = searchQuery, onValueChange = { searchQuery = it },
                        label = { Text("Find") }, singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    if (!isLarge) {
                        OutlinedTextField(
                            value = replaceWith,
                            onValueChange = { replaceWith = it },
                            label = { Text("Replace") }, singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                Row(Modifier.padding(horizontal = 12.dp)) {
                    val large = largeLines
                    val count = remember(searchQuery, field.text, large) {
                        when {
                            searchQuery.isEmpty() -> 0
                            large != null -> large.lines.count {
                                it.contains(searchQuery)
                            }
                            else -> countOccurrences(field.text, searchQuery)
                        }
                    }
                    Text("$count match(es)", Modifier.padding(top = 12.dp))
                    Spacer(Modifier.width(12.dp))
                    if (large != null) {
                        TextButton(
                            enabled = count > 0,
                            onClick = {
                                val at = large.lines.indexOfFirst {
                                    it.contains(searchQuery)
                                }
                                if (at >= 0) {
                                    scope.launch {
                                        largeListState.scrollToItem(at)
                                    }
                                    status = "First match on line ${at + 1}"
                                }
                            }
                        ) { Text("Go to first") }
                    } else {
                        TextButton(
                            enabled = count > 0 && !readOnly,
                            onClick = {
                                applyEdit(
                                    field.text.replace(searchQuery, replaceWith)
                                )
                                status = "Replaced $count occurrence(s)"
                            }
                        ) { Text("Replace all") }
                    }
                }
            }
            when {
                !loaded -> Column(Modifier.padding(16.dp)) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(8.dp))
                    Text(
                        loadProgress?.let {
                            "Loading… ${(it * 100).toInt()}%"
                        } ?: "Loading…"
                    )
                }
                isLarge -> {
                    val large = largeLines!!
                    val gutterWidth =
                        (large.lines.size.toString().length * 8 + 16).dp
                    LazyColumn(
                        state = largeListState,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(
                            large.lines,
                            key = { index, _ -> index }
                        ) { index, line ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 1.dp)
                            ) {
                                Text(
                                    "${index + 1}",
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme
                                            .onSurfaceVariant
                                    ),
                                    modifier = Modifier.width(gutterWidth)
                                )
                                Text(
                                    line.ifEmpty { " " },
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    ),
                                    softWrap = wrap,
                                    overflow = if (wrap) {
                                        TextOverflow.Clip
                                    } else {
                                        TextOverflow.Visible
                                    },
                                    modifier = if (wrap) {
                                        Modifier.weight(1f)
                                    } else {
                                        Modifier.horizontalScroll(
                                            rememberScrollState()
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
                else -> {
                    val vScroll = rememberScrollState()
                    val hScroll = rememberScrollState()
                    val lineCount = remember(field.text) {
                        field.text.count { it == '\n' } + 1
                    }
                    if (wrap) {
                        Text(
                            "$lineCount lines",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 2.dp
                            )
                        )
                    }
                    Row(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(vScroll)
                            .then(
                                if (wrap) Modifier
                                else Modifier.horizontalScroll(hScroll)
                            )
                            .padding(8.dp)
                    ) {
                        if (!wrap) {
                            Text(
                                (1..lineCount).joinToString("\n"),
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                ),
                                modifier = Modifier.padding(end = 10.dp)
                            )
                        }
                        BasicTextField(
                            value = field,
                            onValueChange = { new ->
                                if (!readOnly) {
                                    if (new.text != field.text) {
                                        pushUndo(field.text)
                                        redoStack.clear()
                                        dirty = true
                                    }
                                    field = new
                                }
                            },
                            readOnly = readOnly,
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(
                                MaterialTheme.colorScheme.primary
                            ),
                            visualTransformation = syntax,
                            modifier = if (wrap) {
                                Modifier.weight(1f)
                            } else {
                                Modifier.fillMaxWidth()
                            }
                        )
                    }
                }
            }
        }
    }

    if (confirmExit) {
        FilesAlertDialog(
            onDismissRequest = { confirmExit = false },
            title = { Text("Unsaved changes") },
            text = { Text("Leave without saving ${file.name}?") },
            confirmButton = {
                TextButton(onClick = { confirmExit = false; onBack() }) {
                    Text("Leave")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmExit = false; save() }) {
                    Text("Save first")
                }
            }
        )
    }
}

private class SyntaxTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        // V1.5.4: regex-highlighting a huge text on every layout
        // was half the 1.2 MB ANR. Plain above the cap.
        if (text.text.length > EDITOR_HIGHLIGHT_MAX_CHARS) {
            return TransformedText(text, OffsetMapping.Identity)
        }
        val annotated = buildAnnotatedString {
            for (token in highlightTokens(text.text)) {
                val style = when (token.kind) {
                    TokenKind.KEYWORD -> SpanStyle(
                        color = Color(0xFF7C4DFF), fontWeight = FontWeight.Bold
                    )
                    TokenKind.STRING -> SpanStyle(color = Color(0xFF2E7D32))
                    TokenKind.COMMENT -> SpanStyle(color = Color(0xFF9E9E9E))
                    TokenKind.NUMBER -> SpanStyle(color = Color(0xFFEF6C00))
                    TokenKind.PROPERTY -> SpanStyle(color = Color(0xFF1565C0))
                    TokenKind.PLAIN -> SpanStyle()
                }
                withStyle(style) { append(token.text) }
            }
        }
        return TransformedText(annotated, OffsetMapping.Identity)
    }
}

// ---------------------------------------------------------------------------
// JSON / XML viewer (pretty + tree + edit)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StructuredViewerScreen(
    file: File,
    rootEnabled: Boolean,
    onBack: () -> Unit,
    onEdit: (File) -> Unit
) {
    var raw by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var treeMode by remember { mutableStateOf(true) }
    val isJson = file.extension.lowercase() == "json"

    LaunchedEffect(file.absolutePath) {
        val result: Pair<String?, String?> = withContext(Dispatchers.IO) {
            try {
                String(readFileSmart(file, rootEnabled), Charsets.UTF_8) to null
            } catch (e: Exception) {
                null to "Could not open: ${e.message}"
            }
        }
        raw = result.first
        error = result.second
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Text(
                        file.name, maxLines = 1, softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { treeMode = !treeMode }) {
                        Text(if (treeMode) "Pretty" else "Tree")
                    }
                    TextButton(onClick = { onEdit(file) }) { Text("Edit") }
                }
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val text = raw
            when {
                error != null -> Text(
                    error!!, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp)
                )
                text == null -> Text("Loading…", Modifier.padding(16.dp))
                else -> {
                    val parsed = remember(text) {
                        try {
                            if (isJson) JsonParser(text).parse() to null
                            else parseXml(text) to null
                        } catch (e: ParseError) {
                            val (line, col) = e.lineCol(text)
                            null to "Invalid ${if (isJson) "JSON" else "XML"}: " +
                                "${e.message} at line $line, column $col"
                        } catch (e: Exception) {
                            null to "Parse failed: ${e.message}"
                        }
                    }
                    val node = parsed.first
                    val parseError = parsed.second
                    Column(Modifier.fillMaxSize()) {
                        parseError?.let {
                            Text(
                                it, color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                        when {
                            node == null -> Text(
                                text,
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace, fontSize = 13.sp
                                ),
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp)
                            )
                            treeMode && node is JsonNode ->
                                LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
                                    item { JsonTree(node, "root", 0) }
                                }
                            treeMode && node is XmlNode ->
                                LazyColumn(Modifier.fillMaxSize().padding(12.dp)) {
                                    item { XmlTree(node, 0) }
                                }
                            else -> Text(
                                if (node is JsonNode) jsonPretty(node)
                                else xmlPretty(node as XmlNode),
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace, fontSize = 13.sp
                                ),
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun JsonTree(node: JsonNode, label: String, depth: Int) {
    var expanded by remember { mutableStateOf(depth < 2) }
    val indent = Modifier.padding(start = (depth * 16).dp)
    when (node) {
        is JsonNode.Obj -> {
            Text(
                "${if (expanded) "▾" else "▸"} $label {${node.entries.size}}",
                modifier = indent.clickable { expanded = !expanded }
                    .padding(vertical = 3.dp),
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            )
            if (expanded) node.entries.forEach { (k, v) -> JsonTree(v, k, depth + 1) }
        }
        is JsonNode.Arr -> {
            Text(
                "${if (expanded) "▾" else "▸"} $label [${node.items.size}]",
                modifier = indent.clickable { expanded = !expanded }
                    .padding(vertical = 3.dp),
                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            )
            if (expanded) node.items.forEachIndexed { i, v ->
                JsonTree(v, "[$i]", depth + 1)
            }
        }
        else -> Text(
            "$label: " + when (node) {
                is JsonNode.Str -> "\"${node.value}\""
                is JsonNode.Num -> node.raw
                is JsonNode.Bool -> node.value.toString()
                else -> "null"
            },
            modifier = indent.padding(vertical = 3.dp),
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        )
    }
}

@Composable
private fun XmlTree(node: XmlNode, depth: Int) {
    var expanded by remember { mutableStateOf(depth < 2) }
    val indent = Modifier.padding(start = (depth * 16).dp)
    val label = buildString {
        append("<${node.name}")
        if (node.attrs.isNotEmpty()) append(" ${node.attrs}")
        append(">")
        if (node.text.isNotEmpty()) append(" ${node.text.take(60)}")
    }
    if (node.children.isEmpty()) {
        Text(
            label, modifier = indent.padding(vertical = 3.dp),
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        )
    } else {
        Text(
            "${if (expanded) "▾" else "▸"} $label",
            modifier = indent.clickable { expanded = !expanded }
                .padding(vertical = 3.dp),
            style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        )
        if (expanded) node.children.forEach { XmlTree(it, depth + 1) }
    }
}

// ---------------------------------------------------------------------------
// Hex editor / viewer
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HexEditorScreen(file: File, rootEnabled: Boolean, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var workFile by remember { mutableStateOf<File?>(null) }
    var isRootCopy by remember { mutableStateOf(false) }
    var fileSize by remember { mutableStateOf(0L) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableStateOf(0) }
    var showJump by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var editOffset by remember { mutableStateOf<Long?>(null) }
    val listState = rememberLazyListState()
    val rows = ((fileSize + 15) / 16).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    LaunchedEffect(file.absolutePath) {
        val result: Triple<File?, Boolean, String?> =
            withContext(Dispatchers.IO) {
            try {
                when {
                    file.canRead() -> Triple(file, false, null)
                    rootEnabled -> {
                        val cached = RootFiles.copyToCache(context, file)
                            ?: throw IllegalStateException("Root copy failed")
                        Triple(cached, true, null)
                    }
                    else -> Triple(
                        null, false,
                        "Cannot read ${file.absolutePath} (root mode off?)"
                    )
                }
            } catch (e: Exception) {
                Triple(null, false, "Could not open: ${e.message}")
            }
        }
        workFile = result.first
        isRootCopy = result.second
        error = result.third
        fileSize = result.first?.length() ?: 0L
    }

    // One shared handle for row reads (was: open/seek/close a
    // RandomAccessFile per visible row during composition).
    // Reads stay bounded to 16 bytes; search/edit already chunk.
    val raf = remember(workFile) {
        workFile?.let {
            try { RandomAccessFile(it, "r") } catch (_: Exception) { null }
        }
    }
    androidx.compose.runtime.DisposableEffect(raf) {
        onDispose { try { raf?.close() } catch (_: Exception) { } }
    }

    fun readRow(row: Int): ByteArray {
        val handle = raf ?: return ByteArray(0)
        return try {
            synchronized(handle) {
                handle.seek(row * 16L)
                val buf = ByteArray(16)
                val read = handle.read(buf)
                if (read <= 0) ByteArray(0) else buf.copyOf(read)
            }
        } catch (_: Exception) {
            ByteArray(0)
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Text(
                        "${file.name} · $fileSize B", maxLines = 1,
                        softWrap = false, overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { showJump = true }) { Text("Jump") }
                    TextButton(onClick = { showSearch = true }) { Text("Search") }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            status?.let { Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            Text(
                "Tap a byte to edit (backup made first).",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(count = rows, key = { "$it-$refreshKey" }) { row ->
                    val bytes = remember(row, refreshKey, workFile) { readRow(row) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                    ) {
                        Text(
                            hexOffset(row * 16L),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace, fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
                            modifier = Modifier.padding(end = 10.dp)
                        )
                        bytes.forEachIndexed { i, b ->
                            Text(
                                "%02X".format(b),
                                style = TextStyle(
                                    fontFamily = FontFamily.Monospace, fontSize = 12.sp
                                ),
                                modifier = Modifier
                                    .clickable { editOffset = row * 16L + i }
                                    .padding(horizontal = 2.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            asciiRow(bytes),
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace, fontSize = 12.sp
                            )
                        )
                    }
                }
            }
        }
    }

    if (showJump) {
        var input by remember { mutableStateOf("") }
        FilesAlertDialog(
            onDismissRequest = { showJump = false },
            title = { Text("Jump to offset") },
            text = {
                OutlinedTextField(
                    value = input, onValueChange = { input = it },
                    label = { Text("0x1F00 or decimal") }, singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = parseOffset(input)
                    showJump = false
                    if (target == null || target < 0 || target >= fileSize) {
                        status = "Offset out of range (0..${fileSize - 1})"
                    } else {
                        scope.launch { listState.scrollToItem((target / 16).toInt()) }
                        status = "Offset ${hexOffset(target)}"
                    }
                }) { Text("Jump") }
            },
            dismissButton = {
                TextButton(onClick = { showJump = false }) { Text("Cancel") }
            }
        )
    }

    if (showSearch) {
        var input by remember { mutableStateOf("") }
        var asText by remember { mutableStateOf(false) }
        FilesAlertDialog(
            onDismissRequest = { showSearch = false },
            title = { Text("Search bytes") },
            text = {
                Column {
                    OutlinedTextField(
                        value = input, onValueChange = { input = it },
                        label = { Text(if (asText) "Text" else "Hex e.g. 7F 45 4C 46") },
                        singleLine = true
                    )
                    Row {
                        TextButton(onClick = { asText = false }) {
                            Text(if (asText) "Hex" else "Hex ✓")
                        }
                        TextButton(onClick = { asText = true }) {
                            Text(if (asText) "Text ✓" else "Text")
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showSearch = false
                    val needle = if (asText) input.toByteArray(Charsets.UTF_8)
                    else parseHexSearch(input)
                    if (needle == null || needle.isEmpty()) {
                        status = "Invalid search pattern"
                    } else {
                        scope.launch {
                            val hits = withContext(Dispatchers.IO) {
                                searchInFile(workFile, needle)
                            }
                            if (hits.isEmpty()) {
                                status = "Not found"
                            } else {
                                status = "${hits.size} hit(s); first at " +
                                    hexOffset(hits.first())
                                listState.scrollToItem((hits.first() / 16).toInt())
                            }
                        }
                    }
                }) { Text("Search") }
            },
            dismissButton = {
                TextButton(onClick = { showSearch = false }) { Text("Cancel") }
            }
        )
    }

    editOffset?.let { offset ->
        val current = remember(offset, refreshKey) {
            val f = workFile
            if (f == null) 0 else try {
                RandomAccessFile(f, "r").use { it.seek(offset); it.read() }
            } catch (_: Exception) { 0 }
        }
        var input by remember(offset) { mutableStateOf("%02X".format(current)) }
        FilesAlertDialog(
            onDismissRequest = { editOffset = null },
            title = { Text("Edit byte at ${hexOffset(offset)}") },
            text = {
                Column {
                    Text("Current: %02X (%d)".format(current, current))
                    OutlinedTextField(
                        value = input, onValueChange = { input = it.take(2) },
                        label = { Text("New hex byte") }, singleLine = true
                    )
                    Text(
                        "A timestamped backup copy is made before writing.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = input.toIntOrNull(16)
                    editOffset = null
                    if (value == null || value !in 0..255) {
                        status = "Invalid byte value"
                    } else {
                        scope.launch {
                            status = withContext(Dispatchers.IO) {
                                try {
                                    editByte(
                                        context, file, workFile!!, isRootCopy,
                                        offset, value.toByte(), rootEnabled
                                    )
                                } catch (e: Exception) {
                                    "Edit failed: ${e.message}"
                                }
                            }
                            refreshKey++
                        }
                    }
                }) { Text("Write byte") }
            },
            dismissButton = {
                TextButton(onClick = { editOffset = null }) { Text("Cancel") }
            }
        )
    }
}

private fun searchInFile(file: File?, needle: ByteArray, cap: Int = 200): List<Long> {
    if (file == null) return emptyList()
    val hits = mutableListOf<Long>()
    val chunk = 1 shl 20
    RandomAccessFile(file, "r").use { raf ->
        var base = 0L
        var carry = ByteArray(0)
        while (base < raf.length() && hits.size < cap) {
            val buf = ByteArray(chunk)
            raf.seek(base)
            val read = raf.read(buf)
            if (read <= 0) break
            val data = carry + buf.copyOf(read)
            val dataBase = base - carry.size
            var i = 0
            while (i <= data.size - needle.size && hits.size < cap) {
                var match = true
                for (j in needle.indices) {
                    if (data[i + j] != needle[j]) { match = false; break }
                }
                if (match) hits += dataBase + i
                i++
            }
            carry = data.takeLast((needle.size - 1).coerceAtLeast(0)).toByteArray()
            base += read
        }
    }
    return hits.distinct()
}

private fun editByte(
    context: android.content.Context,
    original: File,
    work: File,
    isRootCopy: Boolean,
    offset: Long,
    value: Byte,
    rootEnabled: Boolean
): String {
    // Backup the ORIGINAL first (root-aware), then patch.
    val backup = backupFileFor(original)
    if (isRootCopy) {
        val cp = RootShell.exec(
            "cp -p -- ${RootShell.quote(original.absolutePath)} " +
                RootShell.quote(backup.absolutePath),
            timeoutMs = 60_000
        )
        if (!cp.ok) throw IllegalStateException("Root backup failed")
    } else {
        original.copyTo(backup, overwrite = false)
    }
    RandomAccessFile(work, "rw").use { raf ->
        raf.seek(offset)
        raf.write(value.toInt())
    }
    if (isRootCopy) {
        if (!rootEnabled) throw IllegalStateException("Root mode off")
        val ok = RootShell.copyFile(
            work.absolutePath, original.absolutePath, fixDestPerms = false
        )
        if (!ok) throw IllegalStateException("Root write-back failed")
    }
    return "Byte ${hexOffset(offset)} written. Backup: ${backup.name}"
}

// ---------------------------------------------------------------------------
// Diff compare
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffScreen(first: File, second: File, rootEnabled: Boolean, onBack: () -> Unit) {
    var lines by remember { mutableStateOf<List<com.hizvoice.filemanger.editor.DiffLine>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(first.absolutePath, second.absolutePath) {
        val result = withContext(Dispatchers.IO) {
            try {
                val a = String(readFileSmart(first, rootEnabled), Charsets.UTF_8)
                val b = String(readFileSmart(second, rootEnabled), Charsets.UTF_8)
                diffLines(a, b) to null
            } catch (e: Exception) {
                null to "Compare failed: ${e.message}"
            }
        }
        lines = result.first
        error = result.second
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 1f),
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                title = {
                    Text(
                        "${first.name} ↔ ${second.name}", maxLines = 1,
                        softWrap = false, overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            val diff = lines
            if (diff == null && error == null) {
                Text("Comparing…", Modifier.padding(16.dp))
            } else if (diff != null) {
                val added = diff.count { it.kind == DiffKind.ADDED }
                val removed = diff.count { it.kind == DiffKind.REMOVED }
                Text(
                    "+$added added · −$removed removed",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                LazyColumn(Modifier.fillMaxSize()) {
                    items(count = diff.size) { index ->
                        val line = diff[index]
                        val bg = when (line.kind) {
                            DiffKind.ADDED -> Color(0x332E7D32)
                            DiffKind.REMOVED -> Color(0x33C62828)
                            DiffKind.SAME -> Color.Transparent
                        }
                        val sign = when (line.kind) {
                            DiffKind.ADDED -> "+"
                            DiffKind.REMOVED -> "−"
                            DiffKind.SAME -> " "
                        }
                        Text(
                            "$sign ${line.text}",
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace, fontSize = 12.sp
                            ),
                            softWrap = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(bg)
                                .padding(horizontal = 12.dp, vertical = 1.dp)
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Image tools (EXIF full, resize, rotate, convert) — dialog from viewer
// ---------------------------------------------------------------------------

@Composable
fun ImageToolsDialog(
    file: File,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exifText by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun run(label: String, block: () -> String) {
        busy = true
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                try { block() } catch (e: Exception) { "$label failed: ${e.message}" }
            }
            busy = false
            onDone(msg)
            onDismiss()
        }
    }

    FilesAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Image tools") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(file.name, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    scope.launch {
                        exifText = withContext(Dispatchers.IO) { fullExif(file) }
                    }
                }) { Text("EXIF details") }
                exifText?.let {
                    Text(
                        it,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace, fontSize = 11.sp
                        )
                    )
                }
                TextButton(enabled = !busy, onClick = {
                    run("Resize") { resizeImage(file, 0.5f) }
                }) { Text("Resize copy 50%") }
                TextButton(enabled = !busy, onClick = {
                    run("Resize") { resizeImage(file, 0.25f) }
                }) { Text("Resize copy 25%") }
                TextButton(enabled = !busy, onClick = {
                    run("Rotate") { rotateImage(file) }
                }) { Text("Rotate copy 90°") }
                TextButton(enabled = !busy, onClick = {
                    run("Convert") { convertImage(file, "png") }
                }) { Text("Convert copy to PNG") }
                TextButton(enabled = !busy, onClick = {
                    run("Convert") { convertImage(file, "jpg") }
                }) { Text("Convert copy to JPG") }
                TextButton(enabled = !busy, onClick = {
                    run("Convert") { convertImage(file, "webp") }
                }) { Text("Convert copy to WebP") }
                if (busy) Text("Working…")
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

private fun fullExif(file: File): String {
    return try {
        val exif = ExifInterface(file.absolutePath)
        val tags = listOf(
            ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH,
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL,
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_FOCAL_LENGTH,
            ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE,
            ExifInterface.TAG_GPS_ALTITUDE
        )
        val lines = tags.mapNotNull { tag ->
            exif.getAttribute(tag)?.let { "$tag: $it" }
        }
        if (lines.isEmpty()) "No EXIF data" else lines.joinToString("\n")
    } catch (e: Exception) {
        "EXIF unavailable: ${e.message}"
    }
}

private fun decodeGuarded(file: File): Bitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    while (bounds.outWidth / sample > 4096 || bounds.outHeight / sample > 4096) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeFile(file.absolutePath, opts)
        ?: throw IllegalStateException("Cannot decode image")
}

private fun outputFile(file: File, suffix: String, ext: String): File {
    val base = file.nameWithoutExtension
    var candidate = File(file.parentFile, "$base$suffix.$ext")
    var n = 1
    while (candidate.exists()) {
        candidate = File(file.parentFile, "$base$suffix ($n).$ext")
        n++
    }
    return candidate
}

private fun saveBitmap(bitmap: Bitmap, out: File, ext: String) {
    val format = when (ext) {
        "png" -> Bitmap.CompressFormat.PNG
        "webp" -> Bitmap.CompressFormat.WEBP_LOSSY
        else -> Bitmap.CompressFormat.JPEG
    }
    out.outputStream().use { bitmap.compress(format, 90, it) }
}

private fun resizeImage(file: File, factor: Float): String {
    val src = decodeGuarded(file)
    val w = (src.width * factor).toInt().coerceAtLeast(1)
    val h = (src.height * factor).toInt().coerceAtLeast(1)
    val scaled = Bitmap.createScaledBitmap(src, w, h, true)
    val ext = file.extension.lowercase().ifEmpty { "jpg" }
    val out = outputFile(file, "-${(factor * 100).toInt()}pct", ext)
    saveBitmap(scaled, out, ext)
    return "Saved ${out.name} (${w}×$h)"
}

private fun rotateImage(file: File): String {
    val src = decodeGuarded(file)
    val matrix = Matrix().apply { postRotate(90f) }
    val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    val ext = file.extension.lowercase().ifEmpty { "jpg" }
    val out = outputFile(file, "-rot90", ext)
    saveBitmap(rotated, out, ext)
    return "Saved ${out.name}"
}

private fun convertImage(file: File, ext: String): String {
    val src = decodeGuarded(file)
    val out = outputFile(file, "", ext)
    saveBitmap(src, out, ext)
    return "Saved ${out.name}"
}
