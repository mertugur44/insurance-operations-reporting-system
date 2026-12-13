package com.insuranceops.main;

import java.util.Locale;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;

@SpringBootApplication
public class MainApplication {
    public static void main(String[] args) {
        try (var context = new SpringApplicationBuilder(MainApplication.class)
                .web(WebApplicationType.NONE)
                .run(args)) {
            long customerId = context.getEnvironment().getRequiredProperty("customer-id", Long.class);
            var customer = context.getBean(CustomerSoapClient.class).getCustomer(customerId);
            System.out.printf(Locale.ROOT, "Customer %d: %s%n", customer.id(), customer.fullName());
        }
    }
}
