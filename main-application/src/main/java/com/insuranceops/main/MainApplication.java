package com.insuranceops.main;

import java.math.BigDecimal;
import java.util.Locale;

import com.insuranceops.main.batch.BatchCommand;
import com.insuranceops.main.demo.DemoDataCommand;
import com.insuranceops.main.security.DemoUsers;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class MainApplication {
    public static void main(String[] args) {
        var arguments = new DefaultApplicationArguments(args);
        if (arguments.containsOption("serve")) {
            new SpringApplicationBuilder(MainApplication.class)
                    .web(WebApplicationType.SERVLET)
                    .profiles("oracle")
                    .properties("server.address=127.0.0.1")
                    .run(args);
            return;
        }

        boolean batch = arguments.containsOption("batch-job");
        boolean demo = arguments.containsOption("demo-data");
        var application = new SpringApplicationBuilder(MainApplication.class).web(WebApplicationType.NONE);
        boolean users = arguments.containsOption("demo-users");
        if (batch || demo || users) {
            application.profiles("oracle");
        }
        try (var context = application.run(args)) {
            var environment = context.getEnvironment();
            if (users) {
                context.getBean(DemoUsers.class).create();
                return;
            }
            if (demo) {
                context.getBean(DemoDataCommand.class).run(environment);
                return;
            }
            if (batch) {
                context.getBean(BatchCommand.class).run(environment);
                return;
            }
            String premiumProduct = environment.getProperty("premium");
            if (premiumProduct != null) {
                printPremium(context, premiumProduct);
                return;
            }

            long customerId = environment.getRequiredProperty("customer-id", Long.class);
            var customer = context.getBean(CustomerSoapClient.class).getCustomer(customerId);
            System.out.printf(Locale.ROOT, "Customer %d: %s%n", customer.id(), customer.fullName());
        }
    }

    private static void printPremium(ConfigurableApplicationContext context, String product) {
        var environment = context.getEnvironment();
        if (!environment.matchesProfiles("oracle")) {
            throw new IllegalArgumentException("Premium calculation requires the oracle profile");
        }

        var calculator = context.getBean(PremiumCalculator.class);
        var insuredValue = environment.getRequiredProperty("insured-value", BigDecimal.class);
        int ageYears = environment.getRequiredProperty("age-years", Integer.class);
        BigDecimal premium = switch (product) {
            case "vehicle" -> calculator.calculateVehicle(insuredValue, ageYears,
                    environment.getRequiredProperty("previous-claims", Integer.class));
            case "home" -> calculator.calculateHome(insuredValue, ageYears,
                    environment.getRequiredProperty("location-risk"));
            default -> throw new IllegalArgumentException("Premium product must be vehicle or home");
        };
        System.out.printf(Locale.ROOT, "Premium: %.2f%n", premium);
    }
}
