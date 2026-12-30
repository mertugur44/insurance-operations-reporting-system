package com.insuranceops.main;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@ActiveProfiles("oracle")
@Transactional
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class AccessTest {
    @Autowired private JdbcClient jdbc;
    @Autowired private BCryptPasswordEncoder encoder;
    private MockMvc mvc;

    @Autowired
    void setup(WebApplicationContext context) {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void authenticatesAgainstOracleAndInvalidatesSessionOnLogout() throws Exception {
        String username = UUID.randomUUID().toString();
        String password = UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO app_user VALUES (?, ?, 'OPERATIONS')").params(username, encoder.encode(password)).update();
        mvc.perform(post("/login").with(csrf()).param("username", username).param("password", UUID.randomUUID().toString()))
                .andExpect(redirectedUrl("/login.html?error"));
        var result = mvc.perform(post("/login").with(csrf()).param("username", username).param("password", password))
                .andExpect(redirectedUrl("/")).andReturn();
        var session = (MockHttpSession) result.getRequest().getSession(false);
        mvc.perform(get("/api/session").session(session)).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("OPERATIONS")).andExpect(jsonPath("$.username").value(username));
        mvc.perform(post("/logout").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/logout").session(session).with(csrf())).andExpect(redirectedUrl("/login.html"));
        mvc.perform(get("/api/session")).andExpect(status().isUnauthorized());
    }

    @Test
    void protectsApiAndRejectsMissingOrInvalidCsrfTokens() throws Exception {
        mvc.perform(get("/api/workspace/customers")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/customers").with(csrf())).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/customers").with(user("test").roles("OPERATIONS"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/customers").with(user("test").roles("ADMIN")).with(csrf().useInvalidToken()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/")).andExpect(status().is3xxRedirection());
    }

    @Test
    void restrictsOpenApiAndSwaggerToAdministrators() throws Exception {
        for (String path : new String[]{"/v3/api-docs", "/v3/api-docs/swagger-config", "/swagger-ui/index.html"}) {
            mvc.perform(get(path)).andExpect(status().is3xxRedirection());
            mvc.perform(get(path).with(user("test").roles("OPERATIONS"))).andExpect(status().isForbidden());
            mvc.perform(get(path).with(user("test").roles("CLAIMS"))).andExpect(status().isForbidden());
        }
        mvc.perform(get("/v3/api-docs").with(user("test").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/customers']").exists())
                .andExpect(jsonPath("$.paths['/csrf']").doesNotExist());
        mvc.perform(get("/swagger-ui/index.html").with(user("test").roles("ADMIN"))).andExpect(status().isOk());
    }

    @Test
    void operationsCanCreateCustomersButCannotDecideClaimsOrRunJobs() throws Exception {
        var user = user("test").roles("OPERATIONS");
        mvc.perform(post("/api/customers").with(user).with(csrf()).contentType("application/json")
                .content("{\"fullName\":\"Operations test\"}")).andExpect(status().isCreated());
        mvc.perform(post("/api/claims/1/decision").with(user).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/workspace/batch").with(user).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/api/audit").with(user)).andExpect(status().isForbidden());
    }

    @Test
    void specialistsCanReviewClaimsButCannotChangePoliciesOrPayments() throws Exception {
        var user = user("test").roles("CLAIMS");
        mvc.perform(get("/api/workspace/claims").with(user)).andExpect(status().isOk());
        mvc.perform(post("/api/claims/1/decision").with(user).with(csrf()).contentType("application/json")
                .content("{\"status\":\"REJECTED\"}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/policies/1/cancel").with(user).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/payments/1/pay").with(user).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/api/workspace/customers").with(user)).andExpect(status().isForbidden());
        mvc.perform(get("/api/audit").with(user)).andExpect(status().isForbidden());
    }

    @Test
    void specialistDecidesAnOpenClaimAndAdminCanInspectTheTransition() throws Exception {
        String name = UUID.randomUUID().toString();
        jdbc.sql("INSERT INTO customer (full_name) VALUES (?)").param(name).update();
        var customerId = jdbc.sql("SELECT id FROM customer WHERE full_name = ?").param(name).query(Long.class).single();
        jdbc.sql("INSERT INTO home (customer_id, address_line, city) VALUES (?, 'Sample', 'Sample')")
                .param(customerId).update();
        jdbc.sql("""
                INSERT INTO quote (home_id, premium_amount, currency_code, status)
                SELECT id, 100, 'TRY', 'ACCEPTED' FROM home WHERE customer_id = ?
                """).param(customerId).update();
        String number = UUID.randomUUID().toString();
        jdbc.sql("""
                INSERT INTO policy (quote_id, policy_number, coverage_start_on, coverage_end_on)
                SELECT q.id, ?, DATE '2025-01-01', DATE '2026-01-01'
                FROM quote q JOIN home h ON q.home_id = h.id WHERE h.customer_id = ?
                """).params(number, customerId).update();
        jdbc.sql("""
                INSERT INTO claim (policy_id, incident_on, reported_on, claimed_amount)
                SELECT id, DATE '2025-01-02', DATE '2025-01-03', 50 FROM policy WHERE policy_number = ?
                """).param(number).update();
        long id = jdbc.sql("""
                SELECT c.id FROM claim c JOIN policy p ON c.policy_id = p.id WHERE p.policy_number = ?
                """).param(number).query(Long.class).single();
        mvc.perform(post("/api/claims/{id}/decision", id).with(user("expert").roles("CLAIMS")).with(csrf())
                        .contentType("application/json").content("{\"status\":\"APPROVED\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        mvc.perform(get("/api/audit").with(user("admin").roles("ADMIN"))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].actor").value("expert")).andExpect(jsonPath("$[0].recordId").value(id))
                .andExpect(jsonPath("$[0].oldStatus").value("OPEN")).andExpect(jsonPath("$[0].newStatus").value("APPROVED"));
    }

    @Test
    void oracleRejectsDirectAuditChanges() {
        jdbc.sql("""
                INSERT INTO operation_audit (actor, action_name, record_id, old_status, new_status)
                VALUES ('test', 'TEST', 0, 'OPEN', 'APPROVED')
                """).update();
        for (String sql : java.util.List.of("DELETE FROM operation_audit WHERE record_id = 0",
                "UPDATE operation_audit SET actor = 'other' WHERE record_id = 0")) {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.sql(sql).update())
                    .hasMessageContaining("ORA-20001");
        }
    }

    @Test
    void administratorReadsAuditButCannotChangeIt() throws Exception {
        var user = user("test").roles("ADMIN");
        mvc.perform(get("/api/audit").with(user)).andExpect(status().isOk()).andExpect(jsonPath("$").isArray());
        mvc.perform(delete("/api/audit/1").with(user).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(put("/api/audit/1").with(user).with(csrf())).andExpect(status().isNotFound());
    }
}
