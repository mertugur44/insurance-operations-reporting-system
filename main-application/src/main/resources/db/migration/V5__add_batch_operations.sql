ALTER TABLE policy DROP CONSTRAINT ck_policy_status;
ALTER TABLE policy ADD CONSTRAINT ck_policy_status CHECK (status IN ('ACTIVE', 'CANCELLED', 'EXPIRED'));

ALTER TABLE payment DROP CONSTRAINT ck_payment_status;
ALTER TABLE payment ADD CONSTRAINT ck_payment_status CHECK (
    (status IN ('PENDING', 'OVERDUE') AND paid_at IS NULL)
    OR (status = 'PAID' AND paid_at IS NOT NULL)
);

CREATE INDEX ix_policy_status_end ON policy (status, coverage_end_on);
CREATE INDEX ix_payment_status_due ON payment (status, due_on);

CREATE TABLE policy_expiration_candidate (
    policy_id NUMBER(19) NOT NULL,
    coverage_end_on DATE NOT NULL,
    first_detected_on DATE NOT NULL,
    CONSTRAINT pk_policy_expiration_candidate PRIMARY KEY (policy_id, coverage_end_on),
    CONSTRAINT fk_expiration_candidate_policy FOREIGN KEY (policy_id) REFERENCES policy (id) ON DELETE CASCADE
);

CREATE TABLE monthly_insurance_summary (
    month_start DATE NOT NULL,
    product_type VARCHAR2(7 CHAR) NOT NULL,
    currency_code CHAR(3 CHAR) NOT NULL,
    policy_count NUMBER(19) NOT NULL,
    premium_total NUMBER(24, 2) NOT NULL,
    payment_due_count NUMBER(19) NOT NULL,
    payment_due_total NUMBER(24, 2) NOT NULL,
    payment_paid_count NUMBER(19) NOT NULL,
    payment_paid_total NUMBER(24, 2) NOT NULL,
    claim_count NUMBER(19) NOT NULL,
    claim_total NUMBER(24, 2) NOT NULL,
    CONSTRAINT pk_monthly_insurance_summary PRIMARY KEY (month_start, product_type, currency_code),
    CONSTRAINT ck_monthly_summary_month CHECK (month_start = TRUNC(month_start, 'MM')),
    CONSTRAINT ck_monthly_summary_product CHECK (product_type IN ('VEHICLE', 'HOME'))
);
