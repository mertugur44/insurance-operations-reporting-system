package com.insuranceops.main.workspace;

import java.util.Set;

import com.insuranceops.main.operations.OperationReference;
import com.insuranceops.main.operations.PolicyDisplayNumber;

enum WorkspaceTable {
    CUSTOMERS("""
            SELECT id, full_name, email, legacy_customer_id, TO_CHAR(created_at, 'YYYY-MM-DD') AS created_on
            FROM customer
            """, "full_name || ' ' || email || ' ' || legacy_customer_id",
            Set.of("full_name", "email", "created_on"), false),
    VEHICLES("""
            SELECT v.id, v.customer_id, c.full_name, v.vin, v.make, v.model
            FROM vehicle v JOIN customer c ON c.id = v.customer_id
            """, "full_name || ' ' || vin || ' ' || make || ' ' || model",
            Set.of("full_name", "vin", "make", "model"), false),
    HOMES("""
            SELECT h.id, h.customer_id, c.full_name, h.address_line, h.city, h.postal_code
            FROM home h JOIN customer c ON c.id = h.customer_id
            """, "full_name || ' ' || address_line || ' ' || city || ' ' || postal_code",
            Set.of("full_name", "address_line", "city", "postal_code"), false),
    QUOTES("""
            SELECT q.id, %s AS reference_number, c.id AS customer_id, c.full_name, q.vehicle_id, q.home_id,
                   CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END AS product,
                   CASE WHEN v.id IS NULL THEN h.address_line ELSE v.make || ' ' || v.model || ' / ' || v.vin END
                       AS asset_label,
                   h.address_line, h.city, q.status, q.premium_amount AS amount, q.currency_code,
                   q.insured_value, q.age_years, q.previous_claims, q.location_risk,
                   TO_CHAR(q.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') AS created_on, p.policy_number,
                   %s AS display_policy_number
            FROM quote q
            LEFT JOIN vehicle v ON v.id = q.vehicle_id
            LEFT JOIN home h ON h.id = q.home_id
            JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
            LEFT JOIN policy p ON p.quote_id = q.id
            """.formatted(OperationReference.QUOTE, PolicyDisplayNumber.SQL),
            "reference_number || ' ' || full_name || ' ' || asset_label || ' ' || city",
            Set.of("reference_number", "full_name", "product", "status", "amount", "created_on"), true),
    POLICIES("""
            SELECT p.id, p.quote_id, p.policy_number, %s AS display_policy_number, c.id AS customer_id, c.full_name, p.status,
                   CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END AS product,
                   q.premium_amount AS amount, q.currency_code,
                   TO_CHAR(p.coverage_start_on, 'YYYY-MM-DD') AS coverage_start_on,
                   TO_CHAR(p.coverage_end_on, 'YYYY-MM-DD') AS coverage_end_on,
                   TO_CHAR(p.cancelled_on, 'YYYY-MM-DD') AS cancelled_on,
                   TO_CHAR(p.issued_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') AS issued_on
            FROM policy p JOIN quote q ON q.id = p.quote_id
            LEFT JOIN vehicle v ON v.id = q.vehicle_id
            LEFT JOIN home h ON h.id = q.home_id
            JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
            """.formatted(PolicyDisplayNumber.SQL), "full_name || ' ' || policy_number || ' ' || display_policy_number",
            Set.of("policy_number", "full_name", "product", "status", "amount", "coverage_start_on", "coverage_end_on",
                    "issued_on"), true),
    PAYMENTS("""
            SELECT pay.id, %s AS reference_number, p.id AS policy_id, p.policy_number, %s AS display_policy_number,
                   c.full_name, pay.status, p.status AS policy_status,
                   CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END AS product,
                   pay.amount, q.currency_code, TO_CHAR(pay.due_on, 'YYYY-MM-DD') AS due_on,
                   TO_CHAR(pay.paid_at AT TIME ZONE 'UTC', 'YYYY-MM-DD') AS paid_on
            FROM payment pay JOIN policy p ON p.id = pay.policy_id JOIN quote q ON q.id = p.quote_id
            LEFT JOIN vehicle v ON v.id = q.vehicle_id LEFT JOIN home h ON h.id = q.home_id
            JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
            """.formatted(OperationReference.PAYMENT, PolicyDisplayNumber.SQL),
            "reference_number || ' ' || full_name || ' ' || policy_number || ' ' || display_policy_number",
            Set.of("reference_number", "policy_number", "full_name", "product", "status", "amount", "due_on", "paid_on"), true),
    CLAIMS("""
            SELECT cl.id, %s AS reference_number, p.id AS policy_id, p.policy_number, %s AS display_policy_number,
                   c.full_name, cl.status, cl.rejection_reason,
                   CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END AS product,
                   cl.claimed_amount AS amount, q.currency_code,
                   TO_CHAR(cl.incident_on, 'YYYY-MM-DD') AS incident_on,
                   TO_CHAR(cl.reported_on, 'YYYY-MM-DD') AS reported_on
            FROM claim cl JOIN policy p ON p.id = cl.policy_id JOIN quote q ON q.id = p.quote_id
            LEFT JOIN vehicle v ON v.id = q.vehicle_id LEFT JOIN home h ON h.id = q.home_id
            JOIN customer c ON c.id = COALESCE(v.customer_id, h.customer_id)
            """.formatted(OperationReference.CLAIM, PolicyDisplayNumber.SQL),
            "reference_number || ' ' || full_name || ' ' || policy_number || ' ' || display_policy_number",
            Set.of("reference_number", "policy_number", "full_name", "product", "status", "amount", "incident_on", "reported_on"), true);

    final String source;
    final String search;
    final Set<String> sortable;
    final boolean product;

    WorkspaceTable(String source, String search, Set<String> sortable, boolean product) {
        this.source = source;
        this.search = search;
        this.sortable = sortable;
        this.product = product;
    }
}
