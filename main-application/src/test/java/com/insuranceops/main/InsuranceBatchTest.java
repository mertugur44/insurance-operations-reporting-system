package com.insuranceops.main;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("oracle")
@EnabledIfSystemProperty(named = "batch.tests", matches = "true")
class InsuranceBatchTest {
    private static final LocalDate DAY = LocalDate.of(2001, 4, 1);
    private static final LocalDate MONTH = LocalDate.of(2002, 2, 1);

    @Autowired private ApplicationContext context;
    @Autowired private JobOperator operator;
    @Autowired private JdbcClient jdbc;

    private long customer;
    private long vehicle;
    private long home;

    @BeforeEach
    void seedAssets() {
        customer = insert("INSERT INTO customer (full_name) VALUES ('Batch Test Customer')");
        vehicle = insert("INSERT INTO vehicle (customer_id, vin, make, model) VALUES (?, ?, 'Sample', 'Car')",
                customer, UUID.randomUUID().toString().replace("-", "").substring(0, 17));
        home = insert("INSERT INTO home (customer_id, address_line, city) VALUES (?, '1 Sample Street', 'Sample City')",
                customer);
    }

    @AfterEach
    void deleteFixtures() {
        String quotes = "SELECT id FROM quote WHERE vehicle_id = ? OR home_id = ?";
        String policies = "SELECT id FROM policy WHERE quote_id IN (" + quotes + ")";
        update("DELETE FROM claim WHERE policy_id IN (" + policies + ")", vehicle, home);
        update("DELETE FROM payment WHERE policy_id IN (" + policies + ")", vehicle, home);
        update("DELETE FROM policy WHERE quote_id IN (" + quotes + ")", vehicle, home);
        update("DELETE FROM quote WHERE id IN (" + quotes + ")", vehicle, home);
        update("DELETE FROM vehicle WHERE id = ?", vehicle);
        update("DELETE FROM home WHERE id = ?", home);
        update("DELETE FROM customer WHERE id = ?", customer);
    }

    @Test
    void expiresPoliciesAndRecordsUpcomingCandidatesOnce() throws Exception {
        long expired = policy(false, "TRY", DAY, "ACTIVE");
        long upcoming = policy(false, "TRY", DAY.plusDays(30), "ACTIVE");
        long outside = policy(false, "TRY", DAY.plusDays(31), "ACTIVE");
        long cancelled = policy(false, "TRY", DAY.minusDays(1), "CANCELLED");
        update("UPDATE policy SET coverage_end_on = coverage_end_on + 0.5 WHERE id IN (?, ?)", expired, upcoming);

        assertThat(run("policy-expiration", DAY).getStepExecutions()).hasSize(3);
        assertThat(status("policy", expired)).isEqualTo("EXPIRED");
        assertThat(status("policy", upcoming)).isEqualTo("ACTIVE");
        assertThat(status("policy", outside)).isEqualTo("ACTIVE");
        assertThat(status("policy", cancelled)).isEqualTo("CANCELLED");
        run("policy-expiration", DAY.plusDays(1));
        assertThat(jdbc.sql("""
                SELECT policy_id FROM policy_expiration_candidate WHERE policy_id IN (?, ?, ?, ?) ORDER BY policy_id
                """).params(expired, upcoming, outside, cancelled).query(Long.class).list())
                .containsExactly(upcoming, outside);
        assertThat(jdbc.sql("SELECT first_detected_on FROM policy_expiration_candidate WHERE policy_id = ?")
                .param(upcoming).query(LocalDate.class).single()).isEqualTo(DAY);
    }

    @Test
    void expiresOnlyOffersOlderThan45IstanbulCalendarDays() throws Exception {
        long expired = offer("2001-02-14 21:59:59 +00:00", "OFFERED");
        long valid = offer("2001-02-14 22:00:00 +00:00", "OFFERED");
        long draft = offer("2001-02-01 00:00:00 +00:00", "DRAFT");
        long accepted = offer("2001-02-01 00:00:00 +00:00", "ACCEPTED");
        run("policy-expiration", DAY);
        assertThat(status("quote", expired)).isEqualTo("EXPIRED");
        assertThat(status("quote", valid)).isEqualTo("OFFERED");
        assertThat(status("quote", draft)).isEqualTo("DRAFT");
        assertThat(status("quote", accepted)).isEqualTo("ACCEPTED");
        run("policy-expiration", DAY.plusDays(1));
        assertThat(status("quote", valid)).isEqualTo("EXPIRED");
    }

    private long offer(String created, String status) {
        return insert("""
                INSERT INTO quote (vehicle_id, premium_amount, currency_code, status, created_at)
                VALUES (?, 100, 'TRY', ?, TO_TIMESTAMP_TZ(?, 'YYYY-MM-DD HH24:MI:SS TZH:TZM'))
                """, vehicle, status, created);
    }

    @Test
    void marksOnlyEligibleUnpaidPaymentsOverdueAndCanRerun() throws Exception {
        long active = policy(false, "TRY", DAY.plusDays(90), "ACTIVE");
        long cancelled = policy(false, "TRY", DAY.plusDays(90), "CANCELLED");
        long late = payment(active, DAY.minusDays(1));
        long dueToday = payment(active, DAY);
        long paid = payment(active, DAY.minusDays(1));
        long cancelledPayment = payment(cancelled, DAY.minusDays(1));
        update("UPDATE payment SET status = 'PAID', paid_at = SYSTIMESTAMP WHERE id = ?", paid);

        run("overdue-payments", DAY);
        assertThat(run("overdue-payments", DAY).getStepExecutions()).allSatisfy(
                step -> assertThat(step.getWriteCount()).isZero());
        assertThat(status("payment", late)).isEqualTo("OVERDUE");
        assertThat(status("payment", dueToday)).isEqualTo("PENDING");
        assertThat(status("payment", paid)).isEqualTo("PAID");
        assertThat(status("payment", cancelledPayment)).isEqualTo("PENDING");
    }

    @Test
    void rebuildsMonthlyTotalsByProductAndCurrencyWithoutDoubleCounting() throws Exception {
        long car = policy(false, "TRY", MONTH.plusYears(1), "ACTIVE");
        long house = policy(true, "USD", MONTH.plusYears(1), "ACTIVE");
        update("""
                UPDATE policy SET issued_at = TIMESTAMP '2002-02-01 00:00:00 +00:00' WHERE id IN (?, ?)
                """, car, house);
        long paid = payment(car, MONTH);
        payment(car, MONTH.plusDays(2));
        update("""
                UPDATE payment SET status = 'PAID', paid_at = TIMESTAMP '2002-03-01 02:00:00 +03:00'
                WHERE id = ?
                """, paid);
        insert("INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount) VALUES (?, ?, ?, 25)",
                car, MONTH, MONTH);
        insert("INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount) VALUES (?, ?, ?, 25)",
                car, MONTH, MONTH.plusDays(2));
        payment(house, MONTH.plusMonths(1));

        run("monthly-summary", MONTH);
        try {
            assertThat(jdbc.sql("SELECT refreshed_at FROM monthly_summary_refresh WHERE month_start = ?")
                    .param(MONTH).query(java.time.OffsetDateTime.class).single()).isNotNull();
            update("UPDATE monthly_summary_refresh SET refreshed_at = TIMESTAMP '2002-03-01 00:00:00 +00:00' WHERE month_start = ?",
                    MONTH);
            update("UPDATE payment SET amount = 40 WHERE id = ?", paid);
            run("monthly-summary", MONTH);
            assertThat(jdbc.sql("SELECT refreshed_at FROM monthly_summary_refresh WHERE month_start = ?")
                    .param(MONTH).query(java.time.OffsetDateTime.class).single().toInstant())
                    .isAfter(java.time.Instant.parse("2002-03-01T00:00:00Z"));
            assertThat(jdbc.sql("""
                    SELECT product_type || ':' || currency_code FROM monthly_insurance_summary
                    WHERE month_start = ? ORDER BY product_type
                    """).param(MONTH).query(String.class).list()).containsExactly("HOME:USD", "VEHICLE:TRY");
            var totals = jdbc.sql("""
                    SELECT policy_count, premium_total, payment_due_count, payment_due_total,
                           payment_paid_count, payment_paid_total, claim_count, claim_total
                    FROM monthly_insurance_summary WHERE month_start = ? AND product_type = 'VEHICLE'
                    """).param(MONTH).query((row, index) -> java.util.List.of(
                    row.getLong("policy_count"), row.getBigDecimal("premium_total"),
                    row.getLong("payment_due_count"), row.getBigDecimal("payment_due_total"),
                    row.getLong("payment_paid_count"), row.getBigDecimal("payment_paid_total"),
                    row.getLong("claim_count"), row.getBigDecimal("claim_total"))).single();
            assertThat(totals).containsExactly(1L, new BigDecimal("100"), 2L, new BigDecimal("70"),
                    1L, new BigDecimal("40"), 2L, new BigDecimal("50"));
        } finally {
            update("DELETE FROM monthly_insurance_summary WHERE month_start = ?", MONTH);
            update("DELETE FROM monthly_summary_refresh WHERE month_start = ?", MONTH);
        }
    }

    private JobExecution run(String name, LocalDate date) throws Exception {
        var parameters = new JobParametersBuilder().addLocalDate("period", date)
                .addString("runId", UUID.randomUUID().toString()).toJobParameters();
        var execution = operator.start(context.getBean(name, Job.class), parameters);
        assertThat(execution.getStatus()).withFailMessage("%s", execution.getAllFailureExceptions())
                .isEqualTo(BatchStatus.COMPLETED);
        assertThat(jdbc.sql("SELECT status FROM batch_job_execution WHERE job_execution_id = ?")
                .param(execution.getId()).query(String.class).single()).isEqualTo("COMPLETED");
        return execution;
    }

    private long policy(boolean homePolicy, String currency, LocalDate end, String status) {
        long quote = insert("""
                INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code, status)
                VALUES (?, ?, 100, ?, 'ACCEPTED')
                """, homePolicy ? null : vehicle, homePolicy ? home : null, currency);
        return insert("""
                INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on, status)
                VALUES (?, ?, ?, ?, ?)
                """, quote, UUID.randomUUID().toString(), end.minusYears(1), end, status);
    }

    private long payment(long policy, LocalDate due) {
        return insert("INSERT INTO payment (policy_id, amount, due_on) VALUES (?, 30, ?)", policy, due);
    }

    private String status(String table, long id) {
        return jdbc.sql("SELECT status FROM " + table + " WHERE id = ?").param(id).query(String.class).single();
    }

    private long insert(String sql, Object... parameters) {
        var key = new GeneratedKeyHolder();
        jdbc.sql(sql).params(parameters).update(key, "ID");
        return key.getKey().longValue();
    }

    private void update(String sql, Object... parameters) {
        jdbc.sql(sql).params(parameters).update();
    }
}
