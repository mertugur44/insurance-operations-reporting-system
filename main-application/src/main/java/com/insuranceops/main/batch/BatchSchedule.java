package com.insuranceops.main.batch;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import static com.insuranceops.main.batch.InsuranceBatchJobs.*;

@Component
@Profile("oracle")
@ConditionalOnProperty(name = "serve")
@ConditionalOnProperty(name = "insurance.schedule.enabled", havingValue = "true")
@EnableScheduling
class BatchSchedule {
    private static final Logger LOG = LoggerFactory.getLogger(BatchSchedule.class);
    static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
    private final BatchCommand command;
    private final JdbcClient jdbc;
    private final List<Schedule> schedules;
    private final Clock clock;

    @Autowired
    BatchSchedule(BatchCommand command, JdbcClient jdbc,
                  @Value("${insurance.schedule.policy-time}") String policy,
                  @Value("${insurance.schedule.payments-time}") String payments,
                  @Value("${insurance.schedule.monthly-time}") String monthly) {
        this(command, jdbc, policy, payments, monthly, Clock.system(ISTANBUL));
    }

    BatchSchedule(BatchCommand command, JdbcClient jdbc, String policy, String payments, String monthly, Clock clock) {
        this.command = command;
        this.jdbc = jdbc;
        this.clock = clock.withZone(ISTANBUL);
        schedules = List.of(new Schedule(POLICY_EXPIRATION, LocalTime.parse(policy)),
                new Schedule(OVERDUE_PAYMENTS, LocalTime.parse(payments)),
                new Schedule(MONTHLY_SUMMARY, LocalTime.parse(monthly)));
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "0 * * * * *", zone = "Europe/Istanbul")
    synchronized void runDueJobs() {
        var now = ZonedDateTime.now(clock);
        for (var schedule : schedules) {
            try {
                catchUp(schedule, schedule.latestDue(now));
            } catch (RuntimeException failure) {
                LOG.error("Scheduled job {} failed. The period remains pending.", schedule.name(), failure);
            }
        }
    }

    private void catchUp(Schedule schedule, LocalDate latest) {
        String name = schedule.name();
        // First activation starts at the most recent due period. Subsequent starts resume the saved cursor.
        jdbc.sql("UPDATE batch_schedule SET next_period = :latest WHERE job_name = :name AND next_period IS NULL")
                .param("latest", latest).param("name", name).update();
        var period = jdbc.sql("SELECT next_period FROM batch_schedule WHERE job_name = :name")
                .param("name", name).query(LocalDate.class).single();
        while (!period.isAfter(latest)) {
            command.scheduled(name, period);
            var next = schedule.next(period);
            int advanced = jdbc.sql("""
                    UPDATE batch_schedule SET next_period = :next
                    WHERE job_name = :name AND next_period = :period
                    """).param("next", next).param("name", name).param("period", period).update();
            if (advanced == 0) return;
            period = next;
        }
    }

    private record Schedule(String name, LocalTime time) {
        LocalDate latestDue(ZonedDateTime now) {
            var day = now.toLocalDate();
            if (now.toLocalTime().isBefore(time)) day = day.minusDays(1);
            return MONTHLY_SUMMARY.equals(name) ? day.withDayOfMonth(1).minusMonths(1) : day;
        }

        LocalDate next(LocalDate period) {
            return MONTHLY_SUMMARY.equals(name) ? period.plusMonths(1) : period.plusDays(1);
        }
    }
}
