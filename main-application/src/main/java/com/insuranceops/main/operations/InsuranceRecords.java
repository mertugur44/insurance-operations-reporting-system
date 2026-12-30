package com.insuranceops.main.operations;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public final class InsuranceRecords {
    private InsuranceRecords() {
    }

    public record Customer(long id, Long legacyCustomerId, String fullName, String email) {
    }

    public record Vehicle(long id, long customerId, String vin, String make, String model) {
    }

    public record Home(long id, long customerId, String addressLine, String city, String postalCode) {
    }

    public record Quote(long id, Long vehicleId, Long homeId, BigDecimal premiumAmount, String currencyCode,
                        QuoteStatus status, BigDecimal insuredValue, Integer ageYears, Integer previousClaims,
                        LocationRisk locationRisk) {
    }

    record QuoteRating(BigDecimal insuredValue, int ageYears, Integer previousClaims, LocationRisk locationRisk) {
    }

    public record Policy(long id, long quoteId, String policyNumber, LocalDate coverageStartOn,
                         LocalDate coverageEndOn, PolicyStatus status) {
        boolean covers(LocalDate incidentOn) {
            return !incidentOn.isBefore(coverageStartOn) && incidentOn.isBefore(coverageEndOn);
        }
    }

    public record Payment(long id, long policyId, BigDecimal amount, LocalDate dueOn, PaymentStatus status,
                          OffsetDateTime paidAt) {
    }

    public record Claim(long id, long policyId, LocalDate incidentOn, LocalDate reportedOn, BigDecimal claimedAmount,
                        ClaimStatus status, String rejectionReason) {
    }

    public enum QuoteStatus {
        DRAFT, OFFERED, ACCEPTED, EXPIRED
    }

    public enum PolicyStatus {
        ACTIVE, CANCELLED, EXPIRED
    }

    public enum PaymentStatus {
        PENDING, OVERDUE, PAID
    }

    public enum ClaimStatus {
        OPEN, APPROVED, REJECTED
    }

    public enum LocationRisk {
        LOW, MEDIUM, HIGH
    }
}
