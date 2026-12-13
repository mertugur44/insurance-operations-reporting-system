package com.insuranceops.main;

import java.math.BigDecimal;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("oracle")
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class PremiumCalculatorTest {
    @Autowired
    private PremiumCalculator calculator;

    @ParameterizedTest
    @CsvSource({
            "250000,  3, 0,  6250.00",
            "250000, 10, 2,  8437.50",
            "250000, 10, 9, 10312.50",
            "  0.01,  0, 0,     0.01"
    })
    void calculatesVehiclePremium(BigDecimal insuredValue, int vehicleAge, int previousClaims, BigDecimal expected) {
        assertThat(calculator.calculateVehicle(insuredValue, vehicleAge, previousClaims))
                .isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "  1000000,  5, LOW,      3500.00",
            "  1000000, 30, HIGH,     5425.00",
            "123456.78, 29, ' medium ', 496.91"
    })
    void calculatesHomePremium(BigDecimal insuredValue, int buildingAge, String locationRisk, BigDecimal expected) {
        assertThat(calculator.calculateHome(insuredValue, buildingAge, locationRisk))
                .isEqualByComparingTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
            "-1,          3,  0, ORA-20001",
            "10000000000, 3,  0, ORA-20001",
            "250000,     -1,  0, ORA-20002",
            "250000,      3, -1, ORA-20003"
    })
    void rejectsInvalidVehicleInputs(BigDecimal insuredValue, int vehicleAge, int previousClaims, String errorCode) {
        assertThatThrownBy(() -> calculator.calculateVehicle(insuredValue, vehicleAge, previousClaims))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining(errorCode);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "UNKNOWN")
    void rejectsInvalidHomeLocationRisk(String locationRisk) {
        assertThatThrownBy(() -> calculator.calculateHome(new BigDecimal("1000000"), 5, locationRisk))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("ORA-20004");
    }
}
