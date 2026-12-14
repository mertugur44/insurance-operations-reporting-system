package com.insuranceops.main.reporting;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import static com.insuranceops.main.reporting.ReportTable.Kind;

@Component
@Profile("oracle")
class ExcelReportWriter {
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1900, 1, 1);

    byte[] write(ReportFilter filter, List<ReportTable> tables) throws IOException {
        try (var workbook = new XSSFWorkbook(); var output = new ByteArrayOutputStream()) {
            workbook.getProperties().getCoreProperties().setTitle(ReportLabels.BRAND + " | " + filter.scope());
            var headerStyle = workbook.createCellStyle();
            var font = workbook.createFont();
            font.setBold(true);
            font.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFont(font);
            headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setWrapText(true);
            var styles = Map.of(Kind.DATE, formatted(workbook, "[$-041F]dd.mm.yyyy"),
                    Kind.MONTH, formatted(workbook, "[$-041F]mmmm yyyy"),
                    Kind.MONEY, formatted(workbook, "[$-041F]#,##0.00"), Kind.COUNT, formatted(workbook, "[$-041F]#,##0"));
            addReportInfo(workbook, filter, tables, headerStyle, styles.get(Kind.DATE));

            for (var table : tables) {
                var sheet = workbook.createSheet(table.title());
                sheet.createFreezePane(0, 1);
                var header = sheet.createRow(0);
                header.setHeightInPoints(30);
                for (int i = 0; i < table.columns().size(); i++) {
                    var column = table.columns().get(i);
                    var cell = header.createCell(i);
                    cell.setCellValue(column.header());
                    cell.setCellStyle(headerStyle);
                    sheet.setColumnWidth(i, 256 * columnWidth(table, i));
                }
                for (int i = 0; i < table.rows().size(); i++) {
                    var row = sheet.createRow(i + 1);
                    var values = table.rows().get(i);
                    for (int j = 0; j < values.size(); j++) {
                        writeCell(row.createCell(j), values.get(j), styles.get(table.columns().get(j).kind()));
                    }
                }
                sheet.setAutoFilter(new CellRangeAddress(0, table.rows().size(), 0, table.columns().size() - 1));
            }
            workbook.write(output);
            return output.toByteArray();
        }
    }

    private static void addReportInfo(XSSFWorkbook workbook, ReportFilter filter, List<ReportTable> tables,
                                      CellStyle headingStyle, CellStyle dateStyle) {
        var sheet = workbook.createSheet("Rapor bilgileri");
        sheet.setColumnWidth(0, 23 * 256);
        sheet.setColumnWidth(1, 115 * 256);
        var heading = sheet.createRow(0).createCell(0);
        heading.setCellValue(ReportLabels.BRAND);
        heading.setCellStyle(headingStyle);
        addInfoRow(sheet, 1, "Başlangıç (dahil)", filter.from(), dateStyle);
        addInfoRow(sheet, 2, "Bitiş (dahil)", filter.to(), dateStyle);
        addInfoRow(sheet, 3, "Ürün", filter.productLabel(), null);
        addInfoRow(sheet, 4, "Rapor", ReportLabels.SUBTITLE, null);
        addInfoRow(sheet, 5, "Tarih filtresi", ReportLabels.DATE_BASIS, null);
        addInfoRow(sheet, 6, "Ödeme toplamları", ReportLabels.PAYMENT_BASIS, null);
        addInfoRow(sheet, 7, "Aylık özet", ReportLabels.MONTH_BASIS, null);
        addInfoRow(sheet, 8, "Para birimi toplamları", "Her para birimi ayrı gösterilir.", null);
        if (tables.stream().allMatch(table -> table.rows().isEmpty())) {
            addInfoRow(sheet, 9, "Sonuç", "Eşleşen kayıt yok.", null);
        }
    }

    private static void addInfoRow(Sheet sheet, int index, String label, Object value, CellStyle style) {
        var row = sheet.createRow(index);
        row.createCell(0).setCellValue(label);
        writeCell(row.createCell(1), value, style);
    }

    private static CellStyle formatted(XSSFWorkbook workbook, String format) {
        var style = workbook.createCellStyle();
        style.setDataFormat(workbook.createDataFormat().getFormat(format));
        return style;
    }

    private static int columnWidth(ReportTable table, int index) {
        var column = table.columns().get(index);
        int width = Math.max(column.header().length() + 4, column.kind() == Kind.MONTH ? 19 : 15);
        if (column.kind() == Kind.TEXT) {
            int longest = table.rows().stream().map(row -> row.get(index)).filter(String.class::isInstance)
                    .mapToInt(value -> ((String) value).length()).max().orElse(0);
            width = Math.max(width, longest + 4);
        }
        return Math.min(width, 42);
    }

    private static void writeCell(Cell cell, Object value, CellStyle style) {
        if (value instanceof LocalDate date) {
            if (date.isBefore(EXCEL_EPOCH)) {
                cell.setCellValue((style.getDataFormatString().contains("mmmm") ? ReportLabels.MONTH : ReportLabels.DATE)
                        .format(date));
            } else {
                cell.setCellValue(date);
                cell.setCellStyle(style);
            }
        } else if (value instanceof Number number) {
            var exact = new BigDecimal(number.toString());
            if (exact.stripTrailingZeros().precision() <= 15) {
                cell.setCellValue(number.doubleValue());
                cell.setCellStyle(style);
            } else {
                cell.setCellValue(exact.toPlainString().replace('.', ','));
            }
        } else if (value != null) {
            cell.setCellValue(value.toString());
        }
    }
}
