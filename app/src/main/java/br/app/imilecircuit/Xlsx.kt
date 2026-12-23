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

    /**
     * Uma linha por PARADA (prédio/casa), já organizada pelo Organizador:
     *  - Address Line 1: "Rua Francisco Caminhoa, 162"  (só rua e número: o Circuit acha certo)
     *  - Address Line 2: bairro
     *  - Package Count e Notes: só o número de pacotes; os nomes vão em Recipient Name, sem complemento
     */
    fun rows(stops: List<Organizer.Stop>): List<List<String>> = stops.map { s ->
        // só os nomes: o complemento fica no app de entregas, o Excel leva rua e número
        val who = s.clients.map { (d, n) -> d.name.ifBlank { "?" } + if (n.number.isNotEmpty() && n.number != s.number) " (nº ${n.number})" else "" }.distinct()
        listOf(
            s.title,
            s.district,
            s.city, s.state, s.cepText, "Brasil",
            names(who),
            s.packages.toString(),
            // notas: só o número de pacotes, limpo (para você ajustar o contador do Circuit)
            s.packages.toString()
        )
    }

    /** Nomes inteiros até ~400 letras; num prédio grande, o resto vira "+12". */
    private fun names(who: List<String>): String {
        val out = StringBuilder(); var n = 0
        for (w in who) { if (n > 0 && out.length + w.length > 390) break; if (n > 0) out.append(" / "); out.append(w); n++ }
        return if (n < who.size) "$out / +${who.size - n}" else out.toString()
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
        .filter { it == '\t' || it == '\n' || it in ' '..'\uFFFD' }
}
