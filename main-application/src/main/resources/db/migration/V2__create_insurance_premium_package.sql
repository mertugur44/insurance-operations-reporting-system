CREATE OR REPLACE PACKAGE insurance_premium AS
    FUNCTION vehicle_premium(
        p_insured_value IN NUMBER,
        p_age_years IN NUMBER,
        p_previous_claims IN NUMBER
    ) RETURN NUMBER;

    FUNCTION home_premium(
        p_insured_value IN NUMBER,
        p_age_years IN NUMBER,
        p_location_risk IN VARCHAR2
    ) RETURN NUMBER;
END insurance_premium;
/

CREATE OR REPLACE PACKAGE BODY insurance_premium AS
    PROCEDURE validate_asset(p_insured_value IN NUMBER, p_age_years IN NUMBER) IS
    BEGIN
        IF p_insured_value IS NULL OR p_insured_value < 0.01 OR p_insured_value > 9999999999.99 THEN
            raise_application_error(-20001, 'Insured value must be between 0.01 and 9999999999.99');
        END IF;
        IF p_age_years IS NULL OR p_age_years < 0 OR p_age_years <> TRUNC(p_age_years) THEN
            raise_application_error(-20002, 'Asset age must be a nonnegative whole number of years');
        END IF;
    END validate_asset;

    FUNCTION rounded_premium(p_amount IN NUMBER) RETURN NUMBER IS
    BEGIN
        RETURN GREATEST(0.01, ROUND(p_amount, 2));
    END rounded_premium;

    FUNCTION vehicle_premium(
        p_insured_value IN NUMBER,
        p_age_years IN NUMBER,
        p_previous_claims IN NUMBER
    ) RETURN NUMBER IS
        c_base_rate CONSTANT NUMBER := 0.025;
        v_age_surcharge NUMBER := 0;
        v_claim_surcharge NUMBER;
    BEGIN
        validate_asset(p_insured_value, p_age_years);
        IF p_previous_claims IS NULL OR p_previous_claims < 0 OR p_previous_claims <> TRUNC(p_previous_claims) THEN
            raise_application_error(-20003, 'Previous claim count must be a nonnegative whole number');
        END IF;

        IF p_age_years >= 10 THEN
            v_age_surcharge := 0.15;
        END IF;
        v_claim_surcharge := LEAST(p_previous_claims, 5) * 0.10;

        RETURN rounded_premium(p_insured_value * c_base_rate * (1 + v_age_surcharge + v_claim_surcharge));
    END vehicle_premium;

    FUNCTION home_premium(
        p_insured_value IN NUMBER,
        p_age_years IN NUMBER,
        p_location_risk IN VARCHAR2
    ) RETURN NUMBER IS
        c_base_rate CONSTANT NUMBER := 0.0035;
        v_age_surcharge NUMBER := 0;
        v_location_surcharge NUMBER;
    BEGIN
        validate_asset(p_insured_value, p_age_years);

        CASE UPPER(TRIM(p_location_risk))
            WHEN 'LOW' THEN v_location_surcharge := 0;
            WHEN 'MEDIUM' THEN v_location_surcharge := 0.15;
            WHEN 'HIGH' THEN v_location_surcharge := 0.35;
            ELSE raise_application_error(-20004, 'Location risk must be LOW, MEDIUM, or HIGH');
        END CASE;

        IF p_age_years >= 30 THEN
            v_age_surcharge := 0.20;
        END IF;

        RETURN rounded_premium(p_insured_value * c_base_rate * (1 + v_age_surcharge + v_location_surcharge));
    END home_premium;
END insurance_premium;
/
