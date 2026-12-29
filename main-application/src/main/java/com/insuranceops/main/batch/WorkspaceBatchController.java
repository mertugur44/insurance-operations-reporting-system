package com.insuranceops.main.batch;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@Profile("oracle")
@RestController
class WorkspaceBatchController {
    private final BatchCommand command;
    private final JdbcClient jdbc;

    WorkspaceBatchController(BatchCommand command, JdbcClient jdbc) {
        this.command = command;
        this.jdbc = jdbc;
    }

    @GetMapping("/api/workspace/batch")
    List<Execution> latest() {
        return jdbc.sql("""
                WITH latest AS (
                    SELECT i.job_name, e.job_execution_id, e.status, COALESCE(e.start_time, e.create_time) started,
                           ROW_NUMBER() OVER (PARTITION BY i.job_name ORDER BY e.job_execution_id DESC) position
                    FROM batch_job_instance i JOIN batch_job_execution e ON e.job_instance_id = i.job_instance_id
                    WHERE i.job_name IN ('policy-expiration', 'overdue-payments', 'monthly-summary')
                )
                SELECT l.job_name, l.started, l.status, COALESCE(SUM(s.write_count), 0) rows_written
                FROM latest l LEFT JOIN batch_step_execution s ON s.job_execution_id = l.job_execution_id
                WHERE l.position = 1 GROUP BY l.job_name, l.started, l.status
                ORDER BY l.job_name
                """).query((rs, row) -> new Execution(rs.getString("job_name"), rs.getTimestamp("started").toInstant(),
                        rs.getString("status"), rs.getLong("rows_written"))).list();
    }

    record Execution(String job, Instant startedAt, String status, long rowsWritten) {}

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
