package com.boardbuddy.boardbuddyserver.event.application

import org.springframework.stereotype.Component
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

@Component
class SimpleXlsxWriter {

    fun write(sheets: List<SheetData>?): ByteArray {
        if (sheets.isNullOrEmpty()) {
            throw IllegalArgumentException("At least one workbook sheet is required")
        }
        try {
            ByteArrayOutputStream().use { output ->
                ZipOutputStream(output, StandardCharsets.UTF_8).use { zip ->
                    add(zip, "[Content_Types].xml", contentTypes(sheets.size))
                    add(zip, "_rels/.rels", rootRelationships())
                    add(zip, "xl/workbook.xml", workbook(sheets))
                    add(zip, "xl/_rels/workbook.xml.rels", workbookRelationships(sheets.size))
                    add(zip, "xl/styles.xml", styles())
                    for (index in sheets.indices) {
                        add(zip, "xl/worksheets/sheet${index + 1}.xml", worksheet(sheets[index]))
                    }
                    zip.finish()
                    return output.toByteArray()
                }
            }
        } catch (exception: IOException) {
            throw IllegalStateException("Failed to create XLSX workbook", exception)
        }
    }

    private fun add(zip: ZipOutputStream, path: String, content: String) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(content.toByteArray(StandardCharsets.UTF_8))
        zip.closeEntry()
    }

    private fun contentTypes(sheetCount: Int): String {
        val overrides = StringBuilder()
        for (index in 1..sheetCount) {
            overrides.append("<Override PartName=\"/xl/worksheets/sheet")
                .append(index)
                .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>")
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
<Default Extension="xml" ContentType="application/xml"/>
<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
<Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
$overrides
</Types>""".trimIndent().replace("\n", "")
    }

    private fun rootRelationships(): String {
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
</Relationships>""".trimIndent().replace("\n", "")
    }

    private fun workbook(sheets: List<SheetData>): String {
        val sheetXml = StringBuilder()
        for (index in sheets.indices) {
            sheetXml.append("<sheet name=\"")
                .append(escape(sheets[index].name))
                .append("\" sheetId=\"")
                .append(index + 1)
                .append("\" r:id=\"rId")
                .append(index + 1)
                .append("\"/>")
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
<sheets>$sheetXml</sheets></workbook>""".trimIndent().replace("\n", "")
    }

    private fun workbookRelationships(sheetCount: Int): String {
        val relationships = StringBuilder()
        for (index in 1..sheetCount) {
            relationships.append("<Relationship Id=\"rId")
                .append(index)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                .append(index)
                .append(".xml\"/>")
        }
        relationships.append("<Relationship Id=\"rId")
            .append(sheetCount + 1)
            .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
$relationships</Relationships>""".trimIndent().replace("\n", "")
    }

    private fun styles(): String {
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<fonts count="2"><font><sz val="11"/><name val="Aptos"/></font>
<font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Aptos"/></font></fonts>
<fills count="3"><fill><patternFill patternType="none"/></fill>
<fill><patternFill patternType="gray125"/></fill>
<fill><patternFill patternType="solid"><fgColor rgb="FF162660"/><bgColor indexed="64"/></patternFill></fill></fills>
<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="top" wrapText="1"/></xf>
<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyAlignment="1"><alignment vertical="center" wrapText="1"/></xf></cellXfs>
<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>
</styleSheet>""".trimIndent().replace("\n", "")
    }

    private fun worksheet(sheet: SheetData): String {
        val rows = sheet.rows ?: emptyList()
        val columnCount = rows.maxOfOrNull { it.size } ?: 1
        val lastCell = columnName(columnCount) + max(1, rows.size)
        val columns = StringBuilder("<cols>")
        for (column in 0 until columnCount) {
            var maxLength = 8
            for (row in rows) {
                if (column < row.size && row[column] != null) {
                    maxLength = max(maxLength, row[column].length)
                }
            }
            val width = min(45.0, max(10.0, (maxLength + 2).toDouble()))
            columns.append("<col min=\"").append(column + 1).append("\" max=\"")
                .append(column + 1).append("\" width=\"").append(width).append("\" customWidth=\"1\"/>")
        }
        columns.append("</cols>")

        val sheetData = StringBuilder("<sheetData>")
        for (rowIndex in rows.indices) {
            val row = rows[rowIndex]
            sheetData.append("<row r=\"").append(rowIndex + 1).append("\">")
            for (columnIndex in row.indices) {
                val reference = columnName(columnIndex + 1) + (rowIndex + 1)
                sheetData.append("<c r=\"").append(reference).append("\" t=\"inlineStr\" s=\"")
                    .append(if (rowIndex == sheet.headerRowIndex) 1 else 0)
                    .append("\"><is><t xml:space=\"preserve\">")
                    .append(escape(row[columnIndex]))
                    .append("</t></is></c>")
            }
            sheetData.append("</row>")
        }
        sheetData.append("</sheetData>")

        val freezePane = if (sheet.headerRowIndex == 0) {
            "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>"
        } else {
            "<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>"
        }
        val autoFilter = if (sheet.headerRowIndex == 0 && rows.size > 1) {
            "<autoFilter ref=\"A1:$lastCell\"/>"
        } else {
            ""
        }
        return """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
<dimension ref="A1:$lastCell"/>$freezePane$columns$sheetData$autoFilter</worksheet>""".trimIndent().replace("\n", "")
    }

    private fun columnName(columnNumber: Int): String {
        val name = StringBuilder()
        var current = columnNumber
        while (current > 0) {
            current--
            name.insert(0, ('A'.code + current % 26).toChar())
            current /= 26
        }
        return name.toString()
    }

    private fun escape(value: String?): String {
        if (value == null) {
            return ""
        }
        return value.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    data class SheetData(
        val name: String,
        val rows: List<List<String>>?,
        val headerRowIndex: Int = 0
    ) {
        constructor(name: String, rows: List<List<String>>?) : this(name, rows, 0)
    }
}
