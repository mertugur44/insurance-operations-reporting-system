ALTER TABLE quote ADD (
    insured_value NUMBER(12, 2),
    age_years NUMBER(10),
    previous_claims NUMBER(10),
    location_risk VARCHAR2(6 CHAR),
    CONSTRAINT ck_quote_rating_inputs CHECK (
        (insured_value IS NULL AND age_years IS NULL AND previous_claims IS NULL AND location_risk IS NULL)
        OR (
            insured_value IS NOT NULL AND insured_value >= 0.01
            AND age_years IS NOT NULL AND age_years BETWEEN 0 AND 2147483647
            AND (
                (vehicle_id IS NOT NULL AND previous_claims IS NOT NULL
                    AND previous_claims BETWEEN 0 AND 2147483647 AND location_risk IS NULL)
                OR (home_id IS NOT NULL AND previous_claims IS NULL AND location_risk IS NOT NULL
                    AND location_risk IN ('LOW', 'MEDIUM', 'HIGH'))
            )
        )
    )
);
