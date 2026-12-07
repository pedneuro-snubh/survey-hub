package org.surveyhub.core.export

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Minimal write-only .xlsx producer: emits one or more worksheets (a header row +
 * data rows each) as a valid OOXML workbook, using only `java.util.zip` + string
 * building (works on both the JVM and Android, no Apache POI needed).
 *
 * Cells are written as inline strings, except [Number] values which become
 * numeric cells. No styling: researchers consume the data, not the formatting.
 */
object XlsxWriter {

    /** One worksheet: a header row + data rows. */
    data class Sheet(val name: String, val header: List<String>, val rows: List<List<Any?>>)

    fun write(sheetName: String, header: List<String>, rows: List<List<Any?>>): ByteArray =
        write(listOf(Sheet(sheetName, header, rows)))

    /** A workbook with one worksheet per [Sheet], in order (names must be unique, max 31 chars). */
    fun write(sheets: List<Sheet>): ByteArray {
        require(sheets.isNotEmpty()) { "a workbook needs at least one sheet" }
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            zip.put("[Content_Types].xml", contentTypes(sheets.size))
            zip.put("_rels/.rels", ROOT_RELS)
            zip.put("xl/workbook.xml", workbookXml(sheets.map { it.name }))
            zip.put("xl/_rels/workbook.xml.rels", workbookRels(sheets.size))
            sheets.forEachIndexed { i, sh -> zip.put("xl/worksheets/sheet${i + 1}.xml", sheetXml(listOf(sh.header) + sh.rows)) }
        }
        return bos.toByteArray()
    }

    /** Excel's sheet-name rules: max 31 chars, none of []:*?/\ . */
    fun safeSheetName(name: String): String = name.replace(Regex("[\\[\\]:*?/\\\\]"), "_").take(31)

    private fun ZipOutputStream.put(name: String, content: String) {
        putNextEntry(ZipEntry(name))
        write(content.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun sheetXml(allRows: List<List<Any?>>): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        allRows.forEachIndexed { r, row ->
            val rowNum = r + 1
            append("""<row r="$rowNum">""")
            row.forEachIndexed { c, value ->
                val ref = "${colLetter(c)}$rowNum"
                when (value) {
                    is Number -> append("""<c r="$ref"><v>$value</v></c>""")
                    else -> {
                        val s = value?.toString().orEmpty()
                        if (s.isEmpty()) {
                            append("""<c r="$ref"/>""")
                        } else {
                            append("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">${xmlEscape(s)}</t></is></c>""")
                        }
                    }
                }
            }
            append("</row>")
        }
        append("</sheetData></worksheet>")
    }

    private fun workbookXml(names: List<String>): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" """ +
            """xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""" +
            names.mapIndexed { i, n -> """<sheet name="${xmlEscape(n)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>""" }.joinToString("") +
            """</sheets></workbook>"""

    private fun contentTypes(n: Int): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">""" +
            """<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>""" +
            """<Default Extension="xml" ContentType="application/xml"/>""" +
            """<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>""" +
            (1..n).joinToString("") { """<Override PartName="/xl/worksheets/sheet$it.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""" } +
            """</Types>"""

    private fun workbookRels(n: Int): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            (1..n).joinToString("") { """<Relationship Id="rId$it" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$it.xml"/>""" } +
            """</Relationships>"""

    /** 0 → "A", 25 → "Z", 26 → "AA". */
    private fun colLetter(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (true) {
            sb.insert(0, ('A' + n % 26))
            n = n / 26 - 1
            if (n < 0) break
        }
        return sb.toString()
    }

    private fun xmlEscape(s: String): String = buildString(s.length) {
        for (ch in s) when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }

    private const val ROOT_RELS =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""" +
            """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""" +
            """<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>""" +
            """</Relationships>"""
}
