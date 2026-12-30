package com.insuranceops.main.operations;

import java.time.LocalDate;
import java.util.Currency;
import java.util.Optional;
import java.util.UUID;

import com.insuranceops.main.CustomerSoapClient;
import com.insuranceops.main.PremiumCalculator;
import com.insuranceops.main.audit.AuditLog;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ws.WebServiceException;
import org.springframework.ws.soap.client.SoapFaultClientException;

import static com.insuranceops.main.operations.InsuranceRecords.*;
import static com.insuranceops.main.operations.OperationException.Reason.*;
import static com.insuranceops.main.operations.OperationsRequests.*;

@Service
@Profile("oracle")
class InsuranceService {
    private final InsuranceRepository repository;
    private final PremiumCalculator premiumCalculator;
    private final CustomerSoapClient legacyCustomers;
    private final AuditLog audit;

    InsuranceService(InsuranceRepository repository, PremiumCalculator premiumCalculator, CustomerSoapClient legacyCustomers,
                     AuditLog audit) {
        this.audit = audit;
        this.repository = repository;
        this.premiumCalculator = premiumCalculator;
        this.legacyCustomers = legacyCustomers;
    }

    Customer customer(long id) {
        return required(repository.findCustomer(id), "Customer", id);
    }

    Customer createCustomer(CreateCustomer request) {
        return customer(repository.insertCustomer(null, request.fullName().strip(), request.email()));
    }

    Customer importCustomer(long legacyId) {
        var existing = repository.findLegacyCustomer(legacyId);
        if (existing.isPresent()) {
            return existing.get();
        }

        CustomerSoapClient.Customer legacy;
        try {
            legacy = legacyCustomers.getCustomer(legacyId);
        } catch (SoapFaultClientException fault) {
            if ("Customer not found".equals(fault.getFaultStringOrReason())) {
                throw new OperationException(NOT_FOUND, "Legacy customer " + legacyId + " was not found");
            }
            throw new OperationException(LEGACY_UNAVAILABLE, "Legacy customer lookup failed", fault);
        } catch (WebServiceException | IllegalStateException error) {
            throw new OperationException(LEGACY_UNAVAILABLE, "Legacy customer lookup failed", error);
        }
        String fullName = legacy.fullName();
        if (fullName.isBlank() || fullName.codePointCount(0, fullName.length()) > 150) {
            throw new OperationException(LEGACY_UNAVAILABLE, "Legacy customer name is blank or exceeds 150 characters");
        }

        try {
            return customer(repository.insertCustomer(legacy.id(), fullName, null));
        } catch (DuplicateKeyException race) {
            return repository.findLegacyCustomer(legacyId).orElseThrow(() -> race);
        }
    }

    Vehicle vehicle(long id) {
        return required(repository.findVehicle(id), "Vehicle", id);
    }

    Vehicle createVehicle(long customerId, CreateVehicle request) {
        customer(customerId);
        try {
            return vehicle(repository.insertVehicle(customerId, request.vin(), request.make().strip(), request.model().strip()));
        } catch (DuplicateKeyException duplicate) {
            throw new OperationException(CONFLICT, "A vehicle with this VIN already exists", duplicate);
        }
    }

    Home home(long id) {
        return required(repository.findHome(id), "Home", id);
    }

    Home createHome(long customerId, CreateHome request) {
        customer(customerId);
        return home(repository.insertHome(customerId, request.addressLine().strip(), request.city().strip(), request.postalCode()));
    }

    Quote quote(long id) {
        return required(repository.findQuote(id), "Quote", id);
    }

    Quote createVehicleQuote(long vehicleId, VehicleQuote request) {
        vehicle(vehicleId);
        validateCurrency(request.currencyCode());
        var rating = new QuoteRating(request.insuredValue(), request.ageYears(), request.previousClaims(), null);
        var premium = premiumCalculator.calculateVehicle(rating.insuredValue(), rating.ageYears(), rating.previousClaims());
        return quote(repository.insertQuote(vehicleId, null, premium, request.currencyCode(), rating));
    }

    Quote createHomeQuote(long homeId, HomeQuote request) {
        home(homeId);
        validateCurrency(request.currencyCode());
        var rating = new QuoteRating(request.insuredValue(), request.ageYears(), null, request.locationRisk());
        var premium = premiumCalculator.calculateHome(rating.insuredValue(), rating.ageYears(), rating.locationRisk().name());
        return quote(repository.insertQuote(null, homeId, premium, request.currencyCode(), rating));
    }

    @Transactional
    Policy acceptQuote(long quoteId, AcceptQuote request) {
        validateDate(request.coverageStartOn());
        validateDate(request.coverageEndOn());
        if (!request.coverageEndOn().isAfter(request.coverageStartOn())) {
            throw new OperationException(INVALID_INPUT, "Coverage end must be after coverage start");
        }

        var offer = quote(quoteId);
        if (repository.overlapsAfterLockingAsset(offer, request.coverageStartOn(), request.coverageEndOn())) {
            throw new OperationException(CONFLICT, "An active policy overlaps this coverage period");
        }
        if (!repository.acceptOfferedQuote(quoteId)) {
            throw new OperationException(CONFLICT, "Only valid offered quotes can be accepted");
        }
        audit.record("QUOTE_ACCEPTED", quoteId, "OFFERED", "ACCEPTED");
        try {
            return policy(repository.insertPolicy(quoteId, "POL-" + UUID.randomUUID(), request.coverageStartOn(),
                    request.coverageEndOn()));
        } catch (DuplicateKeyException duplicate) {
            throw new OperationException(CONFLICT, "Policy issuance conflicts with an existing policy", duplicate);
        }
    }

    Policy policy(long id) {
        return required(repository.findPolicy(id), "Policy", id);
    }

    @Transactional
    Policy cancelPolicy(long policyId) {
        policy(policyId);
        if (!repository.cancelActivePolicy(policyId)) {
            throw new OperationException(CONFLICT, "Only active policies can be cancelled");
        }
        audit.record("POLICY_CANCELLED", policyId, "ACTIVE", "CANCELLED");
        return policy(policyId);
    }

    Payment payment(long id) {
        return required(repository.findPayment(id), "Payment", id);
    }

    @Transactional
    Payment createPayment(long policyId, CreatePayment request) {
        validateDate(request.dueOn());
        var policy = lockActivePolicy(policyId);
        var premium = quote(policy.quoteId()).premiumAmount();
        var scheduled = repository.totalScheduledPayments(policyId);
        if (scheduled.add(request.amount()).compareTo(premium) > 0) {
            throw new OperationException(CONFLICT, "Scheduled payments would exceed the policy premium");
        }
        return payment(repository.insertPayment(policyId, request.amount(), request.dueOn()));
    }

    @Transactional
    Payment payPayment(long paymentId) {
        lockNonCancelledPolicy(payment(paymentId).policyId());
        var before = payment(paymentId);
        if (!repository.payUnpaidPayment(paymentId)) {
            throw new OperationException(CONFLICT, "Only unpaid payments can be marked paid");
        }
        audit.record("PAYMENT_RECEIVED", paymentId, before.status().name(), "PAID");
        return payment(paymentId);
    }

    Claim claim(long id) {
        return required(repository.findClaim(id), "Claim", id);
    }

    @Transactional
    Claim createClaim(long policyId, CreateClaim request) {
        validateDate(request.incidentOn());
        validateDate(request.reportedOn());
        if (request.reportedOn().isBefore(request.incidentOn())) {
            throw new OperationException(INVALID_INPUT, "Claim report date must be on or after the incident date");
        }

        var policy = lockNonCancelledPolicy(policyId);
        if (!policy.covers(request.incidentOn())) {
            throw new OperationException(CONFLICT, "The incident date is outside the policy coverage period");
        }
        var limit = quote(policy.quoteId()).insuredValue();
        if (limit == null) {
            throw new OperationException(CONFLICT, "The policy has no recorded insured value");
        }
        if (repository.totalNonRejectedClaims(policyId).add(request.claimedAmount()).compareTo(limit) > 0) {
            throw new OperationException(CONFLICT, "Non-rejected claims would exceed the insured value");
        }
        return claim(repository.insertClaim(policyId, request.incidentOn(), request.reportedOn(), request.claimedAmount()));
    }

    @Transactional
    Claim decideClaim(long claimId, DecideClaim request) {
        if (request.status() == ClaimStatus.OPEN) {
            throw new OperationException(INVALID_INPUT, "Claim decision must be APPROVED or REJECTED");
        }
        boolean rejected = request.status() == ClaimStatus.REJECTED;
        if (rejected && (request.reason() == null || request.reason().isBlank())) {
            throw new OperationException(INVALID_INPUT, "A rejection reason is required");
        }
        long policyId = claim(claimId).policyId();
        required(repository.lockPolicy(policyId), "Policy", policyId);
        if (!repository.decideOpenClaim(claimId, request.status(), rejected ? request.reason().strip() : null)) {
            throw new OperationException(CONFLICT, "Only open claims can be decided");
        }
        audit.record("CLAIM_DECIDED", claimId, "OPEN", request.status().name());
        return claim(claimId);
    }

    private Policy lockActivePolicy(long id) {
        var policy = required(repository.lockPolicy(id), "Policy", id);
        if (policy.status() != PolicyStatus.ACTIVE) {
            throw new OperationException(CONFLICT, "This operation requires an active policy");
        }
        return policy;
    }

    private Policy lockNonCancelledPolicy(long id) {
        var policy = required(repository.lockPolicy(id), "Policy", id);
        if (policy.status() == PolicyStatus.CANCELLED) {
            throw new OperationException(CONFLICT, "This operation is unavailable on a cancelled policy");
        }
        return policy;
    }

    private static void validateCurrency(String code) {
        try {
            Currency.getInstance(code);
        } catch (IllegalArgumentException invalid) {
            throw new OperationException(INVALID_INPUT, "Currency code must be a recognized ISO 4217 code", invalid);
        }
    }

    private static void validateDate(LocalDate date) {
        if (date.getYear() < 1 || date.getYear() > 9999) {
            throw new OperationException(INVALID_INPUT, "Dates must use years from 0001 through 9999");
        }
    }

    private static <T> T required(Optional<T> record, String type, long id) {
        return record.orElseThrow(() -> new OperationException(NOT_FOUND, type + " " + id + " was not found"));
    }
}
