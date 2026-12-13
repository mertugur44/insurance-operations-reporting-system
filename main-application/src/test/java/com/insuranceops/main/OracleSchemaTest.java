package com.insuranceops.main;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("oracle")
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class OracleSchemaTest {
    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Flyway flyway;

    @Test
    void createsAllDomainTablesAndDoesNotReapplyTheMigration() {
        assertThat(jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV', 'SESSION_USER') FROM dual", String.class))
                .isEqualTo("INSURANCE");
        assertThat(jdbc.queryForList("SELECT table_name FROM user_tables", String.class))
                .contains("CUSTOMER", "VEHICLE", "HOME", "QUOTE", "POLICY", "PAYMENT", "CLAIM");
        assertThat(flyway.info().applied()).isNotEmpty();
        assertThat(flyway.migrate().migrationsExecuted).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @Transactional
    void linksEachTypeOfInsuredAssetToAPolicyPaymentAndClaim(boolean vehicleQuote) {
        long customer = insert("INSERT INTO customer (full_name) VALUES (?)", "Test Customer");
        long vehicle = insert("""
                INSERT INTO vehicle (customer_id, vin, make, model) VALUES (?, ?, 'Sample', 'Car')
                """, customer, UUID.randomUUID().toString().replace("-", "").substring(0, 17));
        long home = insert("""
                INSERT INTO home (customer_id, address_line, city) VALUES (?, '1 Sample Street', 'Sample City')
                """, customer);
        long quote = insert("""
                INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code, status)
                VALUES (?, ?, 1200.00, 'TRY', 'ACCEPTED')
                """, vehicleQuote ? vehicle : null, vehicleQuote ? null : home);
        long policy = insert("""
                INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on)
                VALUES (?, ?, DATE '2026-01-01', DATE '2027-01-01')
                """, quote, UUID.randomUUID().toString());
        insert("""
                INSERT INTO payment (policy_id, amount, due_on) VALUES (?, 1200.00, DATE '2026-01-01')
                """, policy);
        insert("""
                INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount)
                VALUES (?, DATE '2026-02-01', DATE '2026-02-02', 500.00)
                """, policy);

        assertThat(jdbc.queryForObject("""
                SELECT c.full_name
                FROM policy p
                JOIN quote q ON q.id = p.quote_id
                LEFT JOIN vehicle v ON v.id = q.vehicle_id
                LEFT JOIN home h ON h.id = q.home_id
                JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
                JOIN payment pay ON pay.policy_id = p.id
                JOIN claim cl ON cl.policy_id = p.id
                WHERE p.id = ?
                """, String.class, policy)).isEqualTo("Test Customer");
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code)
                VALUES (?, ?, 1200.00, 'TRY')
                """, vehicle, home)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("CK_QUOTE_ASSET");
    }

    @Test
    @Transactional
    void rejectsClaimsWithoutAReferencedPolicy() {
        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount)
                VALUES (-1, DATE '2026-02-01', DATE '2026-02-02', 500.00)
                """)).isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("FK_CLAIM_POLICY");
    }

    private long insert(String sql, Object... parameters) {
        var key = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[]{"ID"});
            for (int index = 0; index < parameters.length; index++) {
                statement.setObject(index + 1, parameters[index]);
            }
            return statement;
        }, key);
        return key.getKey().longValue();
    }
}
