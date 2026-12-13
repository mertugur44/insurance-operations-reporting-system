package com.insuranceops.main.reporting;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
@Profile("oracle")
class ReportRepository {
    private static final int SECTION_LIMIT = 10_000;
    private static final String FETCH_LIMIT = " FETCH FIRST " + (SECTION_LIMIT + 1) + " ROWS ONLY";
    private static final String POLICIES = """
            WITH policy_info AS (
                SELECT p.id, p.policy_number, p.status, p.issued_at, p.coverage_start_on, p.coverage_end_on,
                       q.premium_amount, q.currency_code,
                       CASE WHEN q.vehicle_id IS NOT NULL THEN 'VEHICLE' ELSE 'HOME' END AS product_type
                FROM policy p JOIN quote q ON q.id = p.quote_id
            )
            """;

    private final JdbcClient jdbc;

    ReportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Policy> policies(ReportFilter filter) {
        return find(POLICIES + """
                SELECT p.policy_number, p.product_type, p.status, p.issued_at, p.coverage_start_on, p.coverage_end_on,
                       p.currency_code, p.premium_amount
                FROM policy_info p
                WHERE p.issued_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                  AND p.issued_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')
                  AND (:product IS NULL OR p.product_type = :product)
                ORDER BY p.issued_at, p.id
                """, filter.from(), filter.until(), filter.product(), Policy.class);
    }

    List<Payment> payments(ReportFilter filter) {
        return find(POLICIES + """
                SELECT pay.id, p.policy_number, p.product_type, pay.status, pay.due_on, pay.paid_at,
                       p.currency_code, pay.amount
                FROM payment pay JOIN policy_info p ON p.id = pay.policy_id
                WHERE ((pay.due_on >= :fromDate AND pay.due_on < :untilDate)
                   OR (pay.paid_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                       AND pay.paid_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')))
                  AND (:product IS NULL OR p.product_type = :product)
                ORDER BY pay.due_on, pay.id
                """, filter.from(), filter.until(), filter.product(), Payment.class);
    }

    List<Claim> claims(ReportFilter filter) {
        return find(POLICIES + """
                SELECT c.id, p.policy_number, p.product_type, c.status, c.incident_on, c.reported_on,
                       p.currency_code, c.claimed_amount
                FROM claim c JOIN policy_info p ON p.id = c.policy_id
                WHERE c.reported_on >= :fromDate AND c.reported_on < :untilDate
                  AND (:product IS NULL OR p.product_type = :product)
                ORDER BY c.reported_on, c.id
                """, filter.from(), filter.until(), filter.product(), Claim.class);
    }

    List<MonthlySummary> months(ReportFilter filter) {
        var firstMonth = filter.from().withDayOfMonth(1);
        if (firstMonth.isBefore(filter.from())) {
            firstMonth = firstMonth.plusMonths(1);
        }
        var until = filter.until().withDayOfMonth(1);
        if (!firstMonth.isBefore(until)) {
            return List.of();
        }
        return find("""
                SELECT month_start, product_type, currency_code, policy_count, premium_total, payment_due_count,
                       payment_due_total, payment_paid_count, payment_paid_total, claim_count, claim_total
                FROM monthly_insurance_summary
                WHERE month_start >= :fromDate AND month_start < :untilDate
                  AND (:product IS NULL OR product_type = :product)
                ORDER BY month_start, product_type, currency_code
                """, firstMonth, until, filter.product(), MonthlySummary.class);
    }

    private <T> List<T> find(String sql, LocalDate from, LocalDate until, ReportFilter.Product product, Class<T> type) {
        var rows = jdbc.sql(sql + FETCH_LIMIT).param("fromDate", from).param("untilDate", until)
                .param("product", product == null ? null : product.name(), Types.VARCHAR).query(type).list();
        if (rows.size() > SECTION_LIMIT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A report section exceeds 10000 rows. Narrow the date range or filter by product.");
        }
        return rows;
    }

    record Policy(String policyNumber, String productType, String status, OffsetDateTime issuedAt,
                  LocalDate coverageStartOn, LocalDate coverageEndOn, String currencyCode, BigDecimal premiumAmount) {
    }

    record Payment(long id, String policyNumber, String productType, String status, LocalDate dueOn,
                   OffsetDateTime paidAt, String currencyCode, BigDecimal amount) {
    }

    record Claim(long id, String policyNumber, String productType, String status, LocalDate incidentOn,
                 LocalDate reportedOn, String currencyCode, BigDecimal claimedAmount) {
    }

    record MonthlySummary(LocalDate monthStart, String productType, String currencyCode, long policyCount,
                          BigDecimal premiumTotal, long paymentDueCount, BigDecimal paymentDueTotal,
                          long paymentPaidCount, BigDecimal paymentPaidTotal, long claimCount, BigDecimal claimTotal) {
    }
}
