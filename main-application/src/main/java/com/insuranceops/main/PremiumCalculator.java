package com.insuranceops.main;

import java.math.BigDecimal;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@Profile("oracle")
public class PremiumCalculator {
    private final JdbcTemplate jdbc;

    public PremiumCalculator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public BigDecimal calculateVehicle(BigDecimal insuredValue, int ageYears, int previousClaims) {
        return jdbc.queryForObject("SELECT insurance_premium.vehicle_premium(?, ?, ?) FROM dual",
                BigDecimal.class, insuredValue, ageYears, previousClaims);
    }

    public BigDecimal calculateHome(BigDecimal insuredValue, int ageYears, String locationRisk) {
        return jdbc.queryForObject("SELECT insurance_premium.home_premium(?, ?, ?) FROM dual",
                BigDecimal.class, insuredValue, ageYears, locationRisk);
    }
}
