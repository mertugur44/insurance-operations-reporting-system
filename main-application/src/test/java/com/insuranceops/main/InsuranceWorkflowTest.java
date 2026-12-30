package com.insuranceops.main;

import java.util.Locale;
import java.util.UUID;

import com.insuranceops.legacy.LegacySoapServiceApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("oracle")
@Transactional
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class InsuranceWorkflowTest {
    private static final String COVERAGE = """
            {"coverageStartOn":"2025-01-01","coverageEndOn":"2026-01-01"}
            """;
    private static ConfigurableApplicationContext legacy;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;

    @DynamicPropertySource
    static void legacyEndpoint(DynamicPropertyRegistry properties) {
        legacy = new SpringApplicationBuilder(LegacySoapServiceApplication.class)
                .web(WebApplicationType.SERVLET)
                .run("--server.address=127.0.0.1", "--server.port=0");
        int port = ((WebServerApplicationContext) legacy).getWebServer().getPort();
        properties.add("legacy.soap.uri", () -> "http://127.0.0.1:" + port + "/ws");
    }

    @AfterAll
    static void stopLegacy() {
        if (legacy != null) {
            legacy.close();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"vehicle", "home"})
    void completesTheWorkflow(String product) throws Exception {
        long customer = create("/api/customers", """
                {"fullName":"Phase Four Customer","email":"phase4@example.test"}
                """);
        long quote = createQuote(customer, product);
        double expectedPremium = product.equals("vehicle") ? 8437.50 : 5425.00;
        int insuredValue = product.equals("vehicle") ? 250000 : 1000000;
        int ageYears = product.equals("vehicle") ? 10 : 30;
        mvc.perform(get("/api/quotes/{id}", quote)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OFFERED"))
                .andExpect(jsonPath("$.premiumAmount").value(expectedPremium))
                .andExpect(jsonPath("$.insuredValue").value(insuredValue))
                .andExpect(jsonPath("$.ageYears").value(ageYears))
                .andExpect(product.equals("vehicle")
                        ? jsonPath("$.previousClaims").value(2)
                        : jsonPath("$.locationRisk").value("HIGH"));

        long policy = create("/api/quotes/" + quote + "/accept", COVERAGE);
        mvc.perform(get("/api/policies/{id}", policy)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.coverageStartOn").value("2025-01-01"))
                .andExpect(jsonPath("$.coverageEndOn").value("2026-01-01"));
        mvc.perform(get("/api/quotes/{id}", quote)).andExpect(jsonPath("$.status").value("ACCEPTED"));

        long payment = create("/api/policies/" + policy + "/payments", """
                {"amount":500.00,"dueOn":"2025-01-15"}
                """);
        mvc.perform(post("/api/payments/{id}/pay", payment)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"))
                .andExpect(jsonPath("$.paidAt").isNotEmpty());
        mvc.perform(get("/api/payments/{id}", payment)).andExpect(jsonPath("$.policyId").value(policy));

        long claim = create("/api/policies/" + policy + "/claims", """
                {"incidentOn":"2025-02-12","reportedOn":"2025-02-13","claimedAmount":750.00}
                """);
        mvc.perform(post("/api/claims/{id}/decision", claim).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        mvc.perform(get("/api/claims/{id}", claim)).andExpect(jsonPath("$.policyId").value(policy));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM claim WHERE policy_id = ?", Integer.class, policy))
                .isEqualTo(1);
    }

    @Test
    void rejectsBadInputAndMissingParents() throws Exception {
        mvc.perform(post("/api/customers").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fullName\":\" \",\"email\":\"not-an-email\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/customers/{id}/homes", Long.MAX_VALUE).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressLine\":\"Test Street\",\"city\":\"Sample City\"}"))
                .andExpect(status().isNotFound());
        long customer = create("/api/customers", "{\"fullName\":\"Input Test Customer\"}");
        long home = create("/api/customers/" + customer + "/homes",
                "{\"addressLine\":\"Test Street\",\"city\":\"Sample City\"}");
        mvc.perform(post("/api/homes/{id}/quotes", home).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"insuredValue":1000000,"ageYears":3.5,"locationRisk":"HIGH","currencyCode":"TRY"}
                                """))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/homes/{id}/quotes", home).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"insuredValue":1000000,"ageYears":3,"locationRisk":"HIGH","currencyCode":"ZZZ"}
                                """))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsExpiredOffersEvenBeforeTheNightlyJob() throws Exception {
        long customer = create("/api/customers", "{\"fullName\":\"Offer validity test\"}");
        long expired = createQuote(customer, "vehicle");
        jdbc.update("UPDATE quote SET created_at = SYSTIMESTAMP - INTERVAL '46' DAY WHERE id = ?", expired);
        mvc.perform(post("/api/quotes/{id}/accept", expired).contentType(MediaType.APPLICATION_JSON).content(COVERAGE))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM policy WHERE quote_id = ?", Integer.class, expired))
                .isZero();
        long valid = createQuote(customer, "vehicle");
        jdbc.update("UPDATE quote SET created_at = SYSTIMESTAMP - INTERVAL '45' DAY WHERE id = ?", valid);
        mvc.perform(post("/api/quotes/{id}/accept", valid).contentType(MediaType.APPLICATION_JSON).content(COVERAGE))
                .andExpect(status().isCreated());
    }

    @Test
    void rejectsInvalidTransitionsAndPreservesTheIssuedPolicy() throws Exception {
        long customer = create("/api/customers", "{\"fullName\":\"Transition Test Customer\"}");
        long quote = createQuote(customer, "vehicle");
        mvc.perform(post("/api/quotes/{id}/accept", quote).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"coverageStartOn":"2025-01-01","coverageEndOn":"2025-01-01"}
                                """))
                .andExpect(status().isBadRequest());
        long policy = create("/api/quotes/" + quote + "/accept", COVERAGE);
        mvc.perform(post("/api/quotes/{id}/accept", quote).contentType(MediaType.APPLICATION_JSON).content(COVERAGE))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM policy WHERE quote_id = ?", Integer.class, quote))
                .isEqualTo(1);

        mvc.perform(post("/api/policies/{id}/payments", policy).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":8437.51,\"dueOn\":\"2025-01-15\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/policies/{id}/claims", policy).contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"incidentOn":"2026-01-01","reportedOn":"2026-01-02","claimedAmount":50.00}
                                """))
                .andExpect(status().isConflict());
        long payment = create("/api/policies/" + policy + "/payments", """
                {"amount":500.00,"dueOn":"2025-01-15"}
                """);
        mvc.perform(post("/api/policies/{id}/payments", policy).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":7937.51,\"dueOn\":\"2025-01-16\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/payments/{id}/pay", payment)).andExpect(status().isOk());
        mvc.perform(post("/api/payments/{id}/pay", payment)).andExpect(status().isConflict());
        long claim = create("/api/policies/" + policy + "/claims", """
                {"incidentOn":"2025-02-12","reportedOn":"2025-02-13","claimedAmount":750.00}
                """);
        String decision = "{\"status\":\"REJECTED\"}";
        mvc.perform(post("/api/claims/{id}/decision", claim).contentType(MediaType.APPLICATION_JSON).content(decision))
                .andExpect(status().isOk());
        mvc.perform(post("/api/claims/{id}/decision", claim).contentType(MediaType.APPLICATION_JSON).content(decision))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/policies/{id}/cancel", policy)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/policies/{id}/cancel", policy)).andExpect(status().isConflict());
        mvc.perform(post("/api/policies/{id}/payments", policy).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":500.00,\"dueOn\":\"2025-01-15\"}"))
                .andExpect(status().isConflict());
    }

    @Test
    void expiredPolicyAllowsExistingOverduePaymentsAndCoveredClaims() throws Exception {
        long customer = create("/api/customers", "{\"fullName\":\"Expired Policy Test Customer\"}");
        long quote = createQuote(customer, "vehicle");
        long policy = create("/api/quotes/" + quote + "/accept", COVERAGE);
        long payment = create("/api/policies/" + policy + "/payments", """
                {"amount":500.00,"dueOn":"2025-01-15"}
                """);
        jdbc.update("UPDATE policy SET status = 'EXPIRED' WHERE id = ?", policy);
        jdbc.update("UPDATE payment SET status = 'OVERDUE' WHERE id = ?", payment);
        mvc.perform(get("/api/policies/{id}", policy)).andExpect(jsonPath("$.status").value("EXPIRED"));
        mvc.perform(get("/api/payments/{id}", payment)).andExpect(jsonPath("$.status").value("OVERDUE"));
        mvc.perform(post("/api/payments/{id}/pay", payment)).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));
        create("/api/policies/" + policy + "/claims", """
                {"incidentOn":"2025-12-31","reportedOn":"2026-01-02","claimedAmount":50.00}
                """);
    }

    @Test
    void importsAndReusesTheValidatedSoapCustomer() throws Exception {
        String first = mvc.perform(post("/api/customers/import/1001"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("Deniz Kaya"))
                .andReturn().getResponse().getContentAsString();
        Number customer = JsonPath.read(first, "$.id");
        mvc.perform(post("/api/customers/import/1001")).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(customer.longValue()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM customer WHERE legacy_customer_id = 1001", Integer.class))
                .isEqualTo(1);
        mvc.perform(post("/api/customers/import/9999")).andExpect(status().isNotFound());
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void failedIssuanceRollsBackQuoteAcceptance() throws Exception {
        long customer = create("/api/customers", "{\"fullName\":\"Rollback Test Customer\"}");
        try {
            long quote = createQuote(customer, "vehicle");
            jdbc.update("""
                    INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on)
                    VALUES (?, ?, DATE '2025-01-01', DATE '2026-01-01')
                    """, quote, "TEST-" + quote);
            mvc.perform(post("/api/quotes/{id}/accept", quote).contentType(MediaType.APPLICATION_JSON).content(COVERAGE))
                    .andExpect(status().isConflict());
            mvc.perform(get("/api/quotes/{id}", quote)).andExpect(jsonPath("$.status").value("OFFERED"));
        } finally {
            jdbc.update("""
                    DELETE FROM policy WHERE quote_id IN (
                        SELECT q.id FROM quote q JOIN vehicle v ON v.id = q.vehicle_id WHERE v.customer_id = ?
                    )
                    """, customer);
            jdbc.update("DELETE FROM quote WHERE vehicle_id IN (SELECT id FROM vehicle WHERE customer_id = ?)", customer);
            jdbc.update("DELETE FROM vehicle WHERE customer_id = ?", customer);
            jdbc.update("DELETE FROM customer WHERE id = ?", customer);
        }
    }

    private long createQuote(long customer, String product) throws Exception {
        if (product.equals("vehicle")) {
            String vin = UUID.randomUUID().toString().replace("-", "").substring(0, 17).toUpperCase(Locale.ROOT);
            long vehicle = create("/api/customers/" + customer + "/vehicles",
                    """
                    {"vin":"%s","make":"Sample","model":"Car"}
                    """.formatted(vin));
            return create("/api/vehicles/" + vehicle + "/quotes", """
                    {"insuredValue":250000,"ageYears":10,"previousClaims":2,"currencyCode":"TRY"}
                    """);
        }
        long home = create("/api/customers/" + customer + "/homes",
                "{\"addressLine\":\"Test Street\",\"city\":\"Sample City\"}");
        return create("/api/homes/" + home + "/quotes", """
                {"insuredValue":1000000,"ageYears":30,"locationRisk":"HIGH","currencyCode":"TRY"}
                """);
    }

    private long create(String path, String body) throws Exception {
        var result = mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andExpect(header().exists("Location")).andReturn();
        return JsonPath.<Number>read(result.getResponse().getContentAsString(), "$.id").longValue();
    }
}
