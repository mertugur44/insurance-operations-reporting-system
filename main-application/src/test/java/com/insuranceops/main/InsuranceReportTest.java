package com.insuranceops.main;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.insuranceops.main.analysis.AnalysisMetrics.*;
import com.insuranceops.main.reporting.AnalysisData;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.ContentDisposition;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("oracle")
@Transactional
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class InsuranceReportTest {
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String APRIL = "2025-04-01";
    private static final String APRIL_END = "2025-04-30";

    private MockMvc mvc;

    @Autowired
    void configureMvc(WebApplicationContext context) {
        mvc = SecuredMvc.administrator(context);
    }
    @Autowired private JdbcClient jdbc;
    @Autowired private AnalysisData analysisData;

    @BeforeEach
    void seedReportData() {
        long customer = insert("INSERT INTO customer (full_name) VALUES ('Report Test Customer')");
        long vehicle = insert("INSERT INTO vehicle (customer_id, vin, make, model) VALUES (?, ?, 'Sample', 'Car')",
                customer, UUID.randomUUID().toString().replace("-", "").substring(0, 17));
        long home = insert("INSERT INTO home (customer_id, address_line, city) VALUES (?, 'Sample Street', 'Sample City')",
                customer);
        long carPolicy = policy(vehicle, null, "TRY", 1200, "REPORT-CAR", "2025-04-01 03:30:00 +03:00");
        long homePolicy = policy(null, home, "USD", 650, "REPORT-HOME", "2025-05-01 02:59:00 +03:00");
        long oldPolicy = policy(vehicle, null, "EUR", 444, "REPORT-OLD", "2025-04-01 02:59:00 +03:00");
        payment(carPolicy, 300, "2025-04-09", "2025-05-01 01:30:00 +00:00");
        payment(homePolicy, 100, "2025-04-15", "2025-04-15 12:00:00 +00:00");
        payment(oldPolicy, 25, "2025-03-30", "2025-04-02 12:00:00 +00:00");
        payment(carPolicy, 10, "2025-04-30", null);
        claim(carPolicy, "2025-04-30", "47.50");
        claim(homePolicy, "2025-04-01", "12.00");
        claim(homePolicy, "2025-05-01", "8.00");
        jdbc.sql("DELETE FROM monthly_insurance_summary WHERE month_start = DATE '2025-04-01'").update();
        jdbc.sql("""
                INSERT INTO monthly_insurance_summary (
                    month_start, product_type, currency_code, policy_count, premium_total,
                    payment_due_count, payment_due_total, payment_paid_count, payment_paid_total, claim_count, claim_total)
                VALUES (DATE '2025-04-01', 'VEHICLE', 'TRY', 2, 999.99, 3, 500, 1, 200, 4, 115.25)
                """).update();
        jdbc.sql("DELETE FROM monthly_summary_refresh WHERE month_start = DATE '2025-04-01'").update();
        jdbc.sql("""
                INSERT INTO monthly_summary_refresh (month_start, refreshed_at)
                VALUES (DATE '2025-04-01', TIMESTAMP '2025-05-02 09:15:00 +00:00')
                """).update();
    }

    @Test
    void downloadsNativeExcelWithTypedRowsFiltersAndSeparateTotals() throws Exception {
        var response = mvc.perform(get("/api/reports/operations.xlsx").param("from", APRIL).param("to", APRIL_END))
                .andExpect(status().isOk()).andExpect(content().contentType(XLSX))
                .andReturn().getResponse();
        assertThat(ContentDisposition.parse(response.getHeader("Content-Disposition")).getFilename())
                .isEqualTo("MU-Sigorta-ayrıntılı-2025-04-01_2025-04-30.xlsx");
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            assertThat(workbook.getSheet("Rapor bilgileri").getRow(1).getCell(1).getLocalDateTimeCellValue().toLocalDate())
                    .isEqualTo(LocalDate.parse(APRIL));
            var policies = workbook.getSheet("Poliçeler");
            assertThat(policies.getRow(0).getCell(0).getStringCellValue()).isEqualTo("Poliçe numarası");
            assertThat(policies.getLastRowNum()).isEqualTo(2);
            assertThat(policies.getCTWorksheet().getAutoFilter().getRef()).isEqualTo("A1:I3");
            assertThat(policies.getPaneInformation().isFreezePane()).isTrue();
            var home = policies.getRow(2);
            assertThat(home.getCell(0).getStringCellValue()).isEqualTo("REPORT-HOME");
            assertThat(home.getCell(1).getStringCellValue()).isEqualTo("Konut");
            assertThat(home.getCell(2).getStringCellValue()).isEqualTo("Aktif");
            var issued = home.getCell(3);
            assertThat(issued.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(DateUtil.isCellDateFormatted(issued)).isTrue();
            assertThat(issued.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.parse(APRIL_END));
            assertThat(home.getCell(7).getNumericCellValue()).isEqualTo(650);
            assertThat(home.getCell(8).getStringCellValue()).isEqualTo("Report Test Customer");
            assertThat(workbook.getSheet("Ödemeler").getLastRowNum()).isEqualTo(4);
            assertThat(workbook.getSheet("Hasar dosyaları").getLastRowNum()).isEqualTo(2);
            var totals = workbook.getSheet("Para birimi toplamları");
            var format = new org.apache.poi.ss.usermodel.DataFormatter(java.util.Locale.forLanguageTag("tr-TR"));
            assertThat(format.formatCellValue(issued)).isEqualTo("30.04.2025");
            assertThat(format.formatCellValue(totals.getRow(2).getCell(2))).isEqualTo("1.200,00");
            assertTotal(totals.getRow(1), "EUR", 0, 0, 25, 0, 0);
            assertTotal(totals.getRow(2), "TRY", 1200, 310, 0, 1, 47.50);
            assertTotal(totals.getRow(3), "USD", 650, 100, 100, 1, 12);
            var monthly = workbook.getSheet("Aylık özet").getRow(1);
            assertThat(monthly.getCell(0).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.parse(APRIL));
            assertThat(monthly.getCell(4).getNumericCellValue()).isEqualTo(999.99);
            assertThat(monthly.getCell(11).getStringCellValue()).isEqualTo("02.05.2025 12:15");
        }
    }

    @Test
    void downloadsPdfWithVehicleRowsAndCalculatedCurrencyTotals() throws Exception {
        var response = mvc.perform(get("/api/reports/operations.pdf").param("from", APRIL).param("to", APRIL_END)
                        .param("product", "VEHICLE"))
                .andExpect(status().isOk()).andExpect(content().contentType("application/pdf"))
                .andExpect(header().exists("Content-Disposition")).andReturn().getResponse();
        try (var pdf = Loader.loadPDF(response.getContentAsByteArray())) {
            var text = new PDFTextStripper().getText(pdf).replaceAll("\\s+", " ");
            assertThat(text).contains("Para birimi toplamları", "Poliçeler", "Ödemeler", "Hasar dosyaları", "Aylık özet",
                            "MU Sigorta", "Yönetici özeti", "Report Test Customer", "Araç", "Açık", "30.04.2025", "Nisan 2025",
                            "REPORT-CAR", "REPORT-OLD", "1.200,00", "310,00", "25,00", "47,50", "999,99", "115,25")
                    .doesNotContain("REPORT-HOME", "USD", "650,00", "444,00");
            assertThat(text).contains("TRY 1 1.200,00 310,00 0,00 1 47,50", "EUR 0 0,00 0,00 25,00 0 0,00");
            assertThat(text).contains("Son yenileme", "02.05.2025 12:15");
            for (int page = 1; page <= pdf.getNumberOfPages(); page++) {
                var stripper = new PDFTextStripper();
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                assertThat(stripper.getText(pdf)).containsPattern("Sayfa " + page + "\\s");
            }
        }
    }

    @Test
    void rejectsInvalidFiltersAndReturnsReadableEmptyReports() throws Exception {
        for (String product : List.of("BOAT", "vehicle")) {
            mvc.perform(get("/api/reports/operations.xlsx").param("from", APRIL).param("to", APRIL_END)
                    .param("product", product)).andExpect(status().isBadRequest());
        }
        mvc.perform(get("/api/reports/operations.pdf").param("from", APRIL_END).param("to", APRIL))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/operations.pdf").param("from", "bad-date").param("to", APRIL))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/reports/operations.pdf").param("from", "2025-04-01+03:00").param("to", APRIL_END))
                .andExpect(status().isBadRequest());

        var empty = mvc.perform(get("/api/reports/operations.pdf").param("from", "2001-01-01")
                        .param("to", "2001-01-31"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var pdf = Loader.loadPDF(empty)) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Eşleşen kayıt yok.");
        }
        var emptyWorkbook = mvc.perform(get("/api/reports/operations.xlsx").param("from", "2001-01-01")
                        .param("to", "2001-01-31"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(emptyWorkbook))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(6);
            assertThat(workbook.getSheet("Rapor bilgileri").getRow(9).getCell(1).getStringCellValue())
                    .isEqualTo("Eşleşen kayıt yok.");
            for (int i = 1; i < workbook.getNumberOfSheets(); i++) {
                assertThat(workbook.getSheetAt(i).getLastRowNum()).isZero();
            }
        }
        var partial = mvc.perform(get("/api/reports/operations.xlsx").param("from", "2025-04-02").param("to", APRIL_END)
                        .param("product", "HOME"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(partial))) {
            assertThat(workbook.getSheet("Poliçeler").getLastRowNum()).isEqualTo(1);
            assertThat(workbook.getSheet("Hasar dosyaları").getLastRowNum()).isZero();
            assertThat(workbook.getSheet("Aylık özet").getLastRowNum()).isZero();
        }
    }

    @Test
    void exportsSummaryWithoutCustomerDetails() throws Exception {
        var xlsx = mvc.perform(get("/api/reports/operations.xlsx").param("from", APRIL).param("to", APRIL_END)
                        .param("detail", "SUMMARY")).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(3);
            assertThat(workbook.getSheet("Poliçeler")).isNull();
            assertTotal(workbook.getSheet("Para birimi toplamları").getRow(2), "TRY", 1200, 310, 0, 1, 47.50);
        }
        var pdf = mvc.perform(get("/api/reports/operations.pdf").param("from", APRIL).param("to", APRIL_END)
                        .param("detail", "SUMMARY")).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var document = Loader.loadPDF(pdf)) {
            assertThat(document.getNumberOfPages()).isEqualTo(2);
            assertThat(new PDFTextStripper().getText(document)).contains("Yönetici özeti", "Aylık özet")
                    .doesNotContain("REPORT-CAR", "Report Test Customer");
        }
    }

    @Test
    void capsDetailedSectionsAndStillAggregatesAllRowsInSummary() throws Exception {
        jdbc.sql("""
                INSERT INTO payment (policy_id, due_on, amount)
                SELECT p.id, DATE '2025-04-20', 0.01 FROM policy p
                CROSS JOIN (SELECT LEVEL FROM dual CONNECT BY LEVEL <= 9996)
                WHERE p.policy_number = 'REPORT-CAR'
                """).update();
        var limit = mvc.perform(get("/api/reports/operations.xlsx").param("from", APRIL).param("to", APRIL_END))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(limit))) {
            assertThat(workbook.getSheet("Ödemeler").getLastRowNum()).isEqualTo(10_000);
        }
        jdbc.sql("""
                INSERT INTO payment (policy_id, due_on, amount)
                SELECT id, DATE '2025-04-20', 0.04 FROM policy WHERE policy_number = 'REPORT-CAR'
                """).update();
        for (String format : List.of("xlsx", "pdf")) {
            mvc.perform(get("/api/reports/operations." + format).param("from", APRIL).param("to", APRIL_END))
                    .andExpect(status().isBadRequest());
        }
        var summary = mvc.perform(get("/api/reports/operations.xlsx").param("from", APRIL).param("to", APRIL_END)
                        .param("detail", "SUMMARY"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(summary))) {
            assertThat(workbook.getSheet("Ödemeler")).isNull();
            assertTotal(workbook.getSheet("Para birimi toplamları").getRow(2), "TRY", 1200, 410, 0, 1, 47.50);
        }
    }

    @Test
    void exposesSnapshotRefreshInTheWorkspace() throws Exception {
        mvc.perform(get("/api/workspace/monthly").param("from", APRIL).param("to", APRIL_END))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].REFRESHED_AT").value("2025-05-02T09:15:00+00:00"));
    }

    @Test
    void groundsAgentToolsInOracleAggregatesAndStoredBatchSnapshots() {
        var scope = new Scope(LocalDate.parse(APRIL), LocalDate.parse(APRIL_END), Product.VEHICLE, LocalDate.of(2025, 5, 2));
        assertMetric(analysisData.read(Tool.PORTFOLIO, scope), Metric.PREMIUM, "TRY", "1200.00");
        var payments = analysisData.read(Tool.PAYMENTS, scope);
        assertMetric(payments, Metric.DUE, "TRY", "310");
        assertMetric(payments, Metric.OVERDUE, "TRY", "10");
        assertMetric(payments, Metric.PAID, "EUR", "25");
        assertMetric(analysisData.read(Tool.CLAIMS, scope), Metric.CLAIMED, "TRY", "47.50");
        var snapshots = analysisData.read(Tool.MONTHLY, scope);
        assertMetric(snapshots, Metric.PREMIUM, "TRY", "999.99");
        assertThat(snapshots).allSatisfy(value -> assertThat(value.refreshedAt())
                .isEqualTo(OffsetDateTime.parse("2025-05-02T09:15:00Z")));
        var renewals = new Scope(LocalDate.of(2025, 12, 1), LocalDate.of(2026, 1, 15),
                Product.VEHICLE, LocalDate.of(2025, 12, 1));
        assertMetric(analysisData.read(Tool.RENEWALS, renewals), Metric.RENEWALS, "TRY", "1");
        assertThat(analysisData.read(Tool.CLAIMS, scope)).allSatisfy(value -> assertThat(value.product()).isEqualTo(Product.VEHICLE));
    }

    private static void assertMetric(List<Value> values, Metric metric, String currency, String amount) {
        assertThat(values).filteredOn(value -> value.metric() == metric && value.currency().equals(currency))
                .singleElement().satisfies(value -> assertThat(value.value()).isEqualByComparingTo(amount));
    }

    private static void assertTotal(Row row, String currency, double premium,
                                    double due, double received, int claims, double claimed) {
        assertThat(row.getCell(0).getStringCellValue()).isEqualTo(currency);
        assertThat(row.getCell(2).getNumericCellValue()).isEqualTo(premium);
        assertThat(row.getCell(3).getNumericCellValue()).isEqualTo(due);
        assertThat(row.getCell(4).getNumericCellValue()).isEqualTo(received);
        assertThat(row.getCell(5).getNumericCellValue()).isEqualTo(claims);
        assertThat(row.getCell(6).getNumericCellValue()).isEqualTo(claimed);
    }

    private long policy(Long vehicle, Long home, String currency, int premium, String number, String issuedAt) {
        long quote = insert("""
                INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code, status)
                VALUES (?, ?, ?, ?, 'ACCEPTED')
                """, vehicle, home, premium, currency);
        return insert("""
                INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on, issued_at)
                VALUES (?, ?, DATE '2025-01-01', DATE '2026-01-01', TO_TIMESTAMP_TZ(?, 'YYYY-MM-DD HH24:MI:SS TZH:TZM'))
                """, quote, number, issuedAt);
    }

    private void payment(long policy, int amount, String dueOn, String paidAt) {
        jdbc.sql("""
                INSERT INTO payment (policy_id, amount, due_on, status, paid_at)
                VALUES (?, ?, ?, ?, TO_TIMESTAMP_TZ(?, 'YYYY-MM-DD HH24:MI:SS TZH:TZM'))
                """).params(policy, amount, LocalDate.parse(dueOn), paidAt == null ? "PENDING" : "PAID", paidAt).update();
    }

    private void claim(long policy, String reportedOn, String amount) {
        jdbc.sql("""
                INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount)
                VALUES (?, ?, ?, ?)
                """).params(policy, LocalDate.parse(reportedOn).minusDays(1), LocalDate.parse(reportedOn),
                new BigDecimal(amount)).update();
    }

    private long insert(String sql, Object... parameters) {
        var key = new GeneratedKeyHolder();
        jdbc.sql(sql).params(parameters).update(key, "ID");
        return key.getKey().longValue();
    }
}
