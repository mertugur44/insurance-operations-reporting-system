package com.insuranceops.main.batch;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static com.insuranceops.main.batch.InsuranceBatchJobs.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("oracle")
@EnabledIfSystemProperty(named = "batch.tests", matches = "true")
class BatchScheduleTest {
    @Autowired private JdbcClient jdbc;
    @Autowired private BatchCommand command;

    @Test
    @Transactional
    void catchesUpEachDayAndPreviousMonthAcrossRestartsWithoutDuplicates() {
        var first = LocalDate.of(2026, 12, 31);
        var mockCommand = mock(BatchCommand.class);
        jdbc.sql("UPDATE batch_schedule SET next_period = NULL").update();
        schedule(mockCommand, first, "01:00").runDueJobs();
        verify(mockCommand).scheduled(POLICY_EXPIRATION, first);
        verify(mockCommand).scheduled(OVERDUE_PAYMENTS, first.minusDays(1));
        verify(mockCommand).scheduled(MONTHLY_SUMMARY, first.withDayOfMonth(1).minusMonths(1));
        schedule(mockCommand, first, "01:59").runDueJobs();
        verifyNoMoreInteractions(mockCommand);

        var january = first.plusDays(1);
        schedule(mockCommand, january, "02:59").runDueJobs();
        verify(mockCommand).scheduled(POLICY_EXPIRATION, january);
        verify(mockCommand).scheduled(OVERDUE_PAYMENTS, first);
        verify(mockCommand).scheduled(OVERDUE_PAYMENTS, january);
        verifyNoMoreInteractions(mockCommand);
        schedule(mockCommand, january.plusDays(2), "03:00").runDueJobs();
        for (int i = 1; i <= 2; i++) {
            verify(mockCommand).scheduled(POLICY_EXPIRATION, january.plusDays(i));
            verify(mockCommand).scheduled(OVERDUE_PAYMENTS, january.plusDays(i));
        }
        verify(mockCommand).scheduled(MONTHLY_SUMMARY, first.withDayOfMonth(1));
        schedule(mockCommand, january.plusDays(2), "03:00").runDueJobs();
        verifyNoMoreInteractions(mockCommand);
    }

    @Test
    @Transactional
    void retainsFailedPeriodWhileOtherJobsAdvance() {
        var day = LocalDate.of(2026, 1, 1);
        var mockCommand = mock(BatchCommand.class);
        jdbc.sql("UPDATE batch_schedule SET next_period = NULL").update();
        doThrow(new IllegalStateException("Test failure")).doNothing().when(mockCommand).scheduled(POLICY_EXPIRATION, day);
        schedule(mockCommand, day, "03:00").runDueJobs();
        schedule(mockCommand, day, "03:01").runDueJobs();
        verify(mockCommand, times(2)).scheduled(POLICY_EXPIRATION, day);
        verify(mockCommand).scheduled(OVERDUE_PAYMENTS, day);
        verify(mockCommand).scheduled(MONTHLY_SUMMARY, day.minusMonths(1));
        verifyNoMoreInteractions(mockCommand);
    }

    @Test
    void springBatchKeepsOneScheduledInstanceAndAllowsManualReruns() {
        var day = LocalDate.of(1800, 1, 1).plusDays(Math.floorMod(UUID.randomUUID().hashCode(), 30000));
        command.scheduled(OVERDUE_PAYMENTS, day);
        command.scheduled(OVERDUE_PAYMENTS, day);
        var manual = command.launch(OVERDUE_PAYMENTS, day);
        var again = command.launch(OVERDUE_PAYMENTS, day);
        assertThat(again.executionId()).isNotEqualTo(manual.executionId());
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM batch_job_execution e
                JOIN batch_job_instance i ON i.job_instance_id = e.job_instance_id
                JOIN batch_job_execution_params p ON e.job_execution_id = p.job_execution_id
                WHERE i.job_name = :name AND p.parameter_name = 'period' AND p.parameter_value = :day
                  AND e.status = 'COMPLETED'
                """).param("name", OVERDUE_PAYMENTS).param("day", day.toString()).query(Integer.class).single()).isEqualTo(3);
    }

    private BatchSchedule schedule(BatchCommand command, LocalDate date, String time) {
        var instant = date.atTime(LocalTime.parse(time)).atZone(BatchSchedule.ISTANBUL).toInstant();
        return new BatchSchedule(command, jdbc, "01:00", "02:00", "03:00", Clock.fixed(instant, ZoneOffset.UTC));
    }
}
