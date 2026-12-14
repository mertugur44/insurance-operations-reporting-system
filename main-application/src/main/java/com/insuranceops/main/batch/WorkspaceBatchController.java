package com.insuranceops.main.batch;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Profile("oracle")
@RestController
class WorkspaceBatchController {
    private final BatchCommand command;

    WorkspaceBatchController(BatchCommand command) {
        this.command = command;
    }

    @PostMapping(path = "/api/workspace/batch", consumes = MediaType.APPLICATION_JSON_VALUE)
    BatchCommand.BatchResult run(@RequestBody BatchRequest request) {
        if (request.job() == null || request.period() == null) {
            throw badRequest("Choose a batch job and date.");
        }
        LocalDate today = LocalDate.now(ZoneId.of("Europe/Istanbul"));
        LocalDate period;
        try {
            period = switch (request.job()) {
                case InsuranceBatchJobs.POLICY_EXPIRATION, InsuranceBatchJobs.OVERDUE_PAYMENTS ->
                        LocalDate.parse(request.period());
                case InsuranceBatchJobs.MONTHLY_SUMMARY -> YearMonth.parse(request.period()).atDay(1);
                default -> throw badRequest("Choose a listed batch job.");
            };
        } catch (DateTimeParseException invalidDate) {
            throw badRequest("Enter a valid processing date or month.");
        }
        if (period.isAfter(today) || period.getYear() < 1) {
            throw badRequest("Choose a processing date on or before today.");
        }
        try {
            return command.launch(request.job(), period);
        } catch (IllegalStateException failure) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "The batch job did not complete. Check the application log before rerunning it.", failure);
        }
    }

    record BatchRequest(String job, String period) {}

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
