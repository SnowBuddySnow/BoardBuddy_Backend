package com.boardbuddy.boardbuddyserver.event.application;

import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

@Component
public class SimpleXlsxWriter {

    public byte[] write(List<SheetData> sheets) {
        if (sheets == null || sheets.isEmpty()) {
            throw new IllegalArgumentException("At least one workbook sheet is required");
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream();
             ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8)) {
            add(zip, "[Content_Types].xml", contentTypes(sheets.size()));
            add(zip, "_rels/.rels", rootRelationships());
            add(zip, "xl/workbook.xml", workbook(sheets));
            add(zip, "xl/_rels/workbook.xml.rels", workbookRelationships(sheets.size()));
            add(zip, "xl/styles.xml", styles());
            for (int index = 0; index < sheets.size(); index++) {
                add(zip, "xl/worksheets/sheet" + (index + 1) + ".xml", worksheet(sheets.get(index)));
            }
            zip.finish();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to create XLSX workbook", exception);
        }
    }

    private void add(ZipOutputStream zip, String path, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private String contentTypes(int sheetCount) {
        StringBuilder overrides = new StringBuilder();
        for (int index = 1; index <= sheetCount; index++) {
            overrides.append("<Override PartName=\"/xl/worksheets/sheet")
                    .append(index)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                + overrides
                + "</Types>";
    }

    private String rootRelationships() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private String workbook(List<SheetData> sheets) {
        StringBuilder sheetXml = new StringBuilder();
        for (int index = 0; index < sheets.size(); index++) {
            sheetXml.append("<sheet name=\"")
                    .append(escape(sheets.get(index).name()))
                    .append("\" sheetId=\"")
                    .append(index + 1)
                    .append("\" r:id=\"rId")
                    .append(index + 1)
                    .append("\"/>");
        }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                + "<sheets>" + sheetXml + "</sheets></workbook>";
    }

    private String workbookRelationships(int sheetCount) {
        StringBuilder relationships = new StringBuilder();
        for (int index = 1; index <= sheetCount; index++) {
            relationships.append("<Relationship Id=\"rId")
                    .append(index)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(index)
                    .append(".xml\"/>");
        }
        relationships.append("<Relationship Id=\"rId")
                .append(sheetCount + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + relationships + "</Relationships>";
    }

    private String styles() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Aptos\"/></font>"
                + "<font><b/><color rgb=\"FFFFFFFF\"/><sz val=\"11\"/><name val=\"Aptos\"/></font></fonts>"
                + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill>"
                + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF162660\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"2\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\"><alignment vertical=\"top\" wrapText=\"1\"/></xf>"
                + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyAlignment=\"1\"><alignment vertical=\"center\" wrapText=\"1\"/></xf></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>";
    }

    private String worksheet(SheetData sheet) {
        List<List<String>> rows = sheet.rows() == null ? List.of() : sheet.rows();
        int columnCount = rows.stream().mapToInt(List::size).max().orElse(1);
        String lastCell = columnName(columnCount) + Math.max(1, rows.size());
        StringBuilder columns = new StringBuilder("<cols>");
        for (int column = 0; column < columnCount; column++) {
            int maxLength = 8;
            for (List<String> row : rows) {
                if (column < row.size() && row.get(column) != null) {
                    maxLength = Math.max(maxLength, row.get(column).length());
                }
            }
            double width = Math.min(45, Math.max(10, maxLength + 2));
            columns.append("<col min=\"").append(column + 1).append("\" max=\"")
                    .append(column + 1).append("\" width=\"").append(width).append("\" customWidth=\"1\"/>");
        }
        columns.append("</cols>");

        StringBuilder sheetData = new StringBuilder("<sheetData>");
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            List<String> row = rows.get(rowIndex);
            sheetData.append("<row r=\"").append(rowIndex + 1).append("\">");
            for (int columnIndex = 0; columnIndex < row.size(); columnIndex++) {
                String reference = columnName(columnIndex + 1) + (rowIndex + 1);
                sheetData.append("<c r=\"").append(reference).append("\" t=\"inlineStr\" s=\"")
                        .append(rowIndex == sheet.headerRowIndex() ? 1 : 0)
                        .append("\"><is><t xml:space=\"preserve\">")
                        .append(escape(row.get(columnIndex)))
                        .append("</t></is></c>");
            }
            sheetData.append("</row>");
        }
        sheetData.append("</sheetData>");

        String freezePane = sheet.headerRowIndex() == 0
                ? "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/></sheetView></sheetViews>"
                : "<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>";
        String autoFilter = sheet.headerRowIndex() == 0 && rows.size() > 1
                ? "<autoFilter ref=\"A1:" + lastCell + "\"/>"
                : "";
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<dimension ref=\"A1:" + lastCell + "\"/>" + freezePane + columns + sheetData + autoFilter
                + "</worksheet>";
    }

    private String columnName(int columnNumber) {
        StringBuilder name = new StringBuilder();
        int current = columnNumber;
        while (current > 0) {
            current--;
            name.insert(0, (char) ('A' + current % 26));
            current /= 26;
        }
        return name.toString();
    }

    private String escape(String value) {
        if (value == null) {
            return "";
        }
        return value.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    public record SheetData(String name, List<List<String>> rows, int headerRowIndex) {
        public SheetData(String name, List<List<String>> rows) {
            this(name, rows, 0);
        }
    }
}
