package com.insuranceops.main.demo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

@Repository
@Profile("oracle")
class DemoDataRepository {
    private final JdbcClient jdbc;

    DemoDataRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<LocalDate> lockAndFindDataset(String key) {
        jdbc.sql("LOCK TABLE demo_dataset IN EXCLUSIVE MODE").update();
        return jdbc.sql("SELECT anchor_date FROM demo_dataset WHERE dataset_key = ?")
                .param(key).query(LocalDate.class).optional();
    }

    void recordDataset(String key, LocalDate anchor) {
        jdbc.sql("INSERT INTO demo_dataset (dataset_key, anchor_date) VALUES (?, ?)").params(key, anchor).update();
    }

    long customer(String name, String email, OffsetDateTime createdAt) {
        return insert("""
                INSERT INTO customer (full_name, email, created_at) VALUES (?, ?, ?)
                """, name, email, createdAt);
    }

    long vehicle(long customerId, String vin, String make, String model) {
        return insert("INSERT INTO vehicle (customer_id, vin, make, model) VALUES (?, ?, ?, ?)",
                customerId, vin, make, model);
    }

    long home(long customerId, String address, String city) {
        return insert("INSERT INTO home (customer_id, address_line, city) VALUES (?, ?, ?)", customerId, address, city);
    }

    long quote(Long vehicleId, Long homeId, BigDecimal premium, String status, OffsetDateTime createdAt,
               BigDecimal value, int age, Integer previousClaims, String risk) {
        return insert("""
                INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code, status, created_at,
                                   insured_value, age_years, previous_claims, location_risk)
                VALUES (?, ?, ?, 'TRY', ?, ?, ?, ?, ?, ?)
                """, vehicleId, homeId, premium, status, createdAt, value, age, previousClaims, risk);
    }

    long policy(long quoteId, String number, LocalDate start, LocalDate end, String status, OffsetDateTime issuedAt,
                LocalDate cancelledOn) {
        return insert("""
                INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on, status, issued_at, cancelled_on)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, quoteId, number, start, end, status, issuedAt, cancelledOn);
    }

    void payment(long policyId, BigDecimal amount, LocalDate dueOn, String status, OffsetDateTime paidAt) {
        jdbc.sql("INSERT INTO payment (policy_id, amount, due_on, status, paid_at) VALUES (?, ?, ?, ?, ?)")
                .params(policyId, amount, dueOn, status, paidAt).update();
    }

    void claim(long policyId, LocalDate incidentOn, LocalDate reportedOn, BigDecimal amount, String status) {
        jdbc.sql("""
                INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount, status, rejection_reason)
                VALUES (?, ?, ?, ?, ?, ?)
                """).params(policyId, incidentOn, reportedOn, amount, status,
                "REJECTED".equals(status) ? "Teminat kapsamı dışında" : null).update();
    }

    private long insert(String sql, Object... parameters) {
        var generated = new GeneratedKeyHolder();
        jdbc.sql(sql).params(parameters).update(generated, "ID");
        return generated.getKey().longValue();
    }
}
