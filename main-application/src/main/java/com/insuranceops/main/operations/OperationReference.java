package com.insuranceops.main.operations;

public final class OperationReference {
    public static final String QUOTE = sql("TKL", "TO_CHAR(q.created_at AT TIME ZONE 'UTC', 'YYYY')", "q.id");
    public static final String PAYMENT = sql("ODM", "TO_CHAR(pay.due_on, 'YYYY')", "pay.id");
    public static final String CLAIM = sql("HSR", "TO_CHAR(cl.reported_on, 'YYYY')", "cl.id");

    private OperationReference() {}

    private static String sql(String prefix, String year, String id) {
        return "'" + prefix + "-' || " + year + " || '-' || CASE WHEN " + id
                + " < 1000000 THEN TO_CHAR(" + id + ", 'FM000000') ELSE TO_CHAR(" + id + ") END";
    }
}
