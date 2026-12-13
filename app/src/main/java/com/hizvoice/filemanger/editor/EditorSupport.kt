package com.hizvoice.filemanger.editor

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pure editor logic (V1.0.9): syntax tokens, line diff, JSON/XML
 * pretty-print + validation, hex helpers, backup naming.
 * No Android imports so JVM unit tests cover it directly.
 *
 * Editor engine choice: sora-editor (research pick) is LGPL-2.1;
 * statically linking an LGPL AAR into a closed-distribution APK is
 * a licensing risk and it adds megabytes. This in-house Compose
 * editor (regex highlighter + BasicTextField) covers the kernel-
 * work use cases (build.prop, init rc, shell, configs) at zero
 * size/license cost.
 */

// ---- Syntax highlighting -------------------------------------------------

enum class TokenKind { PLAIN, KEYWORD, STRING, COMMENT, NUMBER, PROPERTY }

data class Token(val text: String, val kind: TokenKind)

private val KEYWORDS = setOf(
    // shell / rc / generic
    "if", "then", "else", "elif", "fi", "for", "while", "do", "done",
    "case", "esac", "function", "return", "echo", "export", "local",
    "service", "on", "trigger", "start", "stop", "class", "import",
    "package", "fun", "val", "var", "object", "public", "private",
    "static", "void", "int", "char", "struct", "typedef", "define",
    "include", "true", "false", "null", "None", "def", "print"
)

private val TOKEN_REGEX = Regex(
    """(#[^\n]*|//[^\n]*|/\*[\s\S]*?\*/)""" +          // comment
        """|("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')""" + // string
        """|(\b\d[\w.]*\b)""" +                        // number
        """|([A-Za-z_][\w.\-]*)(?=\s*=)""" +           // property key
        """|([A-Za-z_]\w*)"""                          // word
)

/** Tokenizes [text] for highlighting; concatenation == input. */
fun highlightTokens(text: String): List<Token> {
    val out = mutableListOf<Token>()
    var pos = 0
    for (m in TOKEN_REGEX.findAll(text)) {
        if (m.range.first > pos) {
            out += Token(text.substring(pos, m.range.first), TokenKind.PLAIN)
        }
        val kind = when {
            m.groupValues[1].isNotEmpty() -> TokenKind.COMMENT
            m.groupValues[2].isNotEmpty() -> TokenKind.STRING
            m.groupValues[3].isNotEmpty() -> TokenKind.NUMBER
            m.groupValues[4].isNotEmpty() -> TokenKind.PROPERTY
            m.groupValues[5] in KEYWORDS -> TokenKind.KEYWORD
            else -> TokenKind.PLAIN
        }
        out += Token(m.value, kind)
        pos = m.range.last + 1
    }
    if (pos < text.length) out += Token(text.substring(pos), TokenKind.PLAIN)
    return out
}

// ---- Line diff -----------------------------------------------------------

enum class DiffKind { SAME, ADDED, REMOVED }
data class DiffLine(val kind: DiffKind, val text: String, val oldNo: Int?, val newNo: Int?)

/**
 * LCS line diff. DP table capped: above [MAX_DIFF_LINES] total the
 * common prefix/suffix is trimmed first; still-too-big middles are
 * emitted as removed+added blocks (honest, bounded memory).
 */
const val MAX_DIFF_LINES = 4000

fun diffLines(oldText: String, newText: String): List<DiffLine> {
    val a = oldText.split("\n")
    val b = newText.split("\n")
    var start = 0
    while (start < a.size && start < b.size && a[start] == b[start]) start++
    var endA = a.size
    var endB = b.size
    while (endA > start && endB > start && a[endA - 1] == b[endB - 1]) {
        endA--; endB--
    }
    val out = mutableListOf<DiffLine>()
    for (i in 0 until start) out += DiffLine(DiffKind.SAME, a[i], i + 1, i + 1)
    val midA = a.subList(start, endA)
    val midB = b.subList(start, endB)
    if (midA.size + midB.size > MAX_DIFF_LINES) {
        midA.forEachIndexed { i, t -> out += DiffLine(DiffKind.REMOVED, t, start + i + 1, null) }
        midB.forEachIndexed { i, t -> out += DiffLine(DiffKind.ADDED, t, null, start + i + 1) }
    } else if (midA.isNotEmpty() || midB.isNotEmpty()) {
        val n = midA.size
        val m = midB.size
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) {
            dp[i][j] = if (midA[i] == midB[j]) dp[i + 1][j + 1] + 1
            else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                midA[i] == midB[j] -> {
                    out += DiffLine(DiffKind.SAME, midA[i], start + i + 1, start + j + 1); i++; j++
                }
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    out += DiffLine(DiffKind.REMOVED, midA[i], start + i + 1, null); i++
                }
                else -> {
                    out += DiffLine(DiffKind.ADDED, midB[j], null, start + j + 1); j++
                }
            }
        }
        while (i < n) { out += DiffLine(DiffKind.REMOVED, midA[i], start + i + 1, null); i++ }
        while (j < m) { out += DiffLine(DiffKind.ADDED, midB[j], null, start + j + 1); j++ }
    }
    for (i in endA until a.size) {
        out += DiffLine(DiffKind.SAME, a[i], i + 1, i - endA + endB + 1)
    }
    return out
}

// ---- JSON ----------------------------------------------------------------

sealed interface JsonNode {
    data class Obj(val entries: List<Pair<String, JsonNode>>) : JsonNode
    data class Arr(val items: List<JsonNode>) : JsonNode
    data class Str(val value: String) : JsonNode
    data class Num(val raw: String) : JsonNode
    data class Bool(val value: Boolean) : JsonNode
    data object Null : JsonNode
}

class ParseError(message: String, val position: Int) : Exception(message) {
    fun lineCol(text: String): Pair<Int, Int> {
        val upto = text.take(position.coerceIn(0, text.length))
        val line = upto.count { it == '\n' } + 1
        val col = position - (upto.lastIndexOf('\n'))
        return line to col
    }
}

class JsonParser(private val text: String) {
    private var pos = 0

    fun parse(): JsonNode {
        val node = value()
        ws()
        if (pos != text.length) throw ParseError("Trailing content", pos)
        return node
    }

    private fun ws() { while (pos < text.length && text[pos].isWhitespace()) pos++ }
    private fun peek(): Char =
        if (pos < text.length) text[pos] else throw ParseError("Unexpected end", pos)

    private fun value(): JsonNode {
        ws()
        return when (peek()) {
            '{' -> obj()
            '[' -> arr()
            '"' -> JsonNode.Str(string())
            't' -> { expect("true"); JsonNode.Bool(true) }
            'f' -> { expect("false"); JsonNode.Bool(false) }
            'n' -> { expect("null"); JsonNode.Null }
            else -> number()
        }
    }

    private fun expect(word: String) {
        if (!text.startsWith(word, pos)) throw ParseError("Expected $word", pos)
        pos += word.length
    }

    private fun obj(): JsonNode {
        pos++ // {
        val entries = mutableListOf<Pair<String, JsonNode>>()
        ws()
        if (peek() == '}') { pos++; return JsonNode.Obj(entries) }
        while (true) {
            ws()
            if (peek() != '"') throw ParseError("Expected object key", pos)
            val key = string()
            ws()
            if (peek() != ':') throw ParseError("Expected ':'", pos)
            pos++
            entries += key to value()
            ws()
            when (peek()) {
                ',' -> pos++
                '}' -> { pos++; return JsonNode.Obj(entries) }
                else -> throw ParseError("Expected ',' or '}'", pos)
            }
        }
    }

    private fun arr(): JsonNode {
        pos++ // [
        val items = mutableListOf<JsonNode>()
        ws()
        if (peek() == ']') { pos++; return JsonNode.Arr(items) }
        while (true) {
            items += value()
            ws()
            when (peek()) {
                ',' -> pos++
                ']' -> { pos++; return JsonNode.Arr(items) }
                else -> throw ParseError("Expected ',' or ']'", pos)
            }
        }
    }

    private fun string(): String {
        pos++ // opening quote
        val sb = StringBuilder()
        while (true) {
            if (pos >= text.length) throw ParseError("Unterminated string", pos)
            val c = text[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) throw ParseError("Unterminated escape", pos)
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 > text.length) throw ParseError("Bad \\u escape", pos)
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16)
                                ?: throw ParseError("Bad \\u escape", pos)
                            sb.append(code.toChar()); pos += 4
                        }
                        else -> throw ParseError("Bad escape \\$e", pos - 1)
                    }
                }
                else -> sb.append(c)
            }
        }
    }

    private fun number(): JsonNode {
        val start = pos
        if (pos < text.length && text[pos] == '-') pos++
        while (pos < text.length && text[pos].isDigit()) pos++
        if (pos < text.length && text[pos] == '.') {
            pos++
            while (pos < text.length && text[pos].isDigit()) pos++
        }
        if (pos < text.length && (text[pos] == 'e' || text[pos] == 'E')) {
            pos++
            if (pos < text.length && (text[pos] == '+' || text[pos] == '-')) pos++
            while (pos < text.length && text[pos].isDigit()) pos++
        }
        if (pos == start) throw ParseError("Unexpected character '${peek()}'", pos)
        return JsonNode.Num(text.substring(start, pos))
    }
}

fun jsonPretty(node: JsonNode, indent: Int = 0): String {
    val pad = "  ".repeat(indent)
    val padIn = "  ".repeat(indent + 1)
    return when (node) {
        is JsonNode.Obj -> if (node.entries.isEmpty()) "{}" else
            "{\n" + node.entries.joinToString(",\n") { (k, v) ->
                "$padIn${jsonQuote(k)}: ${jsonPretty(v, indent + 1)}"
            } + "\n$pad}"
        is JsonNode.Arr -> if (node.items.isEmpty()) "[]" else
            "[\n" + node.items.joinToString(",\n") {
                "$padIn${jsonPretty(it, indent + 1)}"
            } + "\n$pad]"
        is JsonNode.Str -> jsonQuote(node.value)
        is JsonNode.Num -> node.raw
        is JsonNode.Bool -> node.value.toString()
        JsonNode.Null -> "null"
    }
}

fun jsonQuote(s: String): String = buildString {
    append('"')
    for (c in s) when (c) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
    }
    append('"')
}

// ---- XML -----------------------------------------------------------------

data class XmlNode(
    val name: String,
    val attrs: String,
    val children: List<XmlNode>,
    val text: String
)

/** Minimal XML parser: elements/attrs/text, comments & PI skipped. */
fun parseXml(text: String): XmlNode {
    var pos = 0
    fun err(msg: String, at: Int = pos) = ParseError(msg, at)
    fun skipMisc() {
        while (true) {
            while (pos < text.length && text[pos].isWhitespace()) pos++
            when {
                text.startsWith("<?", pos) -> {
                    val end = text.indexOf("?>", pos)
                    if (end < 0) throw err("Unterminated processing instruction")
                    pos = end + 2
                }
                text.startsWith("<!--", pos) -> {
                    val end = text.indexOf("-->", pos)
                    if (end < 0) throw err("Unterminated comment")
                    pos = end + 3
                }
                text.startsWith("<!", pos) -> {
                    val end = text.indexOf('>', pos)
                    if (end < 0) throw err("Unterminated declaration")
                    pos = end + 1
                }
                else -> return
            }
        }
    }

    fun element(): XmlNode {
        val start = pos
        if (pos >= text.length || text[pos] != '<') throw err("Expected '<'")
        pos++
        val nameStart = pos
        while (pos < text.length && (text[pos].isLetterOrDigit() ||
                text[pos] in "_-.:")
        ) pos++
        val name = text.substring(nameStart, pos)
        if (name.isEmpty()) throw err("Expected element name", start)
        val attrStart = pos
        var quote: Char? = null
        while (pos < text.length) {
            val c = text[pos]
            if (quote != null) {
                if (c == quote) quote = null
            } else if (c == '"' || c == '\'') quote = c
            else if (c == '>' || (c == '/' && pos + 1 < text.length && text[pos + 1] == '>')) break
            pos++
        }
        if (pos >= text.length) throw err("Unterminated tag <$name>", start)
        val attrs = text.substring(attrStart, pos).trim()
        if (text[pos] == '/') { // self-closing
            pos += 2
            return XmlNode(name, attrs, emptyList(), "")
        }
        pos++ // >
        val children = mutableListOf<XmlNode>()
        val textBuf = StringBuilder()
        while (true) {
            if (pos >= text.length) throw err("Unclosed element <$name>", start)
            if (text.startsWith("</", pos)) {
                val closeStart = pos
                pos += 2
                val cs = pos
                while (pos < text.length && text[pos] != '>') pos++
                if (pos >= text.length) throw err("Unterminated close tag", closeStart)
                val closeName = text.substring(cs, pos).trim()
                pos++
                if (closeName != name) {
                    throw err("Mismatched close </$closeName> for <$name>", closeStart)
                }
                return XmlNode(name, attrs, children, textBuf.toString().trim())
            } else if (text.startsWith("<!--", pos) || text.startsWith("<?", pos)) {
                skipMisc()
            } else if (text[pos] == '<') {
                children += element()
            } else {
                val next = text.indexOf('<', pos).let { if (it < 0) text.length else it }
                textBuf.append(text.substring(pos, next))
                pos = next
            }
        }
    }

    skipMisc()
    val root = element()
    skipMisc()
    if (pos != text.length) throw err("Trailing content after root element")
    return root
}

fun xmlPretty(node: XmlNode, indent: Int = 0): String {
    val pad = "  ".repeat(indent)
    val attrs = if (node.attrs.isEmpty()) "" else " ${node.attrs}"
    return when {
        node.children.isEmpty() && node.text.isEmpty() ->
            "$pad<${node.name}$attrs/>"
        node.children.isEmpty() ->
            "$pad<${node.name}$attrs>${node.text}</${node.name}>"
        else -> buildString {
            append("$pad<${node.name}$attrs>\n")
            if (node.text.isNotEmpty()) append("$pad  ${node.text}\n")
            node.children.forEach { append(xmlPretty(it, indent + 1)).append('\n') }
            append("$pad</${node.name}>")
        }
    }
}

// ---- Hex -----------------------------------------------------------------

fun hexOffset(offset: Long): String = "%08X".format(offset)

fun hexRow(bytes: ByteArray, count: Int = bytes.size): String =
    (0 until count).joinToString(" ") { "%02X".format(bytes[it]) }

fun asciiRow(bytes: ByteArray, count: Int = bytes.size): String =
    (0 until count).joinToString("") {
        val b = bytes[it].toInt() and 0xFF
        if (b in 32..126) b.toChar().toString() else "."
    }

/** Parses "DE AD be ef" / "DEADBEEF" into bytes; null when invalid. */
fun parseHexSearch(input: String): ByteArray? {
    val clean = input.replace(Regex("\\s+"), "")
    if (clean.isEmpty() || clean.length % 2 != 0) return null
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val v = clean.substring(i * 2, i * 2 + 2).toIntOrNull(16) ?: return null
        out[i] = v.toByte()
    }
    return out
}

/** All offsets of [needle] in [haystack] (overlap-safe), capped. */
fun searchBytes(haystack: ByteArray, needle: ByteArray, cap: Int = 200): List<Int> {
    if (needle.isEmpty() || needle.size > haystack.size) return emptyList()
    val out = mutableListOf<Int>()
    var i = 0
    while (i <= haystack.size - needle.size && out.size < cap) {
        var match = true
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) { match = false; break }
        }
        if (match) out += i
        i++
    }
    return out
}

/** Parses a jump target: "0x1F00", "1F00h", or decimal. */
fun parseOffset(input: String): Long? {
    val s = input.trim()
    return when {
        s.startsWith("0x", ignoreCase = true) -> s.drop(2).toLongOrNull(16)
        s.endsWith("h", ignoreCase = true) -> s.dropLast(1).toLongOrNull(16)
        else -> s.toLongOrNull()
    }
}

// ---- Save / backup -------------------------------------------------------

/** `build.prop` -> `build.prop.bak-20261212-181500` beside the file. */
fun backupFileFor(file: File, now: Date = Date()): File {
    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now)
    return File(file.parentFile, "${file.name}.bak-$stamp")
}

/** Writes [content] to [file], first copying the original to a backup. */
fun writeWithBackup(file: File, content: ByteArray): File {
    val backup = backupFileFor(file)
    if (file.exists()) file.copyTo(backup, overwrite = false)
    val tmp = File(file.parentFile, ".${file.name}.files-tmp")
    tmp.writeBytes(content)
    if (!tmp.renameTo(file)) {
        file.writeBytes(content)
        tmp.delete()
    }
    return backup
}

// ---- Large text files (V1.5.4) -------------------------------------------
//
// Phone evidence: a 1.2 MB log ANR'd the editor — the whole file was
// read into RAM, regex-highlighted and laid out as one BasicTextField
// on the main thread. Rules now: nothing reads a whole text file
// unbounded; files up to EDITOR_MAX_EDIT_BYTES open editable, larger
// files stream in chunks into a virtualized read-only line list
// capped at LARGE_TEXT_MAX_BYTES / LARGE_TEXT_MAX_LINES.

/** Editable ceiling: one BasicTextField layout stays responsive. */
const val EDITOR_MAX_EDIT_BYTES = 512 * 1024

/** Syntax highlighting ceiling (regex over the whole text). */
const val EDITOR_HIGHLIGHT_MAX_CHARS = 128 * 1024

/** Read-only large-file preview caps (streamed, never whole-file). */
const val LARGE_TEXT_MAX_BYTES = 8 * 1024 * 1024
const val LARGE_TEXT_MAX_LINES = 200_000

data class ChunkedLines(
    val lines: List<String>,
    /** True when a cap stopped the read before EOF. */
    val truncated: Boolean,
    /** Bytes consumed (approx. for line-capped reads). */
    val bytesRead: Long
)

/**
 * Streams [file] line by line (64 KB buffer) up to [maxBytes] /
 * [maxLines]; never materialises the whole file as one String or
 * ByteArray. [onProgress] fires every ~256 KB with
 * (bytesRead, totalBytes) so the UI can show load progress.
 * Call off the main thread. Throws on unreadable files (caller
 * decides on a root fallback).
 */
fun readLinesCapped(
    file: File,
    maxBytes: Long = LARGE_TEXT_MAX_BYTES.toLong(),
    maxLines: Int = LARGE_TEXT_MAX_LINES,
    onProgress: ((Long, Long) -> Unit)? = null
): ChunkedLines {
    val total = file.length()
    val lines = ArrayList<String>()
    var bytesRead = 0L
    var truncated = false
    BufferedInputStream(file.inputStream(), 64 * 1024).use { input ->
        val reader = InputStreamReader(input, Charsets.UTF_8).buffered(64 * 1024)
        // Char-chunked (not readLine): a single multi-MB line
        // (minified JSON/log) must not materialise whole either —
        // lines flush as segments at MAX_LINE_SEGMENT_CHARS.
        val buf = CharArray(8192)
        val current = StringBuilder()
        var nextProgressAt = 256L * 1024
        var eof = false
        while (!eof && !truncated) {
            val read = reader.read(buf)
            if (read <= 0) {
                eof = true
                break
            }
            bytesRead += read
            for (i in 0 until read) {
                val c = buf[i]
                if (c == '\n') {
                    if (current.isNotEmpty() &&
                        current[current.length - 1] == '\r'
                    ) {
                        current.deleteCharAt(current.length - 1)
                    }
                    lines += current.toString()
                    current.setLength(0)
                } else {
                    current.append(c)
                    if (current.length >= MAX_LINE_SEGMENT_CHARS) {
                        lines += current.toString()
                        current.setLength(0)
                    }
                }
                if (lines.size >= maxLines) {
                    truncated = true
                    break
                }
            }
            if (bytesRead >= maxBytes) truncated = true
            if (onProgress != null && bytesRead >= nextProgressAt) {
                onProgress(bytesRead, total)
                nextProgressAt = bytesRead + 256L * 1024
            }
        }
        if (eof && current.isNotEmpty() && lines.size < maxLines) {
            lines += current.toString()
        }
    }
    if (total > 0 && bytesRead >= total) truncated = false
    onProgress?.invoke(bytesRead, total)
    return ChunkedLines(lines, truncated, bytesRead)
}

private const val MAX_LINE_SEGMENT_CHARS = 100_000

/** Splits already-capped [bytes] into lines, same caps as above. */
fun linesFromCappedBytes(
    bytes: ByteArray,
    truncated: Boolean,
    maxLines: Int = LARGE_TEXT_MAX_LINES
): ChunkedLines {
    val text = String(bytes, Charsets.UTF_8)
    val all = text.split("\n")
    val capped = all.size > maxLines
    return ChunkedLines(
        lines = if (capped) all.subList(0, maxLines) else all,
        truncated = truncated || capped,
        bytesRead = bytes.size.toLong()
    )
}

/**
 * Occurrence count without `split()` (which copies the whole text
 * into a list per keystroke). Stops at [cap].
 */
fun countOccurrences(text: String, needle: String, cap: Int = 9_999): Int {
    if (needle.isEmpty()) return 0
    var count = 0
    var from = 0
    while (count < cap) {
        val at = text.indexOf(needle, from)
        if (at < 0) break
        count++
        from = at + needle.length
    }
    return count
}
