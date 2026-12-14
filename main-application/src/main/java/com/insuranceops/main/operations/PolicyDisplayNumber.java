package com.insuranceops.main.operations;

public final class PolicyDisplayNumber {
    // Both workspace and report queries use policy alias p and quote alias q.
    public static final String SQL = """
            CASE WHEN REGEXP_LIKE(p.policy_number, '^DEMO-V1-[0-9]{4}$', 'c')
                THEN CASE WHEN q.vehicle_id IS NULL THEN 'KNT-' ELSE 'ARC-' END
                    || TO_CHAR(p.issued_at AT TIME ZONE 'UTC', 'YYYY') || '-0' || SUBSTR(p.policy_number, 9)
                ELSE p.policy_number END
            """;

    private PolicyDisplayNumber() {}
}
