package com.insuranceops.main.workspace;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@Profile("oracle")
class WorkspaceRepository {
    private final JdbcClient jdbc;

    WorkspaceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static LocalDate today() {
        return LocalDate.now(ZoneId.of("Europe/Istanbul"));
    }

    @Transactional(readOnly = true, isolation = Isolation.SERIALIZABLE)
    Page list(WorkspaceTable table, String search, String product, String status, String sort,
              boolean descending, int page, int size) {
        var sql = new StringBuilder(" FROM (").append(table.source).append(") records WHERE 1=1");
        var parameters = new HashMap<String, Object>();
        if (!search.isBlank()) {
            sql.append(" AND INSTR(LOWER(TO_CHAR(id) || ' ' || ").append(table.search)
                    .append("), LOWER(:search)) > 0");
            parameters.put("search", search.strip());
        }
        if (!product.isEmpty()) {
            sql.append(" AND product = :product");
            parameters.put("product", product);
        }
        if (status.equals("EXPIRING")) {
            var today = today();
            sql.append(" AND status = 'ACTIVE' AND coverage_end_on > :today AND coverage_end_on <= :limitDate");
            parameters.put("today", today.toString());
            parameters.put("limitDate", today.plusDays(30).toString());
        } else if (status.equals("COLLECTIBLE")) {
            sql.append(" AND status = 'OVERDUE' AND policy_status <> 'CANCELLED'");
        } else if (!status.isEmpty()) {
            sql.append(" AND status = :status");
            parameters.put("status", status);
        }
        long total = jdbc.sql("SELECT COUNT(*)" + sql).params(parameters).query(Long.class).single();
        parameters.put("offset", (long) page * size);
        parameters.put("size", size);
        String order = descending ? " DESC NULLS LAST" : " ASC NULLS LAST";
        String displaySort = sort.equals("policy_number") ? "display_policy_number" : sort;
        var rows = jdbc.sql("SELECT records.*" + sql + " ORDER BY " + displaySort + order
                        + (sort.equals("id") ? "" : ", id ASC") + " OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY")
                .params(parameters).query().listOfRows();
        return new Page(rows, page, size, total);
    }

    @Transactional(readOnly = true, isolation = Isolation.SERIALIZABLE)
    Dashboard dashboard() {
        var today = today();
        var end = YearMonth.from(today).atDay(1);
        var start = end.minusMonths(12);
        var totals = jdbc.sql("""
                SELECT
                    (SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE'
                        AND coverage_start_on < :tomorrow AND coverage_end_on >= :tomorrow) AS in_force,
                    (SELECT COUNT(*) FROM policy WHERE status = 'ACTIVE'
                        AND coverage_end_on >= :tomorrow AND coverage_end_on < :expiry_limit) AS expiring,
                    (SELECT COUNT(*) FROM payment pay JOIN policy p ON p.id = pay.policy_id
                        WHERE pay.status = 'OVERDUE' AND p.status <> 'CANCELLED') AS overdue,
                    (SELECT COUNT(*) FROM claim WHERE status = 'OPEN') AS open_claims
                FROM dual
                """).param("tomorrow", today.plusDays(1)).param("expiry_limit", today.plusDays(31)).query().singleRow();
        var issues = jdbc.sql("""
                SELECT TO_CHAR(p.issued_at AT TIME ZONE 'UTC', 'YYYY-MM') AS month_key,
                       CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END AS product,
                       COUNT(*) AS policy_count
                FROM policy p JOIN quote q ON q.id = p.quote_id
                WHERE p.issued_at >= FROM_TZ(CAST(:startDate AS TIMESTAMP), 'UTC')
                  AND p.issued_at < FROM_TZ(CAST(:endDate AS TIMESTAMP), 'UTC')
                GROUP BY TO_CHAR(p.issued_at AT TIME ZONE 'UTC', 'YYYY-MM'),
                         CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END
                ORDER BY month_key, product
                """).param("startDate", start).param("endDate", end).query().listOfRows();
        var premiums = jdbc.sql("""
                SELECT q.currency_code, SUM(q.premium_amount) AS amount
                FROM policy p JOIN quote q ON q.id = p.quote_id
                WHERE p.issued_at >= FROM_TZ(CAST(:startDate AS TIMESTAMP), 'UTC')
                  AND p.issued_at < FROM_TZ(CAST(:endDate AS TIMESTAMP), 'UTC')
                GROUP BY q.currency_code ORDER BY q.currency_code
                """).param("startDate", start).param("endDate", end).query().listOfRows();
        var recent = jdbc.sql(WorkspaceTable.POLICIES.source + " ORDER BY p.issued_at DESC, p.id DESC FETCH FIRST 6 ROWS ONLY")
                .query().listOfRows();
        return new Dashboard(totals, issues, premiums, recent, start, end.minusDays(1), today);
    }

    List<Map<String, Object>> summaries(LocalDate start, LocalDate end, String product) {
        String filter = product.isEmpty() ? "" : " AND product_type = :product";
        var query = jdbc.sql("""
                SELECT TO_CHAR(s.month_start, 'YYYY-MM') AS month_key, product_type, currency_code, policy_count,
                       premium_total, payment_due_total, payment_paid_total, claim_count, claim_total,
                       TO_CHAR(r.refreshed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SSTZH:TZM') AS refreshed_at
                FROM monthly_insurance_summary s LEFT JOIN monthly_summary_refresh r ON r.month_start = s.month_start
                WHERE s.month_start >= :startDate AND s.month_start < :endDate
                """ + filter + " ORDER BY s.month_start DESC, product_type, currency_code")
                .param("startDate", start).param("endDate", end);
        if (!product.isEmpty()) {
            query.param("product", product);
        }
        return query.query().listOfRows();
    }

    record Page(List<Map<String, Object>> rows, int page, int size, long total) {}

    record Dashboard(Map<String, Object> totals, List<Map<String, Object>> issues,
                     List<Map<String, Object>> premiums, List<Map<String, Object>> recent,
                     LocalDate from, LocalDate to, LocalDate today) {}
}
