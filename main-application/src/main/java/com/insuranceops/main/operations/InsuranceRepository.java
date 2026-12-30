package com.insuranceops.main.operations;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import static com.insuranceops.main.operations.InsuranceRecords.*;

@Repository
@Profile("oracle")
class InsuranceRepository {
    private static final String CUSTOMER = "SELECT id, legacy_customer_id, full_name, email FROM customer";
    private static final String POLICY = """
            SELECT id, quote_id, policy_number, coverage_start_on, coverage_end_on, status
            FROM policy WHERE id = :id
            """;

    private final JdbcClient jdbc;

    InsuranceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Customer> findCustomer(long id) {
        return jdbc.sql(CUSTOMER + " WHERE id = :id").param("id", id).query(Customer.class).optional();
    }

    Optional<Customer> findLegacyCustomer(long legacyId) {
        return jdbc.sql(CUSTOMER + " WHERE legacy_customer_id = :id")
                .param("id", legacyId).query(Customer.class).optional();
    }

    long insertCustomer(Long legacyId, String fullName, String email) {
        return insert(jdbc.sql("""
                INSERT INTO customer (legacy_customer_id, full_name, email) VALUES (:legacyId, :fullName, :email)
                """).param("legacyId", legacyId).param("fullName", fullName).param("email", email));
    }

    Optional<Vehicle> findVehicle(long id) {
        return jdbc.sql("SELECT id, customer_id, vin, make, model FROM vehicle WHERE id = :id")
                .param("id", id).query(Vehicle.class).optional();
    }

    long insertVehicle(long customerId, String vin, String make, String model) {
        return insert(jdbc.sql("""
                INSERT INTO vehicle (customer_id, vin, make, model) VALUES (:customerId, :vin, :make, :model)
                """).param("customerId", customerId).param("vin", vin).param("make", make).param("model", model));
    }

    Optional<Home> findHome(long id) {
        return jdbc.sql("SELECT id, customer_id, address_line, city, postal_code FROM home WHERE id = :id")
                .param("id", id).query(Home.class).optional();
    }

    long insertHome(long customerId, String addressLine, String city, String postalCode) {
        return insert(jdbc.sql("""
                INSERT INTO home (customer_id, address_line, city, postal_code)
                VALUES (:customerId, :addressLine, :city, :postalCode)
                """).param("customerId", customerId).param("addressLine", addressLine)
                .param("city", city).param("postalCode", postalCode));
    }

    Optional<Quote> findQuote(long id) {
        return jdbc.sql("""
                SELECT id, vehicle_id, home_id, premium_amount, currency_code, status,
                       insured_value, age_years, previous_claims, location_risk
                FROM quote WHERE id = :id
                """)
                .param("id", id).query(Quote.class).optional();
    }

    long insertQuote(Long vehicleId, Long homeId, BigDecimal premium, String currency, QuoteRating rating) {
        return insert(jdbc.sql("""
                INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code, status,
                                   insured_value, age_years, previous_claims, location_risk)
                VALUES (:vehicleId, :homeId, :premium, :currency, 'OFFERED',
                        :insuredValue, :ageYears, :previousClaims, :locationRisk)
                """).param("vehicleId", vehicleId).param("homeId", homeId)
                .param("premium", premium).param("currency", currency).param("insuredValue", rating.insuredValue())
                .param("ageYears", rating.ageYears()).param("previousClaims", rating.previousClaims())
                .param("locationRisk", rating.locationRisk() == null ? null : rating.locationRisk().name()));
    }

    boolean overlapsAfterLockingAsset(Quote quote, LocalDate start, LocalDate end) {
        boolean vehicle = quote.vehicleId() != null;
        String table = vehicle ? "vehicle" : "home";
        String column = vehicle ? "vehicle_id" : "home_id";
        long asset = vehicle ? quote.vehicleId() : quote.homeId();
        jdbc.sql("SELECT id FROM " + table + " WHERE id = :asset FOR UPDATE")
                .param("asset", asset).query(Long.class).single();
        return jdbc.sql("""
                SELECT COUNT(*) FROM policy p JOIN quote q ON q.id = p.quote_id
                WHERE q.%s = :asset AND p.status = 'ACTIVE'
                  AND p.coverage_start_on < :endOn AND p.coverage_end_on > :startOn
                """.formatted(column)).param("asset", asset).param("startOn", start)
                .param("endOn", end).query(Long.class).single() > 0;
    }

    boolean acceptOfferedQuote(long id) {
        return jdbc.sql("""
                UPDATE quote SET status = 'ACCEPTED'
                WHERE id = :id AND status = 'OFFERED' AND created_at >= :cutoff
                """).param("id", id).param("cutoff", QuoteValidity.todayCutoff()).update() == 1;
    }

    Optional<Policy> findPolicy(long id) {
        return jdbc.sql(POLICY).param("id", id).query(Policy.class).optional();
    }

    Optional<Policy> lockPolicy(long id) {
        return jdbc.sql(POLICY + "FOR UPDATE").param("id", id).query(Policy.class).optional();
    }

    long insertPolicy(long quoteId, String number, LocalDate start, LocalDate end) {
        return insert(jdbc.sql("""
                INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on)
                VALUES (:quoteId, :number, :startOn, :endOn)
                """).param("quoteId", quoteId).param("number", number).param("startOn", start).param("endOn", end));
    }

    boolean cancelActivePolicy(long id) {
        return jdbc.sql("""
                UPDATE policy SET status = 'CANCELLED', cancelled_on = TRUNC(SYS_EXTRACT_UTC(SYSTIMESTAMP))
                WHERE id = :id AND status = 'ACTIVE'
                """)
                .param("id", id).update() == 1;
    }

    Optional<Payment> findPayment(long id) {
        return jdbc.sql("SELECT id, policy_id, amount, due_on, status, paid_at FROM payment WHERE id = :id")
                .param("id", id).query(Payment.class).optional();
    }

    BigDecimal totalScheduledPayments(long policyId) {
        return jdbc.sql("SELECT COALESCE(SUM(amount), 0) FROM payment WHERE policy_id = :id")
                .param("id", policyId).query(BigDecimal.class).single();
    }

    long insertPayment(long policyId, BigDecimal amount, LocalDate dueOn) {
        return insert(jdbc.sql("INSERT INTO payment (policy_id, amount, due_on) VALUES (:policyId, :amount, :dueOn)")
                .param("policyId", policyId).param("amount", amount).param("dueOn", dueOn));
    }

    boolean payUnpaidPayment(long id) {
        return jdbc.sql("""
                UPDATE payment SET status = 'PAID', paid_at = SYSTIMESTAMP
                WHERE id = :id AND status IN ('PENDING', 'OVERDUE')
                """).param("id", id).update() == 1;
    }

    Optional<Claim> findClaim(long id) {
        return jdbc.sql("""
                SELECT id, policy_id, incident_on, reported_on, claimed_amount, status, rejection_reason
                FROM claim WHERE id = :id
                """).param("id", id).query(Claim.class).optional();
    }

    long insertClaim(long policyId, LocalDate incidentOn, LocalDate reportedOn, BigDecimal amount) {
        return insert(jdbc.sql("""
                INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount)
                VALUES (:policyId, :incidentOn, :reportedOn, :amount)
                """).param("policyId", policyId).param("incidentOn", incidentOn).param("reportedOn", reportedOn)
                .param("amount", amount));
    }

    BigDecimal totalNonRejectedClaims(long policyId) {
        return jdbc.sql("""
                SELECT COALESCE(SUM(claimed_amount), 0) FROM claim
                WHERE policy_id = :id AND status <> 'REJECTED'
                """).param("id", policyId).query(BigDecimal.class).single();
    }

    boolean decideOpenClaim(long id, ClaimStatus status, String reason) {
        return jdbc.sql("""
                UPDATE claim SET status = :status, rejection_reason = :reason
                WHERE id = :id AND status = 'OPEN'
                """).param("id", id).param("status", status.name()).param("reason", reason).update() == 1;
    }

    private long insert(JdbcClient.StatementSpec statement) {
        var key = new GeneratedKeyHolder();
        statement.update(key, "ID");
        return key.getKey().longValue();
    }
}
