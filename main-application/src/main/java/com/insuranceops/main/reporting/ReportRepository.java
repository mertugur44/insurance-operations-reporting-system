package com.insuranceops.main.reporting;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.insuranceops.main.analysis.AnalysisMetrics.Tool;
import com.insuranceops.main.operations.OperationReference;
import com.insuranceops.main.operations.PolicyDisplayNumber;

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
                SELECT p.id, %s AS policy_number, c.full_name AS customer_name,
                       p.status, p.issued_at, p.coverage_start_on, p.coverage_end_on,
                       q.premium_amount, q.currency_code,
                       CASE WHEN q.vehicle_id IS NOT NULL THEN 'VEHICLE' ELSE 'HOME' END AS product_type
                FROM policy p JOIN quote q ON q.id = p.quote_id
                LEFT JOIN vehicle v ON v.id = q.vehicle_id
                LEFT JOIN home h ON h.id = q.home_id
                JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
            )
            """.formatted(PolicyDisplayNumber.SQL);
    private static final String SELECTED_POLICIES = """
            WITH policy_scope AS (
                SELECT p.id, p.status, p.issued_at, p.coverage_start_on, p.coverage_end_on,
                       q.premium_amount, q.currency_code,
                       CASE WHEN q.vehicle_id IS NOT NULL THEN 'VEHICLE' ELSE 'HOME' END AS product_type
                FROM policy p JOIN quote q ON q.id = p.quote_id
            ), selected_policies AS (
                SELECT * FROM policy_scope WHERE (:product IS NULL OR product_type = :product)
            )
            """;

    private final JdbcClient jdbc;

    ReportRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<CurrencyTotals> totals(ReportFilter filter) {
        return find(SELECTED_POLICIES + """
                , activity AS (
                    SELECT currency_code, COUNT(*) AS policy_count, SUM(premium_amount) AS premium_total,
                           0 AS due_total, 0 AS received_total, 0 AS claim_count, 0 AS claimed_total
                    FROM selected_policies
                    WHERE issued_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                      AND issued_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')
                    GROUP BY currency_code
                    UNION ALL
                    SELECT p.currency_code, 0, 0, SUM(pay.amount), 0, 0, 0
                    FROM payment pay JOIN selected_policies p ON p.id = pay.policy_id
                    WHERE pay.due_on >= :fromDate AND pay.due_on < :untilDate
                    GROUP BY p.currency_code
                    UNION ALL
                    SELECT p.currency_code, 0, 0, 0, SUM(pay.amount), 0, 0
                    FROM payment pay JOIN selected_policies p ON p.id = pay.policy_id
                    WHERE pay.paid_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                      AND pay.paid_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')
                    GROUP BY p.currency_code
                    UNION ALL
                    SELECT p.currency_code, 0, 0, 0, 0, COUNT(*), SUM(cl.claimed_amount)
                    FROM claim cl JOIN selected_policies p ON p.id = cl.policy_id
                    WHERE cl.reported_on >= :fromDate AND cl.reported_on < :untilDate
                    GROUP BY p.currency_code
                )
                SELECT currency_code, SUM(policy_count) AS policy_count, SUM(premium_total) AS premium_total,
                       SUM(due_total) AS due_total, SUM(received_total) AS received_total,
                       SUM(claim_count) AS claim_count, SUM(claimed_total) AS claimed_total
                FROM activity GROUP BY currency_code ORDER BY currency_code
                """, filter.from(), filter.until(), filter.product(), CurrencyTotals.class);
    }

    List<Policy> policies(ReportFilter filter) {
        return find(POLICIES + """
                SELECT p.policy_number, p.customer_name, p.product_type, p.status, p.issued_at, p.coverage_start_on, p.coverage_end_on,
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
                SELECT %s AS reference_number, p.policy_number, p.customer_name, p.product_type, pay.status, pay.due_on, pay.paid_at,
                       p.currency_code, pay.amount
                FROM payment pay JOIN policy_info p ON p.id = pay.policy_id
                WHERE ((pay.due_on >= :fromDate AND pay.due_on < :untilDate)
                   OR (pay.paid_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                       AND pay.paid_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')))
                  AND (:product IS NULL OR p.product_type = :product)
                ORDER BY pay.due_on, pay.id
                """.formatted(OperationReference.PAYMENT), filter.from(), filter.until(), filter.product(), Payment.class);
    }

    List<Claim> claims(ReportFilter filter) {
        return find(POLICIES + """
                SELECT %s AS reference_number, p.policy_number, p.customer_name,
                       p.product_type, cl.status, cl.incident_on, cl.reported_on,
                       p.currency_code, cl.claimed_amount
                FROM claim cl JOIN policy_info p ON p.id = cl.policy_id
                WHERE cl.reported_on >= :fromDate AND cl.reported_on < :untilDate
                  AND (:product IS NULL OR p.product_type = :product)
                ORDER BY cl.reported_on, cl.id
                """.formatted(OperationReference.CLAIM), filter.from(), filter.until(), filter.product(), Claim.class);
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
                SELECT s.month_start, product_type, currency_code, policy_count, premium_total, payment_due_count,
                       payment_due_total, payment_paid_count, payment_paid_total, claim_count, claim_total, r.refreshed_at
                FROM monthly_insurance_summary s LEFT JOIN monthly_summary_refresh r ON r.month_start = s.month_start
                WHERE s.month_start >= :fromDate AND s.month_start < :untilDate
                  AND (:product IS NULL OR product_type = :product)
                ORDER BY s.month_start, product_type, currency_code
                """, firstMonth, until, filter.product(), MonthlySummary.class);
    }

    List<Aggregate> analysis(Tool tool, ReportFilter filter, LocalDate asOf) {
        String query = switch (tool) {
            case PORTFOLIO -> """
                    SELECT * FROM (
                        SELECT p.product_type, p.currency_code, COUNT(*) AS policy_count,
                               SUM(p.premium_amount) AS premium_total,
                               SUM(CASE WHEN p.status = 'ACTIVE' AND p.coverage_start_on <= :asOf
                                        AND p.coverage_end_on > :asOf THEN 1 ELSE 0 END) AS active_count
                        FROM selected_policies p
                        WHERE p.issued_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                          AND p.issued_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')
                        GROUP BY p.product_type, p.currency_code
                    ) UNPIVOT (total FOR metric IN (policy_count AS 'POLICIES', premium_total AS 'PREMIUM',
                                                     active_count AS 'IN_FORCE'))
                    """;
            case PAYMENTS -> """
                    SELECT * FROM (
                        SELECT p.product_type, p.currency_code,
                               SUM(CASE WHEN due_in_scope = 1 THEN 1 ELSE 0 END) AS due_count,
                               SUM(CASE WHEN due_in_scope = 1 THEN amount ELSE 0 END) AS due_total,
                               SUM(CASE WHEN paid_in_scope = 1 THEN 1 ELSE 0 END) AS paid_count,
                               SUM(CASE WHEN paid_in_scope = 1 THEN amount ELSE 0 END) AS paid_total,
                               SUM(CASE WHEN overdue_in_scope = 1 AND p.status <> 'CANCELLED' THEN 1 ELSE 0 END) AS overdue_count,
                               SUM(CASE WHEN overdue_in_scope = 1 AND p.status <> 'CANCELLED' THEN amount ELSE 0 END) AS overdue_total
                        FROM selected_policies p JOIN (
                            SELECT pay.policy_id, pay.amount,
                                   CASE WHEN pay.due_on >= :fromDate AND pay.due_on < :untilDate
                                        THEN 1 ELSE 0 END AS due_in_scope,
                                   CASE WHEN pay.paid_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                                         AND pay.paid_at < FROM_TZ(CAST(:untilDate AS TIMESTAMP), 'UTC')
                                        THEN 1 ELSE 0 END AS paid_in_scope,
                                   CASE WHEN pay.due_on >= :fromDate AND pay.due_on < :untilDate AND pay.due_on < :asOf
                                         AND pay.status IN ('PENDING', 'OVERDUE') AND pay.paid_at IS NULL
                                        THEN 1 ELSE 0 END AS overdue_in_scope
                            FROM payment pay
                        ) pay ON pay.policy_id = p.id
                        WHERE (due_in_scope = 1 OR paid_in_scope = 1)
                        GROUP BY p.product_type, p.currency_code
                    ) UNPIVOT (total FOR metric IN (due_count AS 'DUE_COUNT', due_total AS 'DUE',
                                                     paid_count AS 'PAID_COUNT', paid_total AS 'PAID',
                                                     overdue_count AS 'OVERDUE_COUNT', overdue_total AS 'OVERDUE'))
                    """;
            case CLAIMS -> """
                    SELECT * FROM (
                        SELECT p.product_type, p.currency_code, COUNT(*) AS claim_count,
                               SUM(c.claimed_amount) AS claimed_total,
                               SUM(CASE WHEN c.status = 'OPEN' THEN 1 ELSE 0 END) AS open_count
                        FROM selected_policies p JOIN claim c ON c.policy_id = p.id
                        WHERE c.reported_on >= :fromDate AND c.reported_on < :untilDate
                        GROUP BY p.product_type, p.currency_code
                    ) UNPIVOT (total FOR metric IN (claim_count AS 'CLAIMS', claimed_total AS 'CLAIMED',
                                                     open_count AS 'OPEN_CLAIMS'))
                    """;
            case RENEWALS -> """
                    SELECT product_type, currency_code, 'RENEWALS' AS metric, COUNT(*) AS total
                    FROM selected_policies
                    WHERE status = 'ACTIVE' AND coverage_end_on > :asOf
                      AND coverage_end_on >= :fromDate AND coverage_end_on < :untilDate
                    GROUP BY product_type, currency_code
                    """;
            case MONTHLY -> throw new IllegalArgumentException("Use the stored monthly snapshots");
        };
        return find(SELECTED_POLICIES + query + " ORDER BY product_type, currency_code, metric",
                filter.from(), filter.until(), filter.product(), Aggregate.class, asOf);
    }

    private <T> List<T> find(String sql, LocalDate from, LocalDate until, ReportFilter.Product product, Class<T> type) {
        return find(sql, from, until, product, type, null);
    }

    private <T> List<T> find(String sql, LocalDate from, LocalDate until, ReportFilter.Product product, Class<T> type,
                             LocalDate asOf) {
        var query = jdbc.sql(sql + FETCH_LIMIT).param("fromDate", from).param("untilDate", until)
                .param("product", product == null ? null : product.name(), Types.VARCHAR);
        if (asOf != null) {
            query.param("asOf", asOf);
        }
        var rows = query.query(type).list();
        if (rows.size() > SECTION_LIMIT) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "A report section exceeds 10000 rows. Narrow the date range or filter by product.");
        }
        return rows;
    }

    record Aggregate(String productType, String currencyCode, String metric, BigDecimal total) {}

    record CurrencyTotals(String currencyCode, long policyCount, BigDecimal premiumTotal, BigDecimal dueTotal,
                          BigDecimal receivedTotal, long claimCount, BigDecimal claimedTotal) {}

    record Policy(String policyNumber, String customerName, String productType, String status, OffsetDateTime issuedAt,
                  LocalDate coverageStartOn, LocalDate coverageEndOn, String currencyCode, BigDecimal premiumAmount) {
    }

    record Payment(String referenceNumber, String policyNumber, String customerName, String productType, String status, LocalDate dueOn,
                   OffsetDateTime paidAt, String currencyCode, BigDecimal amount) {
    }

    record Claim(String referenceNumber, String policyNumber, String customerName, String productType, String status, LocalDate incidentOn,
                 LocalDate reportedOn, String currencyCode, BigDecimal claimedAmount) {
    }

    record MonthlySummary(LocalDate monthStart, String productType, String currencyCode, long policyCount,
                          BigDecimal premiumTotal, long paymentDueCount, BigDecimal paymentDueTotal,
                          long paymentPaidCount, BigDecimal paymentPaidTotal, long claimCount, BigDecimal claimTotal,
                          OffsetDateTime refreshedAt) {
    }
}
