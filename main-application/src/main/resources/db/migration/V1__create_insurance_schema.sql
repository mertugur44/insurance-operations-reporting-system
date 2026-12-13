CREATE TABLE customer (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    legacy_customer_id NUMBER(19),
    full_name VARCHAR2(150 CHAR) NOT NULL,
    email VARCHAR2(254 CHAR),
    created_at TIMESTAMP WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT uq_customer_legacy_id UNIQUE (legacy_customer_id)
);

CREATE TABLE vehicle (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id NUMBER(19) NOT NULL,
    vin VARCHAR2(17 CHAR) NOT NULL,
    make VARCHAR2(60 CHAR) NOT NULL,
    model VARCHAR2(60 CHAR) NOT NULL,
    CONSTRAINT fk_vehicle_customer FOREIGN KEY (customer_id) REFERENCES customer (id),
    CONSTRAINT uq_vehicle_vin UNIQUE (vin),
    CONSTRAINT ck_vehicle_vin_length CHECK (LENGTH(vin) = 17)
);

CREATE TABLE home (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id NUMBER(19) NOT NULL,
    address_line VARCHAR2(200 CHAR) NOT NULL,
    city VARCHAR2(100 CHAR) NOT NULL,
    postal_code VARCHAR2(20 CHAR),
    CONSTRAINT fk_home_customer FOREIGN KEY (customer_id) REFERENCES customer (id)
);

CREATE TABLE quote (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    vehicle_id NUMBER(19),
    home_id NUMBER(19),
    premium_amount NUMBER(12, 2) NOT NULL,
    currency_code CHAR(3 CHAR) NOT NULL,
    status VARCHAR2(12 CHAR) DEFAULT 'DRAFT' NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT fk_quote_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicle (id),
    CONSTRAINT fk_quote_home FOREIGN KEY (home_id) REFERENCES home (id),
    CONSTRAINT ck_quote_asset CHECK (
        (vehicle_id IS NOT NULL AND home_id IS NULL)
        OR (vehicle_id IS NULL AND home_id IS NOT NULL)
    ),
    CONSTRAINT ck_quote_premium CHECK (premium_amount > 0),
    CONSTRAINT ck_quote_status CHECK (status IN ('DRAFT', 'OFFERED', 'ACCEPTED', 'EXPIRED'))
);

CREATE TABLE policy (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    quote_id NUMBER(19) NOT NULL,
    policy_number VARCHAR2(40 CHAR) NOT NULL,
    coverage_start_on DATE NOT NULL,
    coverage_end_on DATE NOT NULL,
    status VARCHAR2(12 CHAR) DEFAULT 'ACTIVE' NOT NULL,
    issued_at TIMESTAMP WITH TIME ZONE DEFAULT SYSTIMESTAMP NOT NULL,
    CONSTRAINT fk_policy_quote FOREIGN KEY (quote_id) REFERENCES quote (id),
    CONSTRAINT uq_policy_quote UNIQUE (quote_id),
    CONSTRAINT uq_policy_number UNIQUE (policy_number),
    CONSTRAINT ck_policy_dates CHECK (coverage_end_on > coverage_start_on),
    CONSTRAINT ck_policy_status CHECK (status IN ('ACTIVE', 'CANCELLED'))
);

CREATE TABLE payment (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    policy_id NUMBER(19) NOT NULL,
    amount NUMBER(12, 2) NOT NULL,
    due_on DATE NOT NULL,
    status VARCHAR2(12 CHAR) DEFAULT 'PENDING' NOT NULL,
    paid_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT fk_payment_policy FOREIGN KEY (policy_id) REFERENCES policy (id),
    CONSTRAINT ck_payment_amount CHECK (amount > 0),
    CONSTRAINT ck_payment_status CHECK (
        (status = 'PENDING' AND paid_at IS NULL)
        OR (status = 'PAID' AND paid_at IS NOT NULL)
    )
);

CREATE TABLE claim (
    id NUMBER(19) GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    policy_id NUMBER(19) NOT NULL,
    incident_on DATE NOT NULL,
    reported_on DATE NOT NULL,
    claimed_amount NUMBER(12, 2) NOT NULL,
    status VARCHAR2(12 CHAR) DEFAULT 'OPEN' NOT NULL,
    CONSTRAINT fk_claim_policy FOREIGN KEY (policy_id) REFERENCES policy (id),
    CONSTRAINT ck_claim_amount CHECK (claimed_amount > 0),
    CONSTRAINT ck_claim_dates CHECK (reported_on >= incident_on),
    CONSTRAINT ck_claim_status CHECK (status IN ('OPEN', 'APPROVED', 'REJECTED'))
);

CREATE INDEX ix_vehicle_customer ON vehicle (customer_id);
CREATE INDEX ix_home_customer ON home (customer_id);
CREATE INDEX ix_quote_vehicle ON quote (vehicle_id);
CREATE INDEX ix_quote_home ON quote (home_id);
CREATE INDEX ix_payment_policy ON payment (policy_id);
CREATE INDEX ix_claim_policy ON claim (policy_id);
