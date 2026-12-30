package com.insuranceops.main.operations;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import static com.insuranceops.main.operations.InsuranceRecords.ClaimStatus;
import static com.insuranceops.main.operations.InsuranceRecords.LocationRisk;

final class OperationsRequests {
    private OperationsRequests() {
    }

    record CreateCustomer(@NotBlank @Size(max = 150) String fullName, @Email @Size(max = 254) String email) {
    }

    record CreateVehicle(@NotNull @Pattern(regexp = "[A-HJ-NPR-Z0-9]{17}") String vin,
                         @NotBlank @Size(max = 60) String make, @NotBlank @Size(max = 60) String model) {
    }

    record CreateHome(@NotBlank @Size(max = 200) String addressLine, @NotBlank @Size(max = 100) String city,
                      @Size(max = 20) String postalCode) {
    }

    record VehicleQuote(@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal insuredValue,
                        @NotNull @PositiveOrZero Integer ageYears, @NotNull @PositiveOrZero Integer previousClaims,
                        @NotNull @Pattern(regexp = "[A-Z]{3}") String currencyCode) {
    }

    record HomeQuote(@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal insuredValue,
                     @NotNull @PositiveOrZero Integer ageYears, @NotNull LocationRisk locationRisk,
                     @NotNull @Pattern(regexp = "[A-Z]{3}") String currencyCode) {
    }

    record AcceptQuote(@NotNull LocalDate coverageStartOn, @NotNull LocalDate coverageEndOn) {
    }

    record CreatePayment(@NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal amount,
                         @NotNull LocalDate dueOn) {
    }

    record CreateClaim(@NotNull @PastOrPresent LocalDate incidentOn, @NotNull @PastOrPresent LocalDate reportedOn,
                       @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2) BigDecimal claimedAmount) {
    }

    record DecideClaim(@NotNull ClaimStatus status, @Size(max = 500) String reason) {
    }
}
