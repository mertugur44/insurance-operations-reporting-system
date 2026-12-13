package com.insuranceops.main.operations;

import java.net.URI;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.insuranceops.main.operations.InsuranceRecords.*;
import static com.insuranceops.main.operations.OperationsRequests.*;

@RestController
@RequestMapping("/api")
@Profile("oracle")
class InsuranceController {
    private final InsuranceService service;

    InsuranceController(InsuranceService service) {
        this.service = service;
    }

    @PostMapping("/customers")
    ResponseEntity<Customer> createCustomer(@Valid @RequestBody CreateCustomer request) {
        var customer = service.createCustomer(request);
        return created("customers", customer.id(), customer);
    }

    @GetMapping("/customers/{id}")
    Customer customer(@Positive @PathVariable long id) {
        return service.customer(id);
    }

    @PostMapping("/customers/import/{legacyId}")
    Customer importCustomer(@Positive @PathVariable long legacyId) {
        return service.importCustomer(legacyId);
    }

    @PostMapping("/customers/{id}/vehicles")
    ResponseEntity<Vehicle> createVehicle(@Positive @PathVariable long id, @Valid @RequestBody CreateVehicle request) {
        var vehicle = service.createVehicle(id, request);
        return created("vehicles", vehicle.id(), vehicle);
    }

    @GetMapping("/vehicles/{id}")
    Vehicle vehicle(@Positive @PathVariable long id) {
        return service.vehicle(id);
    }

    @PostMapping("/customers/{id}/homes")
    ResponseEntity<Home> createHome(@Positive @PathVariable long id, @Valid @RequestBody CreateHome request) {
        var home = service.createHome(id, request);
        return created("homes", home.id(), home);
    }

    @GetMapping("/homes/{id}")
    Home home(@Positive @PathVariable long id) {
        return service.home(id);
    }

    @PostMapping("/vehicles/{id}/quotes")
    ResponseEntity<Quote> createVehicleQuote(@Positive @PathVariable long id, @Valid @RequestBody VehicleQuote request) {
        var quote = service.createVehicleQuote(id, request);
        return created("quotes", quote.id(), quote);
    }

    @PostMapping("/homes/{id}/quotes")
    ResponseEntity<Quote> createHomeQuote(@Positive @PathVariable long id, @Valid @RequestBody HomeQuote request) {
        var quote = service.createHomeQuote(id, request);
        return created("quotes", quote.id(), quote);
    }

    @GetMapping("/quotes/{id}")
    Quote quote(@Positive @PathVariable long id) {
        return service.quote(id);
    }

    @PostMapping("/quotes/{id}/accept")
    ResponseEntity<Policy> acceptQuote(@Positive @PathVariable long id, @Valid @RequestBody AcceptQuote request) {
        var policy = service.acceptQuote(id, request);
        return created("policies", policy.id(), policy);
    }

    @GetMapping("/policies/{id}")
    Policy policy(@Positive @PathVariable long id) {
        return service.policy(id);
    }

    @PostMapping("/policies/{id}/cancel")
    Policy cancelPolicy(@Positive @PathVariable long id) {
        return service.cancelPolicy(id);
    }

    @PostMapping("/policies/{id}/payments")
    ResponseEntity<Payment> createPayment(@Positive @PathVariable long id, @Valid @RequestBody CreatePayment request) {
        var payment = service.createPayment(id, request);
        return created("payments", payment.id(), payment);
    }

    @GetMapping("/payments/{id}")
    Payment payment(@Positive @PathVariable long id) {
        return service.payment(id);
    }

    @PostMapping("/payments/{id}/pay")
    Payment payPayment(@Positive @PathVariable long id) {
        return service.payPayment(id);
    }

    @PostMapping("/policies/{id}/claims")
    ResponseEntity<Claim> createClaim(@Positive @PathVariable long id, @Valid @RequestBody CreateClaim request) {
        var claim = service.createClaim(id, request);
        return created("claims", claim.id(), claim);
    }

    @GetMapping("/claims/{id}")
    Claim claim(@Positive @PathVariable long id) {
        return service.claim(id);
    }

    @PostMapping("/claims/{id}/decision")
    Claim decideClaim(@Positive @PathVariable long id, @Valid @RequestBody DecideClaim request) {
        return service.decideClaim(id, request);
    }

    @ExceptionHandler(OperationException.class)
    ProblemDetail operationError(OperationException error) {
        HttpStatus status = switch (error.reason()) {
            case INVALID_INPUT -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case LEGACY_UNAVAILABLE -> HttpStatus.BAD_GATEWAY;
        };
        return ProblemDetail.forStatusAndDetail(status, error.getMessage());
    }

    private static <T> ResponseEntity<T> created(String resource, long id, T body) {
        return ResponseEntity.created(URI.create("/api/" + resource + "/" + id)).body(body);
    }
}
