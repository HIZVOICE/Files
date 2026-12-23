package com.hizvoice.filemanger.ui.terminal

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.data.Settings
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TermGreen = Color(0xFF33FF66)
private val TermWhite = Color(0xFFE8E8E8)
private val TermDim = Color(0xFF9A9A9A)

private fun stripAnsi(s: String): String =
    s.replace(Regex("\u001B\\[[0-9;?]*[A-Za-z]"), "")
        .replace(Regex("\u001B\\][^\u0007]*\u0007"), "")
        .replace("\r\n", "\n").replace("\r", "\n")

/**
 * V1.5.22 CMD black box terminal: real PTY shell (persistent
 * cd/pipes/su), history, tab completion, extra-keys row,
 * Ctrl+C/Z, copy/paste, save log, root toggle, pinch zoom,
 * bundled adb with remembered wireless pairing.
 */
@Composable
fun TerminalScreen(
    startDir: File,
    embedded: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var output by remember { mutableStateOf("") }
    var input by remember { mutableStateOf("") }
    var cwdLabel by remember { mutableStateOf(startDir.absolutePath) }
    var root by remember { mutableStateOf(false) }
    var fontSize by remember { mutableFloatStateOf(13f) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
    var adbStatus by remember {
        mutableStateOf(if (AdbManager.isPaired(context)) "adb paired" else "adb not paired")
    }
    var showPair by remember { mutableStateOf(false) }
    var history by remember {
        mutableStateOf(
            context.getSharedPreferences("files_terminal", 0)
                .getString("history", "")!!.split("\n").filter { it.isNotBlank() }
        )
    }
    var histIndex by remember { mutableIntStateOf(-1) }
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }

    val session = remember {
        try {
            val bin = AdbManager.binDir(context)
            val env = mutableMapOf(
                "TERM" to "xterm-256color",
                "HOME" to Environment.getExternalStorageDirectory().absolutePath,
                "PATH" to bin.absolutePath + ":/system/bin:/system/xbin:/vendor/bin",
                "PS1" to "\$PWD > ",
                "TMPDIR" to context.cacheDir.absolutePath
            )
            env.putAll(AdbManager.env(context))
            // adb HOME must win for key storage
            env["HOME"] = AdbManager.homeDir(context).absolutePath
            PtySession(startDir, env)
        } catch (e: Exception) {
            null
        }
    }

    LaunchedEffect(session) {
        if (session == null) {
            output = "PTY failed to start\n"
            return@LaunchedEffect
        }
        output = "Files Terminal — PTY shell. adb bundled; " +
            "pair once, remembered. Type 'adb devices'.\n"
        withContext(Dispatchers.IO) {
            val buf = ByteArray(8192)
            try {
                while (true) {
                    val n = session.input.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        val text = stripAnsi(String(buf, 0, n, Charsets.UTF_8))
                        withContext(Dispatchers.Main) {
                            output = (output + text).takeLast(200_000)
                            // prompt path tracking: last "… > " line
                            Regex("""(?m)^(/[^>\n]*) > ?$""").findAll(output)
                                .lastOrNull()?.let { cwdLabel = it.groupValues[1] }
                        }
                    }
                }
            } catch (_: Exception) {}
            withContext(Dispatchers.Main) { output += "\n[shell exited]\n" }
        }
    }
    LaunchedEffect(output) { scroll.animateScrollTo(scroll.maxValue) }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        // Auto-reconnect remembered adb (after reboot: user only
        // turns Wireless debugging ON, then opens CMD).
        if (AdbManager.isPaired(context)) {
            AdbManager.discoverAndConnect(context) { adbStatus = it }
        }
    }
    DisposableEffect(Unit) { onDispose { session?.close() } }

    fun send(text: String) { session?.write(text) }

    fun submit() {
        var cmd = input
        input = ""; histIndex = -1
        if (ctrlArmed && cmd.isNotEmpty()) {
            val c = cmd[0].uppercaseChar()
            if (c in '@'..'_') send(((c.code - 64).toChar()).toString())
            ctrlArmed = false
            return
        }
        if (altArmed) { send("\u001B"); altArmed = false }
        if (cmd.isNotBlank()) {
            history = (history + cmd).takeLast(200)
            context.getSharedPreferences("files_terminal", 0).edit()
                .putString("history", history.joinToString("\n")).apply()
        }
        send(cmd + "\n")
    }

    fun complete() {
        val token = input.substringAfterLast(' ').substringAfterLast('|').trim()
        if (token.isEmpty()) return
        val slash = token.lastIndexOf('/')
        val dirPart = if (slash >= 0) token.substring(0, slash + 1) else ""
        val prefix = if (slash >= 0) token.substring(slash + 1) else token
        val base = when {
            dirPart.startsWith("/") -> File(dirPart)
            dirPart.isNotEmpty() -> File(cwdLabel, dirPart)
            input.trim() == token -> null // command position
            else -> File(cwdLabel)
        }
        val candidates = mutableListOf<String>()
        if (base != null) {
            base.listFiles()?.forEach {
                if (it.name.startsWith(prefix)) {
                    candidates += it.name + if (it.isDirectory) "/" else ""
                }
            }
        } else {
            listOf("/system/bin", "/system/xbin", AdbManager.binDir(context).absolutePath)
                .forEach { d ->
                    File(d).list()?.forEach { if (it.startsWith(prefix)) candidates += it }
                }
            File(cwdLabel).list()?.forEach { if (it.startsWith(prefix)) candidates += it }
        }
        when {
            candidates.size == 1 ->
                input = input.dropLast(prefix.length) + candidates[0]
            candidates.size > 1 -> {
                output += "\n" + candidates.sorted().joinToString("  ") + "\n"
                // common prefix
                var common = candidates[0]
                candidates.forEach { c ->
                    while (!c.startsWith(common)) common = common.dropLast(1)
                }
                if (common.length > prefix.length) {
                    input = input.dropLast(prefix.length) + common
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        // Title bar like PC CMD
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF1A1A1A))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!embedded) {
                Text("←", color = TermWhite, fontSize = 18.sp,
                    modifier = Modifier.clickable { onBack() }.padding(6.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Files Terminal — $adbStatus",
                    color = TermWhite, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                Text(cwdLabel, color = TermDim,
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1)
            }
            listOf(
                "ADB" to {
                    if (AdbManager.isPaired(context)) {
                        adbStatus = "adb connecting…"
                        AdbManager.discoverAndConnect(context) { adbStatus = it }
                    } else showPair = true
                },
                (if (root) "ROOT#" else "root") to {
                    if (!root && !Settings.rootEnabled(context)) {
                        output += "\nEnable Root in Settings first.\n"
                    } else {
                        root = !root
                        send(if (root) "su\n" else "exit\n")
                    }
                },
                "Save" to {
                    scope.launch {
                        val name = "FilesTerminal-${System.currentTimeMillis()}.txt"
                        val dest = File(
                            Environment.getExternalStoragePublicDirectory(
                                Environment.DIRECTORY_DOWNLOADS
                            ), name
                        )
                        withContext(Dispatchers.IO) {
                            try { dest.writeText(output) } catch (_: Exception) {}
                        }
                        output += "\n[log saved Download/$name]\n"
                    }
                },
                "Copy" to { clipboard.setText(AnnotatedString(output)) },
                "Clear" to { output = "" }
            ).forEach { (label, action) ->
                Text(label, color = TermGreen, fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    modifier = Modifier.clickable { action() }.padding(6.dp))
            }
        }

        // Black box output, selectable, pinch zoom
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        fontSize = (fontSize * zoom).coerceIn(9f, 26f)
                    }
                }
                .clickable { focus.requestFocus() }
        ) {
            SelectionContainer {
                Text(
                    output,
                    color = TermWhite,
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize * 1.35f).sp,
                    modifier = Modifier.fillMaxSize()
                        .verticalScroll(scroll).padding(8.dp)
                )
            }
        }

        // Prompt input line
        Row(
            Modifier.fillMaxWidth().background(Color.Black)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${cwdLabel.substringAfterLast('/').ifBlank { "/" }} ${if (root) "#" else ">"} ",
                color = TermGreen, fontFamily = FontFamily.Monospace,
                fontSize = fontSize.sp, maxLines = 1
            )
            BasicTextField(
                value = input,
                onValueChange = { input = it },
                textStyle = TextStyle(
                    color = TermWhite, fontFamily = FontFamily.Monospace,
                    fontSize = fontSize.sp
                ),
                cursorBrush = SolidColor(TermGreen),
                singleLine = true,
                modifier = Modifier.weight(1f).focusRequester(focus)
                    .onPreviewKeyEvent { ev ->
                        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        when {
                            ev.key == Key.Enter -> { submit(); true }
                            ev.key == Key.Tab -> { complete(); true }
                            ev.key == Key.DirectionUp -> {
                                if (history.isNotEmpty()) {
                                    histIndex = if (histIndex < 0) history.lastIndex
                                        else (histIndex - 1).coerceAtLeast(0)
                                    input = history[histIndex]
                                }; true
                            }
                            ev.key == Key.DirectionDown -> {
                                if (histIndex >= 0) {
                                    histIndex++
                                    input = if (histIndex > history.lastIndex) {
                                        histIndex = -1; ""
                                    } else history[histIndex]
                                }; true
                            }
                            ev.isCtrlPressed && ev.key == Key.C -> { send("\u0003"); true }
                            ev.isCtrlPressed && ev.key == Key.Z -> { send("\u001A"); true }
                            ev.isCtrlPressed && ev.key == Key.D -> { send("\u0004"); true }
                            ev.isCtrlPressed && ev.key == Key.L -> { output = ""; true }
                            else -> false
                        }
                    }
            )
            // Blinking block cursor
            var blink by remember { mutableStateOf(true) }
            LaunchedEffect(Unit) { while (true) { delay(530); blink = !blink } }
            Box(
                Modifier.size(width = 9.dp, height = 18.dp)
                    .background(if (blink) TermGreen else Color.Black)
            )
            Text("⏎", color = TermGreen, fontSize = 18.sp,
                modifier = Modifier.clickable { submit() }.padding(8.dp))
        }

        // Extra-keys row
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF111111))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 4.dp)
        ) {
            val keys: List<Pair<String, () -> Unit>> = listOf(
                "ESC" to { send("\u001B") },
                "TAB" to { complete() },
                (if (ctrlArmed) "CTRL*" else "CTRL") to { ctrlArmed = !ctrlArmed },
                (if (altArmed) "ALT*" else "ALT") to { altArmed = !altArmed },
                "^C" to { send("\u0003") },
                "^Z" to { send("\u001A") },
                "↑" to {
                    if (history.isNotEmpty()) {
                        histIndex = if (histIndex < 0) history.lastIndex
                            else (histIndex - 1).coerceAtLeast(0)
                        input = history[histIndex]
                    }
                },
                "↓" to {
                    if (histIndex >= 0) {
                        histIndex++
                        input = if (histIndex > history.lastIndex) {
                            histIndex = -1; ""
                        } else history[histIndex]
                    }
                },
                "←" to { send("\u001B[D") },
                "→" to { send("\u001B[C") },
                "HOME" to { send("\u001B[H") },
                "END" to { send("\u001B[F") },
                "PGUP" to { send("\u001B[5~") },
                "PGDN" to { send("\u001B[6~") },
                "/" to { input += "/" },
                "-" to { input += "-" },
                "|" to { input += "|" },
                "Paste" to {
                    clipboard.getText()?.text?.let { input += it.replace("\n", " ") }
                },
                "Forget adb" to {
                    scope.launch(Dispatchers.IO) {
                        AdbManager.forget(context)
                        withContext(Dispatchers.Main) { adbStatus = "adb not paired" }
                    }
                }
            )
            keys.forEach { (label, action) ->
                Text(
                    label, color = TermWhite, fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .padding(horizontal = 3.dp)
                        .background(Color(0xFF2A2A2A))
                        .clickable { action() }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }

    if (showPair) {
        var hostPort by remember { mutableStateOf("127.0.0.1:") }
        var code by remember { mutableStateOf("") }
        var result by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPair = false },
            title = { Text("Pair adb (once, remembered)") },
            text = {
                Column {
                    Text(
                        "Developer options → Wireless debugging → " +
                            "Pair device with pairing code. Enter IP:port " +
                            "and 6-digit code. After reboot, only turn " +
                            "Wireless debugging ON — Files reconnects itself. " +
                            "OTG other phone: adb USB needs host permission " +
                            "Android may refuse; wireless is the reliable route."
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(hostPort, { hostPort = it },
                        label = { Text("IP:pairing-port") }, singleLine = true)
                    OutlinedTextField(code, { code = it },
                        label = { Text("Pairing code") }, singleLine = true)
                    if (result.isNotBlank()) Text(result)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        result = "Pairing…"
                        val out = withContext(Dispatchers.IO) {
                            AdbManager.pair(context, hostPort, code)
                        }
                        result = out
                        if (AdbManager.isPaired(context)) {
                            adbStatus = "adb paired — connecting…"
                            AdbManager.discoverAndConnect(context) { adbStatus = it }
                            showPair = false
                        }
                    }
                }) { Text("Pair") }
            },
            dismissButton = {
                TextButton(onClick = { showPair = false }) { Text("Cancel") }
            }
        )
    }
}
