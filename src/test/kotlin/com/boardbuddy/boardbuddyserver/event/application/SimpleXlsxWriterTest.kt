package com.boardbuddy.boardbuddyserver.event.application

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipInputStream

class SimpleXlsxWriterTest {

    private val writer = SimpleXlsxWriter()

    @Test
    fun writesOfficeOpenXmlWithLiteralSpreadsheetValues() {
        val workbook = writer.write(
            listOf(
                SimpleXlsxWriter.SheetData(
                    "응답 시트",
                    listOf(
                        listOf("참가자", "전화번호"),
                        listOf("=HYPERLINK(\"bad\")", "010-1234-5678")
                    )
                ),
                SimpleXlsxWriter.SheetData(
                    "개인정보 안내",
                    listOf(
                        listOf("주의", "행사 운영 목적으로만 사용")
                    )
                )
            )
        )

        val entries = unzip(workbook)
        assertThat(entries).containsKeys(
            "[Content_Types].xml",
            "xl/workbook.xml",
            "xl/styles.xml",
            "xl/worksheets/sheet1.xml",
            "xl/worksheets/sheet2.xml"
        )
        assertThat(entries["xl/worksheets/sheet1.xml"])
            .contains("t=\"inlineStr\"")
            .contains("=HYPERLINK(&quot;bad&quot;)")
            .doesNotContain("<f>")
        assertThat(entries["xl/workbook.xml"]).contains("응답 시트", "개인정보 안내")
    }

    private fun unzip(workbook: ByteArray): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(workbook), StandardCharsets.UTF_8).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                entries[entry.name] = String(zip.readAllBytes(), StandardCharsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return entries
    }
}
