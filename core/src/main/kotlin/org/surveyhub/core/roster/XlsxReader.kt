package org.surveyhub.core.roster

import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Minimal read-only .xlsx parser: unzips the workbook, resolves shared
 * strings, and returns the first worksheet as rows of cell strings (padded to
 * a rectangle). Numbers come back as their literal text. Date cells come back as
 * Excel serial numbers ([RosterImport.parseDate] converts them). Uses only `java.util.zip` +
 * `javax.xml.parsers`, which exist on both the JVM (unit tests) and Android.
 */
object XlsxReader {

    /** Rows of worksheet number [sheet] (1-based; rosters use the first). */
    fun read(bytes: ByteArray, sheet: Int = 1): List<List<String>> {
        var sharedXml: ByteArray? = null
        var sheetXml: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                when (entry.name) {
                    "xl/sharedStrings.xml" -> sharedXml = zin.readBytes()
                    "xl/worksheets/sheet$sheet.xml" -> sheetXml = zin.readBytes()
                }
                entry = zin.nextEntry
            }
        }
        val shared = sharedXml?.let(::parseSharedStrings) ?: emptyList()
        val xml = sheetXml ?: throw IllegalArgumentException("xlsx: xl/worksheets/sheet$sheet.xml not found")
        return parseSheet(xml, shared)
    }

    private fun builder(): DocumentBuilder {
        val f = DocumentBuilderFactory.newInstance()
        f.isNamespaceAware = false
        runCatching { f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        return f.newDocumentBuilder()
    }

    private fun parseSharedStrings(xml: ByteArray): List<String> {
        val doc = builder().parse(ByteArrayInputStream(xml))
        val si = doc.getElementsByTagName("si")
        return (0 until si.length).map { i ->
            val el = si.item(i) as Element
            val ts = el.getElementsByTagName("t")
            buildString { for (j in 0 until ts.length) append(ts.item(j).textContent) }
        }
    }

    private fun parseSheet(xml: ByteArray, shared: List<String>): List<List<String>> {
        val doc = builder().parse(ByteArrayInputStream(xml))
        val rowNodes = doc.getElementsByTagName("row")
        val rows = ArrayList<Map<Int, String>>(rowNodes.length)
        var maxCol = -1
        for (ri in 0 until rowNodes.length) {
            val rowEl = rowNodes.item(ri) as Element
            val cNodes = rowEl.getElementsByTagName("c")
            val cells = HashMap<Int, String>()
            for (ci in 0 until cNodes.length) {
                val c = cNodes.item(ci) as Element
                val col = colIndex(c.getAttribute("r"))
                cells[col] = cellValue(c, shared)
                if (col > maxCol) maxCol = col
            }
            rows.add(cells)
        }
        return rows.map { m -> (0..maxCol).map { m[it] ?: "" } }
    }

    private fun cellValue(c: Element, shared: List<String>): String = when (c.getAttribute("t")) {
        "s" -> firstText(c, "v")?.toIntOrNull()?.let { shared.getOrElse(it) { "" } } ?: ""
        "inlineStr" -> firstText(c, "t") ?: ""
        "b" -> if (firstText(c, "v") == "1") "TRUE" else "FALSE"
        else -> firstText(c, "v") ?: ""
    }

    private fun firstText(parent: Element, tag: String): String? {
        val n = parent.getElementsByTagName(tag)
        return if (n.length > 0) n.item(0).textContent else null
    }

    /** "C" -> 2, "AA" -> 26 (0-based); strips the trailing row number. */
    private fun colIndex(ref: String): Int {
        var col = 0
        for (ch in ref) {
            if (!ch.isLetter()) break
            col = col * 26 + (ch.uppercaseChar() - 'A' + 1)
        }
        return col - 1
    }
}
