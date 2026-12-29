package com.insuranceops.main.batch;

import java.time.LocalDate;
import java.util.function.ToIntFunction;

import com.insuranceops.main.audit.AuditLog;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.InvalidJobParametersException;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration(proxyBeanMethods = false)
@Profile("oracle")
class InsuranceBatchJobs {
    static final String POLICY_EXPIRATION = "policy-expiration";
    static final String OVERDUE_PAYMENTS = "overdue-payments";
    static final String MONTHLY_SUMMARY = "monthly-summary";
    static final String PERIOD = "period";

    private final JobRepository jobs;
    private final PlatformTransactionManager transactions;
    private final BatchOperationsRepository operations;
    private final AuditLog audit;

    InsuranceBatchJobs(JobRepository jobs, PlatformTransactionManager transactions,
                       BatchOperationsRepository operations, AuditLog audit) {
        this.audit = audit;
        this.jobs = jobs;
        this.transactions = transactions;
        this.operations = operations;
    }

    @Bean(POLICY_EXPIRATION)
    Job policyExpiration() {
        return job(POLICY_EXPIRATION)
                .start(step("expire-policies", operations::expirePolicies))
                .next(step("record-expiration-candidates", operations::recordUpcomingExpirations))
                .next(step("expire-quotes", operations::expireQuotes))
                .build();
    }

    @Bean(OVERDUE_PAYMENTS)
    Job overduePayments() {
        return job(OVERDUE_PAYMENTS).start(step("mark-overdue-payments", operations::markOverduePayments)).build();
    }

    @Bean(MONTHLY_SUMMARY)
    Job monthlySummary() {
        return job(MONTHLY_SUMMARY).start(step("rebuild-monthly-summary", operations::rebuildMonthlySummary)).build();
    }

    private JobBuilder job(String name) {
        return new JobBuilder(name, jobs).validator(parameters -> {
            var date = parameters.getLocalDate(PERIOD);
            if (date == null || date.getYear() < 1 || date.getYear() > 9999) {
                throw new InvalidJobParametersException("A valid Oracle period date is required");
            }
            if (MONTHLY_SUMMARY.equals(name) && date.getDayOfMonth() != 1) {
                throw new InvalidJobParametersException("A monthly period must begin on the first day of the month");
            }
            LocalDate upperBoundary = switch (name) {
                case POLICY_EXPIRATION -> date.plusDays(BatchOperationsRepository.EXPIRATION_WINDOW_DAYS + 1);
                case MONTHLY_SUMMARY -> date.plusMonths(1);
                default -> date;
            };
            if (upperBoundary.getYear() > 9999) {
                throw new InvalidJobParametersException("The job's date window exceeds Oracle's supported range");
            }
        });
    }

    private Step step(String name, ToIntFunction<LocalDate> operation) {
        return new StepBuilder(name, jobs).tasklet((contribution, chunkContext) -> {
            var execution = contribution.getStepExecution().getJobExecution();
            var period = execution.getJobParameters().getLocalDate(PERIOD);
            contribution.incrementWriteCount(operation.applyAsInt(period));
            audit.record("BATCH:" + name, execution.getId(), "STARTED", "COMPLETED");
            return RepeatStatus.FINISHED;
        }, transactions).build();
    }
}
