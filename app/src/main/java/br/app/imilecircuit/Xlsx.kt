package br.app.imilecircuit

import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Gera um .xlsx simples (uma aba, só texto), sem bibliotecas externas. */
object Xlsx {
    val HEADER = listOf(
        "Address Line 1", "Address Line 2", "City", "State", "Zip", "Country",
        "Recipient Name", "Package Count", "Notes"
    )

    /** Clientes no mesmo endereço viram UMA parada, com a soma dos pacotes. */
    fun stops(list: List<Delivery>): List<List<Delivery>> {
        val groups = mutableListOf<MutableList<Delivery>>()
        val byNumber = HashMap<String, MutableList<MutableList<Delivery>>>()   // só compara com quem tem o mesmo número
        for (d in list) {
            val num = Regex("\\d+").find(d.raw.ifBlank { d.number })?.value?.trimStart('0') ?: ""
            val bucket = byNumber.getOrPut(num) { mutableListOf() }
            val g = bucket.firstOrNull { Same.samePlace(it[0], d) }
            if (g != null) g += d else mutableListOf(d).also { groups += it; bucket += it }
        }
        return groups
    }

    fun rows(list: List<Delivery>): List<List<String>> = stops(list).map { g ->
        val first = g[0]
        val packages = g.sumOf { it.count.coerceAtLeast(1) }
        val comps = g.map { it.complement }.filter { it.isNotBlank() }.distinct()
        val names = g.map { it.name }.filter { it.isNotBlank() }.distinct()
        val notes = if (g.size == 1) first.raw
            else g.joinToString(" | ") { d ->
                val n = d.count.coerceAtLeast(1)
                listOf(d.name.ifBlank { "?" }, d.complement).filter { it.isNotBlank() }.joinToString(" - ") + " ($n pac.)"
            }
        listOf(
            first.line1,
            if (comps.size == 1) comps[0] else "",
            first.city, first.state, "", "Brasil",
            names.joinToString(" / "),
            packages.toString(),
            notes
        )
    }

    fun write(out: OutputStream, rows: List<List<String>>) {
        ZipOutputStream(out).use { z ->
            fun put(name: String, body: String) {
                z.putNextEntry(ZipEntry(name)); z.write(body.toByteArray(Charsets.UTF_8)); z.closeEntry()
            }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
            put("xl/workbook.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Paradas" sheetId="1" r:id="rId1"/></sheets></workbook>""")
            put("xl/_rels/workbook.xml.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
            val sb = StringBuilder("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
            (listOf(HEADER) + rows).forEachIndexed { r, row ->
                sb.append("<row r=\"").append(r + 1).append("\">")
                row.forEachIndexed { c, v ->
                    sb.append("<c r=\"").append(col(c)).append(r + 1).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                        .append(esc(v)).append("</t></is></c>")
                }
                sb.append("</row>")
            }
            sb.append("</sheetData></worksheet>")
            put("xl/worksheets/sheet1.xml", sb.toString())
        }
    }

    private fun col(i: Int): String = if (i < 26) ('A' + i).toString() else col(i / 26 - 1) + ('A' + i % 26)
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .filter { it == '\t' || it == '\n' || it >= ' ' }
}
