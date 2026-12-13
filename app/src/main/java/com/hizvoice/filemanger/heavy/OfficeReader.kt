package com.hizvoice.filemanger.heavy

import java.io.File
import java.util.zip.ZipFile

/**
 * V1.3.0 office readers (was V2 TODO): docx/xlsx/pptx + odt/ods/odp
 * via zip + own XML walking — no POI (multi-MB, reflection-heavy).
 * Extracts headings, paragraphs and tables for a readable viewer
 * with search. Legacy binary doc/xls/ppt stay Open-with (honest).
 */

sealed class OfficeBlock {
    data class Heading(val level: Int, val text: String) : OfficeBlock()
    data class Para(val text: String) : OfficeBlock()
    data class Table(val rows: List<List<String>>) : OfficeBlock()
}

data class OfficeDoc(
    val format: String,
    val sections: List<Pair<String, List<OfficeBlock>>> // sheet/slide/page
) {
    val allText: String
        get() = sections.joinToString("\n") { (_, blocks) ->
            blocks.joinToString("\n") {
                when (it) {
                    is OfficeBlock.Heading -> it.text
                    is OfficeBlock.Para -> it.text
                    is OfficeBlock.Table ->
                        it.rows.joinToString("\n") { r -> r.joinToString(" | ") }
                }
            }
        }
}

fun isOfficeFile(file: File): Boolean =
    file.extension.lowercase() in setOf("docx", "xlsx", "pptx", "odt", "ods", "odp")

private fun xmlUnescape(s: String): String = s
    .replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&apos;", "'")
    .replace(Regex("&#x([0-9a-fA-F]+);")) {
        it.groupValues[1].toInt(16).toChar().toString()
    }
    .replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().toChar().toString() }
    .replace("&amp;", "&")

/** All text runs of given local tag names inside an XML fragment. */
private fun textRuns(xml: String, tags: Set<String>): String {
    val pattern = Regex(
        "<(?:[A-Za-z0-9]+:)?(${tags.joinToString("|")})(?:\\s[^>]*)?>(.*?)</(?:[A-Za-z0-9]+:)?\\1>",
        RegexOption.DOT_MATCHES_ALL
    )
    return pattern.findAll(xml)
        .joinToString("") { xmlUnescape(it.groupValues[2].replace(Regex("<[^>]+>"), "")) }
}

/**
 * V1.5.4: office XML parts are read capped — a zip-bomb/huge
 * document.xml must error clearly, not OOM. 32 MiB of XML is far
 * beyond a real document part; media parts are never read here.
 */
private const val MAX_OFFICE_XML_BYTES = 32 * 1024 * 1024

private fun zipText(zip: ZipFile, name: String): String? =
    zip.getEntry(name)?.let { entry ->
        zip.getInputStream(entry).use { input ->
            input.readBytesCapped(
                MAX_OFFICE_XML_BYTES, name, "too large to preview here"
            ).toString(Charsets.UTF_8)
        }
    }

fun readOffice(file: File): OfficeDoc {
    ZipFile(file).use { zip ->
        return when (file.extension.lowercase()) {
            "docx" -> readDocx(zip)
            "xlsx" -> readXlsx(zip)
            "pptx" -> readPptx(zip)
            "odt", "ods", "odp" -> readOdf(zip, file.extension.lowercase())
            else -> throw IllegalArgumentException("not an office file")
        }
    }
}

private fun readDocx(zip: ZipFile): OfficeDoc {
    val xml = zipText(zip, "word/document.xml")
        ?: throw IllegalStateException("word/document.xml missing")
    val blocks = mutableListOf<OfficeBlock>()
    // Walk top-level paragraphs and tables in document order.
    val token = Regex(
        "<w:(p|tbl)(?:\\s[^>]*)?>(.*?)</w:\\1>",
        RegexOption.DOT_MATCHES_ALL
    )
    // Tables contain paragraphs; consume table spans first.
    val tableSpans = Regex("<w:tbl(?:\\s[^>]*)?>.*?</w:tbl>", RegexOption.DOT_MATCHES_ALL)
        .findAll(xml).map { it.range }.toList()
    fun inTable(range: IntRange) = tableSpans.any {
        range.first >= it.first && range.last <= it.last
    }
    token.findAll(xml).forEach { match ->
        if (match.groupValues[1] == "tbl") {
            val rows = Regex("<w:tr(?:\\s[^>]*)?>(.*?)</w:tr>", RegexOption.DOT_MATCHES_ALL)
                .findAll(match.groupValues[2]).map { row ->
                    Regex("<w:tc(?:\\s[^>]*)?>(.*?)</w:tc>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(row.groupValues[1])
                        .map { textRuns(it.groupValues[1], setOf("t")) }
                        .toList()
                }.toList()
            if (rows.isNotEmpty()) blocks += OfficeBlock.Table(rows)
        } else if (!inTable(match.range)) {
            val inner = match.groupValues[2]
            val text = textRuns(inner, setOf("t"))
            if (text.isBlank()) return@forEach
            val style = Regex("w:pStyle[^>]*w:val=\"([^\"]+)\"")
                .find(inner)?.groupValues?.get(1) ?: ""
            val heading = Regex("Heading(\\d)").find(style)
                ?.groupValues?.get(1)?.toIntOrNull()
            blocks += if (heading != null || style.contains("Title")) {
                OfficeBlock.Heading(heading ?: 1, text)
            } else {
                OfficeBlock.Para(text)
            }
        }
    }
    return OfficeDoc("DOCX", listOf("Document" to blocks))
}

private fun readXlsx(zip: ZipFile): OfficeDoc {
    val shared = mutableListOf<String>()
    zipText(zip, "xl/sharedStrings.xml")?.let { xml ->
        Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).forEach {
                shared += textRuns(it.groupValues[1], setOf("t"))
            }
    }
    val sheetNames = mutableListOf<String>()
    zipText(zip, "xl/workbook.xml")?.let { xml ->
        Regex("<sheet[^>]*name=\"([^\"]+)\"").findAll(xml).forEach {
            sheetNames += xmlUnescape(it.groupValues[1])
        }
    }
    val sheetEntries = zip.entries().toList()
        .map { it.name }
        .filter { it.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
        .sorted()
    val sections = sheetEntries.mapIndexed { index, entry ->
        val xml = zipText(zip, entry) ?: ""
        val rows = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).map { row ->
                Regex("<c\\b([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(row.groupValues[1]).map { cell ->
                        val attrs = cell.groupValues[1]
                        val inner = cell.groupValues[2]
                        val type = Regex("t=\"([^\"]+)\"")
                            .find(attrs)?.groupValues?.get(1)
                        when (type) {
                            "s" -> {
                                val idx = Regex("<v>(\\d+)</v>").find(inner)
                                    ?.groupValues?.get(1)?.toIntOrNull()
                                idx?.let { shared.getOrNull(it) } ?: ""
                            }
                            "inlineStr" -> textRuns(inner, setOf("t"))
                            "str" -> Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
                                .find(inner)?.groupValues?.get(1)
                                ?.let { xmlUnescape(it) } ?: ""
                            else -> Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
                                .find(inner)?.groupValues?.get(1) ?: ""
                        }
                    }.toList()
            }.filter { row -> row.any { it.isNotBlank() } }.toList()
        val name = sheetNames.getOrNull(index) ?: "Sheet ${index + 1}"
        name to listOf<OfficeBlock>(OfficeBlock.Table(rows))
    }
    return OfficeDoc("XLSX", sections.ifEmpty {
        listOf("Sheet" to listOf(OfficeBlock.Para("(no sheets found)")))
    })
}

private fun readPptx(zip: ZipFile): OfficeDoc {
    val slides = zip.entries().toList()
        .map { it.name }
        .filter { it.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
        .sortedBy { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    val sections = slides.mapIndexed { index, entry ->
        val xml = zipText(zip, entry) ?: ""
        val paras = Regex("<a:p>(.*?)</a:p>", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml)
            .map { textRuns(it.groupValues[1], setOf("t")) }
            .filter { it.isNotBlank() }
            .toList()
        val blocks = paras.mapIndexed { i, text ->
            if (i == 0) OfficeBlock.Heading(1, text) else OfficeBlock.Para(text)
        }
        "Slide ${index + 1}" to blocks
    }
    return OfficeDoc("PPTX", sections.ifEmpty {
        listOf("Slides" to listOf(OfficeBlock.Para("(no slides found)")))
    })
}

private fun readOdf(zip: ZipFile, ext: String): OfficeDoc {
    val xml = zipText(zip, "content.xml")
        ?: throw IllegalStateException("content.xml missing")
    return when (ext) {
        "ods" -> {
            val sections = mutableListOf<Pair<String, List<OfficeBlock>>>()
            Regex(
                "<table:table[^>]*table:name=\"([^\"]*)\"[^>]*>(.*?)</table:table>",
                RegexOption.DOT_MATCHES_ALL
            ).findAll(xml).forEach { table ->
                val rows = Regex(
                    "<table:table-row[^>]*>(.*?)</table:table-row>",
                    RegexOption.DOT_MATCHES_ALL
                ).findAll(table.groupValues[2]).map { row ->
                    Regex(
                        "<table:table-cell[^>]*(?:/>|>(.*?)</table:table-cell>)",
                        RegexOption.DOT_MATCHES_ALL
                    ).findAll(row.groupValues[1]).map { cell ->
                        textRuns(cell.groupValues[1], setOf("p"))
                    }.toList()
                }.filter { r -> r.any { it.isNotBlank() } }.toList()
                sections += xmlUnescape(table.groupValues[1]) to
                    listOf<OfficeBlock>(OfficeBlock.Table(rows))
            }
            OfficeDoc("ODS", sections.ifEmpty {
                listOf("Sheet" to listOf(OfficeBlock.Para("(no tables found)")))
            })
        }
        "odp" -> {
            val sections = mutableListOf<Pair<String, List<OfficeBlock>>>()
            Regex(
                "<draw:page[^>]*draw:name=\"([^\"]*)\"[^>]*>(.*?)</draw:page>",
                RegexOption.DOT_MATCHES_ALL
            ).findAll(xml).forEachIndexed { index, page ->
                val paras = Regex(
                    "<text:(p|h)(?:\\s[^>]*)?>(.*?)</text:\\1>",
                    RegexOption.DOT_MATCHES_ALL
                ).findAll(page.groupValues[2])
                    .map { stripTags(it.groupValues[2]) }
                    .filter { it.isNotBlank() }
                    .toList()
                val blocks = paras.mapIndexed { i, text ->
                    if (i == 0) OfficeBlock.Heading(1, text)
                    else OfficeBlock.Para(text)
                }
                val name = xmlUnescape(page.groupValues[1])
                    .ifBlank { "Page ${index + 1}" }
                sections += name to blocks
            }
            OfficeDoc("ODP", sections.ifEmpty {
                listOf("Pages" to listOf(OfficeBlock.Para("(no pages found)")))
            })
        }
        else -> { // odt
            val blocks = mutableListOf<OfficeBlock>()
            val tableSpans = Regex(
                "<table:table[^>]*>.*?</table:table>",
                RegexOption.DOT_MATCHES_ALL
            ).findAll(xml).map { it.range }.toList()
            fun inTable(range: IntRange) = tableSpans.any {
                range.first >= it.first && range.last <= it.last
            }
            Regex(
                "<(text:h|text:p|table:table)(?:\\s[^>]*)?>(.*?)</\\1>",
                RegexOption.DOT_MATCHES_ALL
            ).findAll(xml).forEach { match ->
                when (match.groupValues[1]) {
                    "table:table" -> {
                        val rows = Regex(
                            "<table:table-row[^>]*>(.*?)</table:table-row>",
                            RegexOption.DOT_MATCHES_ALL
                        ).findAll(match.groupValues[2]).map { row ->
                            Regex(
                                "<table:table-cell[^>]*(?:/>|>(.*?)</table:table-cell>)",
                                RegexOption.DOT_MATCHES_ALL
                            ).findAll(row.groupValues[1]).map { cell ->
                                textRuns(cell.groupValues[1], setOf("p"))
                            }.toList()
                        }.toList()
                        if (rows.isNotEmpty()) blocks += OfficeBlock.Table(rows)
                    }
                    else -> if (!inTable(match.range)) {
                        val text = stripTags(match.groupValues[2])
                        if (text.isNotBlank()) {
                            blocks += if (match.groupValues[1] == "text:h") {
                                OfficeBlock.Heading(1, text)
                            } else {
                                OfficeBlock.Para(text)
                            }
                        }
                    }
                }
            }
            OfficeDoc("ODT", listOf("Document" to blocks))
        }
    }
}

private fun stripTags(xml: String): String =
    xmlUnescape(xml.replace(Regex("<[^>]+>"), ""))
        .replace(Regex("\\s+"), " ").trim()
