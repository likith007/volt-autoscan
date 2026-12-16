package com.volt.autoscan.data.report

import java.io.ByteArrayOutputStream
import java.util.Locale

/**
 * Dependency-free PDF 1.4 writer using the built-in Helvetica/Courier Type 1 fonts.
 * Produces an ASCII-safe document (Unicode characters are transliterated) so exports work on every
 * Android PDF viewer without embedding font binaries.
 */
object PdfWriter {
    data class Page(val lines: List<String>)

    fun build(title: String, pages: List<Page>): ByteArray {
        require(pages.isNotEmpty()) { "A PDF needs at least one page" }
        val out = ByteArrayOutputStream()
        val offsets = mutableMapOf<Int, Int>()
        fun write(s: String) { out.write(s.toByteArray(Charsets.ISO_8859_1)) }
        fun beginObj(id: Int) { offsets[id] = out.size(); write("$id 0 obj\n") }
        fun endObj() { write("endobj\n") }

        write("%PDF-1.4\n%\u00E2\u00E3\u00CF\u00D3\n")

        // Object allocation: 1 Catalog, 2 Pages, 3 Font Helvetica-Bold, 4 Font Helvetica, 5 Font Courier,
        // 6 Info, then for each page: content stream object and page object.
        val pageCount = pages.size
        val pageObjIds = IntArray(pageCount) { 7 + it * 2 }
        val contentObjIds = IntArray(pageCount) { 8 + it * 2 }

        beginObj(1)
        write("<< /Type /Catalog /Pages 2 0 R >>\n")
        endObj()

        beginObj(2)
        write("<< /Type /Pages /Kids [${pageObjIds.joinToString(" ") { "$it 0 R" }}] /Count $pageCount >>\n")
        endObj()

        beginObj(3)
        write("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>\n")
        endObj()
        beginObj(4)
        write("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>\n")
        endObj()
        beginObj(5)
        write("<< /Type /Font /Subtype /Type1 /BaseFont /Courier /Encoding /WinAnsiEncoding >>\n")
        endObj()

        beginObj(6)
        write("<< /Title (${pdfString(title)}) /Producer (VOLT AutoScan local report) /Creator (VOLT AutoScan) >>\n")
        endObj()

        for (i in 0 until pageCount) {
            val content = contentStream(pages[i].lines, pageNumber = i + 1, pageCount = pageCount)
            val contentBytes = content.toByteArray(Charsets.ISO_8859_1)
            beginObj(contentObjIds[i])
            write("<< /Length ${contentBytes.size} >>\nstream\n")
            out.write(contentBytes)
            if (!content.endsWith("\n")) write("\n")
            write("endstream\n")
            endObj()

            beginObj(pageObjIds[i])
            write(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 3 0 R /F2 4 0 R /F3 5 0 R >> >> " +
                    "/Contents ${contentObjIds[i]} 0 R >>\n"
            )
            endObj()
        }

        val objectCount = 6 + pageCount * 2
        val xrefOffset = out.size()
        write("xref\n0 ${objectCount + 1}\n")
        write("0000000000 65535 f \n")
        for (id in 1..objectCount) {
            val off = offsets[id] ?: 0
            write(String.format(Locale.US, "%010d 00000 n \n", off))
        }
        write("trailer\n<< /Size ${objectCount + 1} /Root 1 0 R /Info 6 0 R >>\nstartxref\n$xrefOffset\n%%EOF\n")
        return out.toByteArray()
    }

    /** Each line is rendered with Courier 7.2pt; first line of every page is the title. */
    private fun contentStream(lines: List<String>, pageNumber: Int, pageCount: Int): String {
        val sb = StringBuilder()
        sb.append("BT\n")
        var y = 816.0
        lines.forEachIndexed { index, rawLine ->
            val line = asciiSafe(rawLine)
            if (index == 0) {
                sb.append("/F1 11 Tf\n")
                sb.append("1 0 0 1 28.0 ${fmt(y)} Tm\n")
                sb.append("(${pdfString(line.take(95))}) Tj\n")
                y -= 20.0
                sb.append("/F2 7.5 Tf\n")
                sb.append("0.42 0.45 0.50 rg\n")
                sb.append("1 0 0 1 28.0 ${fmt(y)} Tm\n")
                val sub = "Generated locally by VOLT AutoScan — informational only, not a certified mechanical inspection."
                sb.append("(${pdfString(sub)}) Tj\n")
                sb.append("0.07 0.09 0.12 rg\n")
                sb.append("/F3 7.4 Tf\n")
                y -= 16.0
            } else {
                sb.append("1 0 0 1 28.0 ${fmt(y)} Tm\n")
                sb.append("(${pdfString(line.take(126))}) Tj\n")
                y -= 10.3
            }
        }
        sb.append("ET\n")
        // Footer with page number.
        sb.append("BT\n/F2 7 Tf\n0.42 0.45 0.50 rg\n1 0 0 1 28.0 18.0 Tm\n")
        sb.append("(${pdfString("Page $pageNumber of $pageCount")}) Tj\nET\n")
        return sb.toString()
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)

    private fun asciiSafe(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(
                when (ch) {
                    '\u20B9' -> "Rs."
                    '\u2014', '\u2013', '\u2212' -> "-"
                    '\u2018', '\u2019' -> "'"
                    '\u201C', '\u201D' -> "\""
                    '\u00B0' -> " deg"
                    '\u00D7' -> "x"
                    '\u2022' -> "*"
                    '\u2026' -> "..."
                    '\u2264' -> "<="
                    '\u2265' -> ">="
                    '\u00B5' -> "u"
                    else -> if (ch.code in 32..126) ch else '?'
                }
            )
        }
        return sb.toString()
    }

    private fun pdfString(s: String): String {
        val sb = StringBuilder()
        for (ch in asciiSafe(s)) {
            when (ch) {
                '(' -> sb.append("\\(")
                ')' -> sb.append("\\)")
                '\\' -> sb.append("\\\\")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }
}
