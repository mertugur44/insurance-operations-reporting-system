package com.insuranceops.main.demo;

import java.time.LocalDate;
import java.time.ZoneId;

import com.insuranceops.main.batch.BatchCommand;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

@Component
@Profile("oracle")
public class DemoDataCommand {
    private final DemoDataGenerator generator;
    private final BatchCommand batch;

    DemoDataCommand(DemoDataGenerator generator, BatchCommand batch) {
        this.generator = generator;
        this.batch = batch;
    }

    public void run(Environment options) {
        String requested = options.getProperty("as-of");
        var result = generator.seed(requested == null
                ? LocalDate.now(ZoneId.of("Europe/Istanbul")) : LocalDate.parse(requested));
        System.out.printf("Demo dataset %s (as of %s).%n",
                result.inserted() ? "created" : "already exists", result.asOf());

        // Launch after the seed transaction commits so Spring Batch can read the dataset and record its own history.
        for (var month = result.firstMonth(); !month.isAfter(result.lastMonth()); month = month.plusMonths(1)) {
            batch.runMonthlySummary(month);
        }
        System.out.printf("Demo report range: %s to %s%n", result.firstMonth().atDay(1), result.lastMonth().atEndOfMonth());
    }
}
