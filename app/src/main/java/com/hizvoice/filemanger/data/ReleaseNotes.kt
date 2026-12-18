package com.hizvoice.filemanger.data

/**
 * V1.5.15: GitHub release notes are markdown; the update screen
 * used to show the raw text ("## What's new", "**bold**"). This
 * parses the small markdown subset our release notes use into
 * clean blocks the Settings UI renders as real headings and
 * bullets. Pure logic, unit tested.
 */
object ReleaseNotes {

    sealed interface Block {
        data class Heading(val text: String) : Block
        data class Bullet(val text: String) : Block
        data class Paragraph(val text: String) : Block
    }

    private val headingRegex = Regex("""^#{1,6}\s+(.*)$""")
    private val bulletRegex = Regex("""^\s*[-*+]\s+(.*)$""")
    private val numberedRegex = Regex("""^\s*\d+[.)]\s+(.*)$""")
    private val linkRegex = Regex("""\[([^\]]+)]\([^)]*\)""")
    private val imageRegex = Regex("""!\[([^\]]*)]\([^)]*\)""")

    /** Strip inline markdown: bold/italic/code/strike/links. */
    fun stripInline(text: String): String {
        var result = imageRegex.replace(text) { it.groupValues[1] }
        result = linkRegex.replace(result) { it.groupValues[1] }
        result = result
            .replace("**", "")
            .replace("__", "")
            .replace("~~", "")
            .replace("`", "")
        // Single * or _ emphasis, only as paired wrappers so a
        // stray asterisk in plain text survives.
        result = Regex("""\*([^*\n]+)\*""").replace(result) { it.groupValues[1] }
        result = Regex("""_([^_\n]+)_""").replace(result) { it.groupValues[1] }
        return result.trim()
    }

    fun parse(markdown: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val paragraph = StringBuilder()
        fun flushParagraph() {
            val text = stripInline(paragraph.toString())
            if (text.isNotBlank()) blocks += Block.Paragraph(text)
            paragraph.clear()
        }
        for (rawLine in markdown.lines()) {
            val line = rawLine.trimEnd()
            val heading = headingRegex.matchEntire(line.trim())
            val bullet = bulletRegex.matchEntire(line)
                ?: numberedRegex.matchEntire(line)
            when {
                line.isBlank() -> flushParagraph()
                heading != null -> {
                    flushParagraph()
                    val text = stripInline(heading.groupValues[1])
                    if (text.isNotBlank()) blocks += Block.Heading(text)
                }
                bullet != null -> {
                    flushParagraph()
                    val text = stripInline(bullet.groupValues[1])
                    if (text.isNotBlank()) blocks += Block.Bullet(text)
                }
                // Horizontal rules / table separators carry no text.
                line.trim().matches(Regex("""[-=_|:\s]{3,}""")) ->
                    flushParagraph()
                else -> {
                    if (paragraph.isNotEmpty()) paragraph.append(' ')
                    paragraph.append(line.trim())
                }
            }
        }
        flushParagraph()
        return blocks
    }
}
