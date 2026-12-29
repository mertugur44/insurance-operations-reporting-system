CREATE TABLE batch_schedule (
    job_name VARCHAR2(100 CHAR) PRIMARY KEY,
    next_period DATE,
    CONSTRAINT ck_schedule_period CHECK (next_period = TRUNC(next_period))
);

INSERT INTO batch_schedule (job_name) VALUES ('policy-expiration');
INSERT INTO batch_schedule (job_name) VALUES ('overdue-payments');
INSERT INTO batch_schedule (job_name) VALUES ('monthly-summary');
