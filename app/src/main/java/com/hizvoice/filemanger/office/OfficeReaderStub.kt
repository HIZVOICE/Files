package com.hizvoice.filemanger.office

import java.io.File

/**
 * TODO V1/V2 — Built-in readers for common files (NOT implemented yet).
 *
 * V1: text (.txt, .md) — already working in ui/reader/TextReaderScreen.kt.
 * V1: PDF — use androidx.pdf (Apache-2.0), view + search + annotate.
 * V2: Office — Word (.doc/.docx), PowerPoint (.ppt/.pptx), spreadsheets
 * (.xls/.xlsx), notes. View in-app; do NOT promise pixel-perfect rendering —
 * use a permissive library (e.g. Apache POI, Apache-2.0) and show a
 * "simplified view" note where formatting is lost.
 */
object OfficeReaderStub {
    fun canRead(file: File): Boolean {
        val ext = file.extension.lowercase()
        return ext in setOf("doc", "docx", "ppt", "pptx", "xls", "xlsx")
    }

    fun open(file: File) {
        // TODO V2: open the Office reader screen.
        throw UnsupportedOperationException("Office reader is a V2 TODO — see README roadmap")
    }
}
