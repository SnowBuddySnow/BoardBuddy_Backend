package com.boardbuddy.boardbuddyserver.event.application;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

class SimpleXlsxWriterTest {

    private final SimpleXlsxWriter writer = new SimpleXlsxWriter();

    @Test
    void writesOfficeOpenXmlWithLiteralSpreadsheetValues() throws Exception {
        byte[] workbook = writer.write(List.of(
                new SimpleXlsxWriter.SheetData("응답 시트", List.of(
                        List.of("참가자", "전화번호"),
                        List.of("=HYPERLINK(\"bad\")", "010-1234-5678")
                )),
                new SimpleXlsxWriter.SheetData("개인정보 안내", List.of(
                        List.of("주의", "행사 운영 목적으로만 사용")
                ))
        ));

        Map<String, String> entries = unzip(workbook);
        assertThat(entries).containsKeys(
                "[Content_Types].xml",
                "xl/workbook.xml",
                "xl/styles.xml",
                "xl/worksheets/sheet1.xml",
                "xl/worksheets/sheet2.xml"
        );
        assertThat(entries.get("xl/worksheets/sheet1.xml"))
                .contains("t=\"inlineStr\"")
                .contains("=HYPERLINK(&quot;bad&quot;)")
                .doesNotContain("<f>");
        assertThat(entries.get("xl/workbook.xml")).contains("응답 시트", "개인정보 안내");
    }

    private Map<String, String> unzip(byte[] workbook) throws Exception {
        Map<String, String> entries = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(workbook), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return entries;
    }
}
