package com.insuranceops.main.batch;

import java.time.LocalDate;

import com.insuranceops.main.operations.QuoteValidity;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@Profile("oracle")
class BatchOperationsRepository {
    static final int EXPIRATION_WINDOW_DAYS = 30;

    private final JdbcClient jdbc;

    BatchOperationsRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    int expirePolicies(LocalDate asOf) {
        return jdbc.sql("""
                UPDATE policy SET status = 'EXPIRED'
                WHERE status = 'ACTIVE' AND coverage_end_on < :tomorrow
                """).param("tomorrow", asOf.plusDays(1)).update();
    }

    int expireQuotes(LocalDate asOf) {
        return jdbc.sql("""
                UPDATE quote SET status = 'EXPIRED'
                WHERE status = 'OFFERED' AND created_at < :cutoff
                """).param("cutoff", QuoteValidity.cutoff(asOf)).update();
    }

    int recordUpcomingExpirations(LocalDate asOf) {
        jdbc.sql("LOCK TABLE policy_expiration_candidate IN EXCLUSIVE MODE").update();
        return jdbc.sql("""
                MERGE INTO policy_expiration_candidate candidate
                USING (
                    SELECT id, coverage_end_on FROM policy
                    WHERE status = 'ACTIVE' AND coverage_end_on >= :tomorrow AND coverage_end_on < :windowLimit
                ) upcoming
                ON (candidate.policy_id = upcoming.id AND candidate.coverage_end_on = upcoming.coverage_end_on)
                WHEN NOT MATCHED THEN INSERT (policy_id, coverage_end_on, first_detected_on)
                    VALUES (upcoming.id, upcoming.coverage_end_on, :asOf)
                """).param("asOf", asOf).param("tomorrow", asOf.plusDays(1))
                .param("windowLimit", asOf.plusDays(EXPIRATION_WINDOW_DAYS + 1)).update();
    }

    int markOverduePayments(LocalDate asOf) {
        return jdbc.sql("""
                UPDATE payment pay SET status = 'OVERDUE'
                WHERE pay.status = 'PENDING' AND pay.paid_at IS NULL AND pay.due_on < :asOf
                  AND EXISTS (
                      SELECT 1 FROM policy p WHERE p.id = pay.policy_id AND p.status IN ('ACTIVE', 'EXPIRED')
                  )
                """).param("asOf", asOf).update();
    }

    int rebuildMonthlySummary(LocalDate monthStart) {
        // Serialize replacements so two executions cannot leave overlapping summary rows.
        jdbc.sql("LOCK TABLE monthly_insurance_summary IN EXCLUSIVE MODE").update();
        jdbc.sql("DELETE FROM monthly_insurance_summary WHERE month_start = :fromDate")
                .param("fromDate", monthStart).update();
        int written = jdbc.sql("""
                INSERT INTO monthly_insurance_summary (
                    month_start, product_type, currency_code, policy_count, premium_total,
                    payment_due_count, payment_due_total, payment_paid_count, payment_paid_total,
                    claim_count, claim_total
                )
                WITH policy_info AS (
                    SELECT p.id, p.issued_at, q.premium_amount, q.currency_code,
                           CASE WHEN q.vehicle_id IS NOT NULL THEN 'VEHICLE' ELSE 'HOME' END AS product_type
                    FROM policy p JOIN quote q ON q.id = p.quote_id
                ), activity AS (
                    SELECT p.product_type, p.currency_code, 1 AS policies, p.premium_amount AS premiums,
                           0 AS due_count, 0 AS due_total, 0 AS paid_count, 0 AS paid_total,
                           0 AS claims, 0 AS claim_total
                    FROM policy_info p
                    WHERE p.issued_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                      AND p.issued_at < FROM_TZ(CAST(:toDate AS TIMESTAMP), 'UTC')
                    UNION ALL
                    SELECT p.product_type, p.currency_code, 0, 0, 1, pay.amount, 0, 0, 0, 0
                    FROM payment pay JOIN policy_info p ON p.id = pay.policy_id
                    WHERE pay.due_on >= :fromDate AND pay.due_on < :toDate
                    UNION ALL
                    SELECT p.product_type, p.currency_code, 0, 0, 0, 0, 1, pay.amount, 0, 0
                    FROM payment pay JOIN policy_info p ON p.id = pay.policy_id
                    WHERE pay.paid_at >= FROM_TZ(CAST(:fromDate AS TIMESTAMP), 'UTC')
                      AND pay.paid_at < FROM_TZ(CAST(:toDate AS TIMESTAMP), 'UTC')
                    UNION ALL
                    SELECT p.product_type, p.currency_code, 0, 0, 0, 0, 0, 0, 1, c.claimed_amount
                    FROM claim c JOIN policy_info p ON p.id = c.policy_id
                    WHERE c.reported_on >= :fromDate AND c.reported_on < :toDate
                )
                SELECT :fromDate, product_type, currency_code, SUM(policies), SUM(premiums),
                       SUM(due_count), SUM(due_total), SUM(paid_count), SUM(paid_total), SUM(claims), SUM(claim_total)
                FROM activity GROUP BY product_type, currency_code
                """).param("fromDate", monthStart).param("toDate", monthStart.plusMonths(1)).update();
        jdbc.sql("""
                MERGE INTO monthly_summary_refresh target
                USING (SELECT :monthStart AS month_start FROM dual) source
                ON (target.month_start = source.month_start)
                WHEN MATCHED THEN UPDATE SET refreshed_at = SYSTIMESTAMP
                WHEN NOT MATCHED THEN INSERT (month_start, refreshed_at) VALUES (source.month_start, SYSTIMESTAMP)
                """).param("monthStart", monthStart).update();
        return written;
    }
}
