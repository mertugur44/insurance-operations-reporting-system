package com.insuranceops.main;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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

    @Autowired private MockMvc mvc;
    @Autowired private JdbcClient jdbc;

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
    }

    @Test
    void downloadsNativeExcelWithTypedRowsFiltersAndSeparateTotals() throws Exception {
        var response = mvc.perform(get("/api/reports/operations.xlsx").param("from", APRIL).param("to", APRIL_END))
                .andExpect(status().isOk()).andExpect(content().contentType(XLSX))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"insurance-operations-2025-04-01-to-2025-04-30.xlsx\""))
                .andReturn().getResponse();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(response.getContentAsByteArray()))) {
            assertThat(workbook.getSheet("Report info").getRow(1).getCell(1).getLocalDateTimeCellValue().toLocalDate())
                    .isEqualTo(LocalDate.parse(APRIL));
            var policies = workbook.getSheet("Policies");
            assertThat(policies.getLastRowNum()).isEqualTo(2);
            assertThat(policies.getCTWorksheet().getAutoFilter().getRef()).isEqualTo("A1:H3");
            assertThat(policies.getPaneInformation().isFreezePane()).isTrue();
            var home = policies.getRow(2);
            assertThat(home.getCell(0).getStringCellValue()).isEqualTo("REPORT-HOME");
            var issued = home.getCell(3);
            assertThat(issued.getCellType()).isEqualTo(CellType.NUMERIC);
            assertThat(DateUtil.isCellDateFormatted(issued)).isTrue();
            assertThat(issued.getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.parse(APRIL_END));
            assertThat(home.getCell(7).getNumericCellValue()).isEqualTo(650);
            assertThat(workbook.getSheet("Payments").getLastRowNum()).isEqualTo(4);
            assertThat(workbook.getSheet("Claims").getLastRowNum()).isEqualTo(2);
            var totals = workbook.getSheet("Currency totals");
            assertTotal(totals.getRow(1), "EUR", 0, 0, 25, 0, 0);
            assertTotal(totals.getRow(2), "TRY", 1200, 310, 0, 1, 47.50);
            assertTotal(totals.getRow(3), "USD", 650, 100, 100, 1, 12);
            var monthly = workbook.getSheet("Monthly summary").getRow(1);
            assertThat(monthly.getCell(0).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(LocalDate.parse(APRIL));
            assertThat(monthly.getCell(4).getNumericCellValue()).isEqualTo(999.99);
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
            assertThat(text).contains("Currency totals", "Policies", "Payments", "Claims", "Monthly summary",
                            "REPORT-CAR", "REPORT-OLD", "1,200.00", "310.00", "25.00", "47.50", "999.99", "115.25")
                    .doesNotContain("REPORT-HOME", "USD", "650.00", "444.00");
            assertThat(text).containsPattern("TRY 1 1,200\\.00 310\\.00 0\\.00 1 47\\.50")
                    .containsPattern("EUR 0 0\\.00 0\\.00 25\\.00 0 0\\.00");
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
            assertThat(new PDFTextStripper().getText(pdf)).contains("No matching records.");
        }
        var emptyWorkbook = mvc.perform(get("/api/reports/operations.xlsx").param("from", "2001-01-01")
                        .param("to", "2001-01-31"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(emptyWorkbook))) {
            assertThat(workbook.getNumberOfSheets()).isEqualTo(6);
            assertThat(workbook.getSheet("Report info").getRow(6).getCell(1).getStringCellValue())
                    .isEqualTo("No matching records.");
            for (int i = 1; i < workbook.getNumberOfSheets(); i++) {
                assertThat(workbook.getSheetAt(i).getLastRowNum()).isZero();
            }
        }
        var partial = mvc.perform(get("/api/reports/operations.xlsx").param("from", "2025-04-02").param("to", APRIL_END)
                        .param("product", "HOME"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(partial))) {
            assertThat(workbook.getSheet("Policies").getLastRowNum()).isEqualTo(1);
            assertThat(workbook.getSheet("Claims").getLastRowNum()).isZero();
            assertThat(workbook.getSheet("Monthly summary").getLastRowNum()).isZero();
        }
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
