-- Run only in a fresh, migrated benchmark database. This script never clears existing data.
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET TIMING ON
DECLARE
    existing_rows NUMBER;
BEGIN
    SELECT COUNT(*) INTO existing_rows FROM customer;
    IF existing_rows <> 0 THEN
        RAISE_APPLICATION_ERROR(-20002, 'Benchmark requires an empty schema');
    END IF;
END;
/
INSERT INTO customer (full_name)
SELECT 'Benchmark ' || LEVEL FROM dual CONNECT BY LEVEL <= 100000;

INSERT INTO vehicle (customer_id, vin, make, model)
SELECT id, LPAD(id, 17, '0'), 'Bench', 'Vehicle' FROM customer WHERE MOD(id, 2) = 1;

INSERT INTO home (customer_id, address_line, city)
SELECT id, 'Benchmark ' || id, 'Istanbul' FROM customer WHERE MOD(id, 2) = 0;

INSERT INTO quote (vehicle_id, home_id, premium_amount, currency_code, status, insured_value, age_years,
                   previous_claims, location_risk)
SELECT v.id, h.id, 1000, 'TRY', 'ACCEPTED', 100000, 4,
       CASE WHEN v.id IS NOT NULL THEN 0 END, CASE WHEN h.id IS NOT NULL THEN 'LOW' END
FROM customer c LEFT JOIN vehicle v ON v.customer_id = c.id LEFT JOIN home h ON h.customer_id = c.id;

INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on, issued_at)
SELECT id, 'BENCH-' || id, DATE '2024-01-01' + MOD(id, 730), DATE '2025-01-01' + MOD(id, 730),
       FROM_TZ(CAST(DATE '2024-01-01' + MOD(id, 730) AS TIMESTAMP), 'UTC')
FROM quote;

INSERT INTO payment (policy_id, amount, due_on, status, paid_at)
SELECT p.id, 100, p.coverage_start_on + n.i * 30,
       CASE WHEN MOD(p.id + n.i, 4) = 0 THEN 'PENDING' ELSE 'PAID' END,
       CASE WHEN MOD(p.id + n.i, 4) <> 0 THEN
           FROM_TZ(CAST(p.coverage_start_on + n.i * 30 + MOD(p.id, 13) AS TIMESTAMP), 'UTC') END
FROM policy p CROSS JOIN (SELECT LEVEL - 1 AS i FROM dual CONNECT BY LEVEL <= 10) n;

INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount)
SELECT id, coverage_start_on + 7, coverage_start_on + 10, 2500 FROM policy WHERE MOD(id, 4) = 0;
COMMIT;
BEGIN
    DBMS_STATS.GATHER_SCHEMA_STATS(USER, cascade => TRUE);
END;
/
SELECT (SELECT COUNT(*) FROM policy) policies, (SELECT COUNT(*) FROM payment) payments,
       (SELECT COUNT(*) FROM claim) claims FROM dual;
EXIT
