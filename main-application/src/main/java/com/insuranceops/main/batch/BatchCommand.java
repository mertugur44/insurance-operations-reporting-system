package com.insuranceops.main.batch;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Map;
import java.util.UUID;

import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecutionException;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("oracle")
public class BatchCommand {
    private final JobOperator operator;
    private final Map<String, Job> jobs;

    BatchCommand(JobOperator operator, Map<String, Job> jobs) {
        this.operator = operator;
        this.jobs = jobs;
    }

    public void run(Environment options) {
        String name = options.getRequiredProperty("batch-job");
        LocalDate date = switch (name) {
            case InsuranceBatchJobs.POLICY_EXPIRATION, InsuranceBatchJobs.OVERDUE_PAYMENTS ->
                    LocalDate.parse(options.getRequiredProperty("as-of"));
            case InsuranceBatchJobs.MONTHLY_SUMMARY ->
                    YearMonth.parse(options.getRequiredProperty("month")).atDay(1);
            default -> throw new IllegalArgumentException("Unknown batch job: " + name);
        };
        launch(name, date);
    }

    public void runMonthlySummary(YearMonth month) {
        launch(InsuranceBatchJobs.MONTHLY_SUMMARY, month.atDay(1));
    }

    BatchResult launch(String name, LocalDate date) {
        var parameters = new JobParametersBuilder().addLocalDate(InsuranceBatchJobs.PERIOD, date)
                .addString("runId", UUID.randomUUID().toString()).toJobParameters();
        try {
            var execution = operator.start(jobs.get(name), parameters);
            if (execution.getStatus() != BatchStatus.COMPLETED) {
                throw new IllegalStateException("Batch execution " + execution.getId() + " ended with "
                        + execution.getStatus() + ": " + execution.getExitStatus().getExitDescription());
            }
            System.out.printf("Batch %s completed (execution %d)%n", name, execution.getId());
            for (var step : execution.getStepExecutions()) {
                System.out.printf("  %s: %d rows written%n", step.getStepName(), step.getWriteCount());
            }
            return new BatchResult(execution.getId(), execution.getStepExecutions().stream()
                    .collect(java.util.stream.Collectors.toMap(step -> step.getStepName(), step -> step.getWriteCount())));
        } catch (JobExecutionException error) {
            throw new IllegalStateException("Could not launch batch job " + name, error);
        }
    }

    record BatchResult(long executionId, Map<String, Long> rowsWritten) {}
}
