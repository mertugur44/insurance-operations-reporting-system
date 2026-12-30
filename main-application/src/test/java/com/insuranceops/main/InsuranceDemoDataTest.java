package com.insuranceops.main;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.Map;

import com.insuranceops.main.demo.DemoDataGenerator;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("oracle")
@Transactional
@EnabledIfSystemProperty(named = "demo.tests", matches = "true")
class InsuranceDemoDataTest {
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 14);
    private static final Map<String, Long> COUNTS = Map.of(
            "customer", 300L, "vehicle", 300L, "home", 200L, "quote", 560L,
            "policy", 500L, "payment", 1000L, "claim", 140L);

    @Autowired private DemoDataGenerator generator;
    @Autowired private JdbcClient jdbc;
    private MockMvc mvc;

    @Autowired
    void configureMvc(WebApplicationContext context) {
        mvc = SecuredMvc.administrator(context);
    }

    @Test
    void seedsReproduciblyAndKeepsExistingRecords() {
        jdbc.sql("INSERT INTO customer (full_name, email) VALUES ('Existing Example', 'existing@example.test')").update();
        var before = COUNTS.keySet().stream().collect(java.util.stream.Collectors.toMap(table -> table, this::count));

        var first = generator.seed(AS_OF);
        assertThat(first.inserted()).isTrue();
        assertThat(first.asOf()).isEqualTo(AS_OF);
        assertThat(first.firstMonth().toString()).isEqualTo("2025-12");
        assertThat(first.lastMonth().toString()).isEqualTo("2026-11");
        assertThat(generator.seed(AS_OF.plusMonths(1)).inserted()).isFalse();
        assertThat(generator.seed(AS_OF).asOf()).isEqualTo(AS_OF);
        COUNTS.forEach((table, amount) -> assertThat(count(table) - before.get(table)).as(table).isEqualTo(amount));
        assertThat(jdbc.sql("SELECT full_name FROM customer WHERE email = 'existing@example.test'")
                .query(String.class).single()).isEqualTo("Existing Example");
        assertThat(jdbc.sql("SELECT COUNT(DISTINCT email) FROM customer WHERE REGEXP_LIKE(email, '^[a-z]+[.][a-z]+@example[.]com$')")
                .query(Integer.class).single()).isEqualTo(300);
        assertThat(jdbc.sql("SELECT COUNT(DISTINCT vin) FROM vehicle WHERE REGEXP_LIKE(vin, '^ZZ7[A-HJ-NPR-Z0-9]{14}$')")
                .query(Integer.class).single()).isEqualTo(300);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM quote q
                LEFT JOIN vehicle v ON v.id = q.vehicle_id LEFT JOIN home h ON h.id = q.home_id
                JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
                LEFT JOIN policy p ON p.quote_id = q.id
                WHERE c.email LIKE '%@example.com' AND (c.created_at > q.created_at OR q.created_at > p.issued_at
                    OR h.address_line LIKE 'Demo %'
                    OR (p.status = 'CANCELLED' AND (p.cancelled_on IS NULL OR p.cancelled_on < p.coverage_start_on
                        OR p.cancelled_on >= p.coverage_end_on)))
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM payment pay JOIN policy p ON p.id = pay.policy_id
                WHERE p.policy_number LIKE 'DEMO-V1-%' AND
                    (pay.due_on < p.coverage_start_on OR pay.due_on >= p.coverage_end_on OR pay.paid_at < p.issued_at
                    OR CAST(SYS_EXTRACT_UTC(pay.paid_at) AS DATE) >= p.cancelled_on)
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("SELECT DISTINCT status FROM policy WHERE policy_number LIKE 'DEMO-V1-%'")
                .query(String.class).list()).containsExactlyInAnyOrder("ACTIVE", "EXPIRED", "CANCELLED");
        assertThat(jdbc.sql("""
                SELECT COUNT(DISTINCT TRUNC(CAST(p.issued_at AT TIME ZONE 'UTC' AS DATE), 'MM'))
                FROM policy p WHERE policy_number LIKE 'DEMO-V1-%'
                """).query(Integer.class).single()).isEqualTo(12);
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM (
                    SELECT COALESCE(v.customer_id, h.customer_id)
                    FROM policy p JOIN quote q ON q.id = p.quote_id
                    LEFT JOIN vehicle v ON v.id = q.vehicle_id LEFT JOIN home h ON h.id = q.home_id
                    WHERE p.policy_number LIKE 'DEMO-V1-%'
                    GROUP BY COALESCE(v.customer_id, h.customer_id)
                    HAVING COUNT(DISTINCT CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END) = 2
                       AND COUNT(DISTINCT TRUNC(CAST(p.issued_at AT TIME ZONE 'UTC' AS DATE), 'MM')) = 2
                )
                """).query(Integer.class).single()).isPositive();
        assertThat(jdbc.sql("""
                SELECT DISTINCT pay.status FROM payment pay JOIN policy p ON p.id = pay.policy_id
                WHERE p.policy_number LIKE 'DEMO-V1-%'
                """).query(String.class).list()).containsExactlyInAnyOrder("PENDING", "OVERDUE", "PAID");
        assertThat(jdbc.sql("""
                SELECT DISTINCT c.status FROM claim c JOIN policy p ON p.id = c.policy_id
                WHERE p.policy_number LIKE 'DEMO-V1-%'
                """).query(String.class).list()).containsExactlyInAnyOrder("OPEN", "APPROVED", "REJECTED");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM claim c JOIN policy p ON c.policy_id = p.id
                WHERE p.policy_number LIKE 'DEMO-V1-%' AND c.status = 'REJECTED' AND c.rejection_reason IS NULL
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM (
                    SELECT p.id FROM policy p JOIN quote q ON p.quote_id = q.id JOIN claim c ON c.policy_id = p.id
                    WHERE p.policy_number LIKE 'DEMO-V1-%' AND c.status <> 'REJECTED'
                    GROUP BY p.id, q.insured_value HAVING SUM(c.claimed_amount) > q.insured_value
                )
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM policy a JOIN quote qa ON a.quote_id = qa.id
                JOIN policy b ON a.id < b.id JOIN quote qb ON b.quote_id = qb.id
                WHERE a.policy_number LIKE 'DEMO-V1-%' AND b.policy_number LIKE 'DEMO-V1-%'
                  AND a.status = 'ACTIVE' AND b.status = 'ACTIVE'
                  AND (qa.vehicle_id = qb.vehicle_id OR qa.home_id = qb.home_id)
                  AND a.coverage_start_on < b.coverage_end_on AND b.coverage_start_on < a.coverage_end_on
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM (
                    SELECT p.id FROM policy p JOIN quote q ON q.id = p.quote_id JOIN payment pay ON pay.policy_id = p.id
                    WHERE p.policy_number LIKE 'DEMO-V1-%'
                    GROUP BY p.id, q.premium_amount HAVING SUM(pay.amount) <> q.premium_amount
                )
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM quote q JOIN policy p ON p.quote_id=q.id
                WHERE p.policy_number LIKE 'DEMO-V1-%' AND q.premium_amount <> CASE WHEN q.vehicle_id IS NOT NULL
                    THEN insurance_premium.vehicle_premium(q.insured_value,q.age_years,q.previous_claims)
                    ELSE insurance_premium.home_premium(q.insured_value,q.age_years,q.location_risk) END
                """).query(Integer.class).single()).isZero();
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM claim c JOIN policy p ON p.id = c.policy_id
                WHERE p.policy_number LIKE 'DEMO-V1-%'
                  AND (c.incident_on < p.coverage_start_on OR c.incident_on >= p.coverage_end_on
                       OR c.reported_on > DATE '2026-12-14'
                       OR (p.cancelled_on IS NOT NULL AND (c.reported_on >= p.cancelled_on OR c.status = 'OPEN')))
                """).query(Integer.class).single()).isZero();
    }

    @Test
    void exportsActualGeneratedPolicyRowsAndPremiumTotals() throws Exception {
        generator.seed(AS_OF);
        mvc.perform(get("/api/workspace/policies").param("q", "arc-2025-00001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.rows[0].POLICY_NUMBER").value("DEMO-V1-0001"))
                .andExpect(jsonPath("$.rows[0].DISPLAY_POLICY_NUMBER").value("ARC-2025-00001"));
        var xlsx = mvc.perform(get("/api/reports/operations.xlsx").param("from", "2025-12-01")
                        .param("to", "2026-11-30")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        double expected = jdbc.sql("""
                SELECT SUM(q.premium_amount) FROM quote q JOIN policy p ON p.quote_id = q.id
                WHERE p.policy_number LIKE 'DEMO-V1-%'
                """).query(java.math.BigDecimal.class).single().doubleValue();
        try (var workbook = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            var policies = workbook.getSheet("Poliçeler");
            assertThat(policies.getLastRowNum()).isEqualTo(500);
            for (int i = 1; i <= policies.getLastRowNum(); i++) {
                assertThat(policies.getRow(i).getCell(0).getStringCellValue()).matches("(ARC|KNT)-20(25|26)-00[0-5][0-9]{2}");
            }
            var totals = workbook.getSheet("Para birimi toplamları").getRow(1);
            assertThat(totals.getCell(0).getStringCellValue()).isEqualTo("TRY");
            assertThat(totals.getCell(2).getNumericCellValue()).isEqualTo(expected);
        }
        var pdf = mvc.perform(get("/api/reports/operations.pdf").param("from", "2025-12-01")
                        .param("to", "2025-12-31").param("product", "VEHICLE")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        try (var document = Loader.loadPDF(pdf)) {
            assertThat(new PDFTextStripper().getText(document))
                    .contains("ARC-2025-00001", "Para birimi toplamları", "TRY")
                    .doesNotContain("DEMO-V1-", "Konut");
        }
    }

    private long count(String table) {
        return jdbc.sql("SELECT COUNT(*) FROM " + table).query(Long.class).single();
    }
}
