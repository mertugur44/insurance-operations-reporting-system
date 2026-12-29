package com.insuranceops.main;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("oracle")
@Transactional
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class InsuranceWorkspaceTest {
    private MockMvc mvc;

    @Autowired
    void configureMvc(WebApplicationContext context) {
        mvc = SecuredMvc.administrator(context);
    }
    @Autowired private JdbcTemplate jdbc;

    @Test
    void searchesAndPaginatesTheSameOracleCustomersAcrossStableSorts() throws Exception {
        for (String name : new String[]{"WorkspaceTest Deniz", "WorkspaceTest Ece", "WorkspaceTest Ada"}) {
            mvc.perform(post("/api/customers").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"fullName\":\"" + name + "\"}")).andExpect(status().isCreated());
        }
        mvc.perform(get("/api/workspace/customers").param("q", "workspacetest")
                        .param("sort", "full_name").param("direction", "asc").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.rows[0].FULL_NAME").value("WorkspaceTest Ada"))
                .andExpect(jsonPath("$.rows[1].FULL_NAME").value("WorkspaceTest Deniz"));
        mvc.perform(get("/api/workspace/customers").param("q", "workspacetest").param("page", "1")
                        .param("sort", "full_name").param("direction", "asc").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rows.length()").value(1))
                .andExpect(jsonPath("$.rows[0].FULL_NAME").value("WorkspaceTest Ece"));
        mvc.perform(get("/api/workspace/customers").param("sort", "legacy_customer_id"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/workspace/customers").param("size", "101"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void readsDashboardAndFiltersStoredMonthlySummaries() throws Exception {
        jdbc.update("DELETE FROM monthly_insurance_summary WHERE month_start = DATE '2002-02-01'");
        jdbc.update("""
                INSERT INTO monthly_insurance_summary (
                    month_start, product_type, currency_code, policy_count, premium_total,
                    payment_due_count, payment_due_total, payment_paid_count, payment_paid_total, claim_count, claim_total
                ) VALUES (DATE '2002-02-01', 'HOME', 'TRY', 3, 2100, 2, 400, 1, 200, 1, 150)
                """);
        mvc.perform(get("/api/workspace/dashboard")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.IN_FORCE", greaterThanOrEqualTo(0)))
                .andExpect(jsonPath("$.issues").isArray()).andExpect(jsonPath("$.recent").isArray())
                .andExpect(jsonPath("$.from").isString()).andExpect(jsonPath("$.to").isString());
        mvc.perform(get("/api/workspace/monthly").param("from", "2002-02-01").param("to", "2002-02-28")
                        .param("product", "HOME"))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].POLICY_COUNT").value(3))
                .andExpect(jsonPath("$[0].PREMIUM_TOTAL").value(2100));
        mvc.perform(get("/api/workspace/monthly").param("from", "2002-02-02").param("to", "2002-02-28"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get("/api/workspace/monthly").param("from", "2002-02-01").param("to", "2002-02-28")
                        .param("product", "VEHICLE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void showsLatestExecutionAndWrittenRowsAfterManualRun() throws Exception {
        var result = mvc.perform(post("/api/workspace/batch").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"job\":\"overdue-payments\",\"period\":\"1800-01-01\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.rowsWritten.mark-overdue-payments").value(0)).andReturn();
        Number execution = com.jayway.jsonpath.JsonPath.read(result.getResponse().getContentAsString(), "$.executionId");
        org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("""
                SELECT actor FROM operation_audit WHERE record_id = ? AND action_name = 'BATCH:mark-overdue-payments'
                """, String.class, execution.longValue())).isEqualTo("test-admin");
        mvc.perform(get("/api/workspace/batch")).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.job == 'overdue-payments')].status").value("COMPLETED"))
                .andExpect(jsonPath("$[?(@.job == 'overdue-payments')].rowsWritten").value(0))
                .andExpect(jsonPath("$[?(@.job == 'overdue-payments')].startedAt").exists());
    }

    @Test
    void rejectsInvalidBatchLaunchesBeforeStartingAJob() throws Exception {
        for (String body : new String[]{
                "{\"job\":\"unknown\",\"period\":\"2002-02\"}",
                "{\"job\":\"monthly-summary\",\"period\":\"2002-02-10\"}",
                "{\"job\":\"policy-expiration\",\"period\":\"9999-01-01\"}"}) {
            mvc.perform(post("/api/workspace/batch").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest());
        }
    }
}
