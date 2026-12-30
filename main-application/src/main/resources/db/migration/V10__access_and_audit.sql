CREATE TABLE app_user (
    username VARCHAR2(64 CHAR) PRIMARY KEY,
    password_hash VARCHAR2(60 CHAR) NOT NULL,
    role_name VARCHAR2(16 CHAR) NOT NULL,
    CONSTRAINT ck_user_role CHECK (role_name IN ('OPERATIONS', 'CLAIMS', 'ADMIN'))
);

ALTER TABLE claim ADD rejection_reason VARCHAR2(500 CHAR);

CREATE TABLE operation_audit (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    occurred_at TIMESTAMP WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
    actor VARCHAR2(64 CHAR) NOT NULL,
    action_name VARCHAR2(100 CHAR) NOT NULL,
    record_id NUMBER(19) NOT NULL,
    old_status VARCHAR2(32 CHAR) NOT NULL,
    new_status VARCHAR2(32 CHAR) NOT NULL
);

CREATE OR REPLACE TRIGGER operation_audit_immutable
BEFORE UPDATE OR DELETE ON operation_audit
BEGIN
    RAISE_APPLICATION_ERROR(-20001, 'Audit records are append-only');
END;
/
