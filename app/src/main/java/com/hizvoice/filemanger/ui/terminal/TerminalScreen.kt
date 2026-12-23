package com.hizvoice.filemanger.ui.terminal

import android.os.Environment
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hizvoice.filemanger.data.Settings
import com.hizvoice.filemanger.ui.theme.LocalGlassStyle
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
 * V1.5.25: one prompt, tracking cwd/root.
 * Shell echoes prompt+command (":/storage/.../Download $ su");
 * render it once as our prompt ("Download > su", root "#").
 * Prompt-only lines are dropped (input row is the prompt) but
 * parsed for cwd/root state after cd/su/exit.
 */
internal data class ShellPrompt(val cwd: String, val root: Boolean?)

private val promptRegexes = listOf(
    // mksh ":/path $ cmd" / ":/path # cmd", PS1 "/path > cmd"
    Regex("^:?(/.+?)\\s+([$#>])(?:\\s(.*))?$"),
    // user@host:/path$ cmd, host:/path # cmd
    Regex("^[^\\s@]+(?:@[^\\s:]+)?:(/.+?)\\s*([$#])(?:\\s(.*))?$"),
    // bare "$ cmd" / "# cmd"
    Regex("^([$#])(?:\\s(.*))?$")
)

internal fun parseShellPromptLine(line: String): Pair<ShellPrompt, String>? {
    val t = line.trimEnd()
    for ((i, re) in promptRegexes.withIndex()) {
        val m = re.matchEntire(t) ?: continue
        return if (i < 2) {
            val cwd = m.groupValues[1].trim()
            val mark = m.groupValues[2]
            // ">" PS1 says nothing about root; $/# do.
            ShellPrompt(cwd, when (mark) { "#" -> true; "$" -> false; else -> null }) to
                m.groupValues[3]
        } else {
            ShellPrompt("", m.groupValues[1] == "#") to m.groupValues[2]
        }
    }
    return null
}

internal fun promptLabel(cwd: String, root: Boolean): String {
    val base = cwd.trimEnd('/').substringAfterLast('/').ifBlank { "/" }
    return "$base ${if (root) "#" else ">"}"
}

internal fun renderTerminalOutput(output: String): String =
    output.lineSequence().mapNotNull { line ->
        val parsed = parseShellPromptLine(line)
        when {
            parsed == null -> line
            parsed.second.isBlank() -> null // prompt-only: input row shows it
            else -> promptLabel(parsed.first.cwd, parsed.first.root == true) +
                " " + parsed.second
        }
    }.joinToString("\n")

internal fun stripShellPromptLines(output: String): String =
    renderTerminalOutput(output)

internal fun parseLastShellPrompt(output: String): ShellPrompt? =
    output.lineSequence().mapNotNull { parseShellPromptLine(it)?.first }
        .lastOrNull { it.cwd.isNotBlank() || it.root != null }

/**
 * V1.5.23 CMD black box: one prompt line in flow, extra-keys
 * above keyboard, session persists across tab switches.
 * adb is bundled hidden in PATH only (type `adb ...`);
 * pairing lives in Settings -> CMD / ADB, not here.
 */
object CmdSession {
    var session: PtySession? = null
    var output by mutableStateOf("")
    var cwd by mutableStateOf("")
    var root by mutableStateOf(false)
    var lastStartDir: String? = null
    var readerStarted = false
    var pendingRoot: Boolean? = null
    private val scope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.Dispatchers.IO
    )
    /** Track cd/su/exit so the prompt label follows the shell. */
    fun noteSubmitted(cmd: String) {
        val c = cmd.trim()
        when {
            c == "su" || c.startsWith("su ") || c.startsWith("su -") ->
                pendingRoot = true
            c == "exit" && root -> pendingRoot = false
            c == "cd" -> cwd = "/storage/emulated/0"
            c.startsWith("cd ") -> {
                val target = c.removePrefix("cd ").trim()
                    .trim('\'', '"')
                cwd = when {
                    target == "~" || target == "\$HOME" ->
                        "/storage/emulated/0"
                    target.startsWith("/") -> target
                    target == ".." -> cwd.trimEnd('/')
                        .substringBeforeLast('/', "/").ifBlank { "/" }
                    target == "." -> cwd
                    else -> cwd.trimEnd('/') + "/" + target
                }
            }
        }
    }
    fun startReader(sess: PtySession) {
        if (readerStarted) return
        readerStarted = true
        if (output.isBlank()) output = "Files Terminal — PTY shell.\n"
        scope.launch {
            val buf = ByteArray(8192)
            try {
                while (true) {
                    val n = sess.input.read(buf)
                    if (n < 0) break
                    if (n > 0) {
                        val text = stripAnsi(String(buf, 0, n, Charsets.UTF_8))
                        withContext(Dispatchers.Main) {
                            output = (output + text).takeLast(200_000)
                            parseLastShellPrompt(output)?.let { p ->
                                if (p.cwd.isNotBlank()) cwd = p.cwd
                                // $/# prompt decides; ">" PS1 keeps
                                // the su/exit we just submitted.
                                root = p.root ?: pendingRoot ?: root
                                pendingRoot = null
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
            withContext(Dispatchers.Main) {
                output += "\n[shell exited — reopen CMD to restart]\n"
                session = null; readerStarted = false; root = false; pendingRoot = null
            }
        }
    }
}
@Composable
fun TerminalScreen(
    startDir: File,
    embedded: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var output by CmdSession::output
    var input by remember { mutableStateOf("") }
    val cwdLabel = CmdSession.cwd.ifBlank { startDir.absolutePath }
    var root by CmdSession::root
    var fontSize by remember { mutableFloatStateOf(13f) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var altArmed by remember { mutableStateOf(false) }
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
        CmdSession.session?.let { existing ->
            if (CmdSession.lastStartDir != startDir.absolutePath) {
                CmdSession.lastStartDir = startDir.absolutePath
                CmdSession.noteSubmitted("cd " + startDir.absolutePath)
                existing.write("cd '" + startDir.absolutePath.replace("'", "'\\''") + "'\n")
            }
            return@remember existing
        }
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
            PtySession(startDir, env).also {
                CmdSession.session = it
                CmdSession.lastStartDir = startDir.absolutePath
                CmdSession.cwd = startDir.absolutePath
            }
        } catch (e: Throwable) {
            null
        }
    }

    LaunchedEffect(session) {
        if (session == null) {
            output = "PTY failed to start\n"
        } else CmdSession.startReader(session)
    }
    LaunchedEffect(output) { scroll.animateScrollTo(scroll.maxValue) }
    LaunchedEffect(Unit) {
        focus.requestFocus()
        // Silent auto-reconnect if enabled in Settings.
        if (Settings.adbAutoReconnect(context) && AdbManager.isPaired(context)) {
            AdbManager.discoverAndConnect(context) { }
        }
    }
    // V1.5.23: no dispose-close — session survives tab switches.

    fun send(text: String) { session?.write(text) }

    fun submit(cmdOverride: String? = null) {
        var cmd = cmdOverride ?: input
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
        CmdSession.noteSubmitted(cmd)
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

    val glassChrome = LocalGlassStyle.current.glass
    Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (glassChrome) 0.88f else 1f)).imePadding()) {
        // Title bar like PC CMD
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF1A1A1A).copy(alpha = if (glassChrome) 0.72f else 1f))
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (!embedded) {
                Text("←", color = TermWhite, fontSize = 18.sp,
                    modifier = Modifier.clickable { onBack() }.padding(6.dp))
            }
            Column(Modifier.weight(1f)) {
                Text("Files Terminal",
                    color = TermWhite, fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp, maxLines = 1)
                Text(cwdLabel, color = TermDim,
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp, maxLines = 1)
            }
            listOf(
                (if (root) "ROOT#" else "root") to {
                    if (!root && !Settings.rootEnabled(context)) {
                        output += "\nEnable Root in Settings first.\n"
                    } else {
                        CmdSession.noteSubmitted(if (!root) "su" else "exit")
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

        // One flow: output, then prompt line at cursor.
        // Trailing shell prompt stripped — input row is it.
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .verticalScroll(scroll)
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        fontSize = (fontSize * zoom).coerceIn(9f, 26f)
                    }
                }
                .clickable { focus.requestFocus() }
                .padding(horizontal = 8.dp, vertical = 4.dp)
        ) {
            SelectionContainer {
                Text(
                    renderTerminalOutput(output).trimEnd('\n'),
                    color = TermWhite,
                    fontFamily = FontFamily.Monospace,
                    fontSize = fontSize.sp,
                    lineHeight = (fontSize * 1.35f).sp
                )
            }
        Row(
            Modifier.fillMaxWidth().background(Color.Black),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                promptLabel(cwdLabel, root) + " ",
                color = TermGreen, fontFamily = FontFamily.Monospace,
                fontSize = fontSize.sp, maxLines = 1
            )
            BasicTextField(
                value = input,
                onValueChange = { value ->
                    // Enter arrives as newline (multiline/raw):
                    // submit it, never keep it in the field.
                    if (value.contains('\n')) {
                        submit(value.substringBefore('\n'))
                    } else input = value
                },
                textStyle = TextStyle(
                    color = TermWhite, fontFamily = FontFamily.Monospace,
                    fontSize = fontSize.sp
                ),
                cursorBrush = SolidColor(TermGreen),
                // V1.5.24: multiline + ImeAction.None so the
                // keyboard shows ↵ Enter, never ✓ Done.
                singleLine = false,
                maxLines = 3,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.None
                ),
                keyboardActions = KeyboardActions(),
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
        }
        }

        // Extra-keys row (above keyboard via imePadding)
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF111111).copy(alpha = if (glassChrome) 0.72f else 1f))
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

}
