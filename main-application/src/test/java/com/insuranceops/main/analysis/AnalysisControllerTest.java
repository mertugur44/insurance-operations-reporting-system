package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import com.insuranceops.main.reporting.AnalysisData;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisOrchestratorTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class AnalysisControllerTest {
    @Test
    void streamsRequiredPortfolioComparisonEvenWhenNeitherAgentSelectsIt() throws Exception {
        var configuration = mock(AnalysisModel.class);
        var data = mock(AnalysisData.class);
        var chat = mock(ChatModel.class);
        when(configuration.available()).thenReturn(Optional.of(chat));
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(
                premium(Product.VEHICLE, "TRY", "12345.67"), premium(Product.HOME, "TRY", "5432.10"),
                new Value(Metric.POLICIES, Product.HOME, "TRY", FROM, TO, BigDecimal.TEN),
                premium(Product.VEHICLE, "USD", "800.00")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")),
                answer("{\"supported\":true,\"findings\":[\"F3\"]}")).thenAnswer(invocation -> {
                    assertThat(invocation.<Prompt>getArgument(0).getUserMessage().getText())
                            .contains("12345.67", "5432.10", "6913.57");
                    return answer("{\"highlights\":[1],\"priorities\":[1]}");
                });
        var controller = new AnalysisController(
                new AnalysisOrchestrator(configuration, new OperationsAnalysisAgent(data), new ReportingAgent()));
        try {
            var mvc = MockMvcBuilders.standaloneSetup(controller).build();
            var async = mvc.perform(post("/api/analysis").contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"question":"Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.",
                                     "from":"2026-11-01","to":"2026-11-30"}
                                    """))
                    .andExpect(request().asyncStarted()).andReturn();
            var response = mvc.perform(asyncDispatch(async)).andExpect(status().isOk()).andReturn().getResponse();
            var result = response.getContentAsString().lines().filter(line -> line.startsWith("data:"))
                    .map(line -> AnalysisModel.JSON.readTree(line.substring(5)))
                    .filter(event -> event.has("status")).findFirst().orElseThrow();
            assertThat(result.path("status").asString()).isEqualTo("COMPLETED");
            assertThat(result.path("findings").size()).isEqualTo(2);
            var comparison = result.path("findings").path(1);
            assertThat(comparison.path("evidence").path("product").asString()).isEqualTo("VEHICLE");
            assertThat(comparison.path("comparison").path("product").asString()).isEqualTo("HOME");
            assertThat(comparison.path("difference").asString()).isEqualTo("6913.57");
            assertThat(result.path("priorities").path(0).path("finding").asInt()).isEqualTo(1);
            assertThat(result.path("priorities").path(0).path("id").asInt()).isEqualTo(1);
            assertThat(result.path("portfolioMetrics").values()).anySatisfy(metric -> {
                assertThat(metric.path("metric").asString()).isEqualTo("PREMIUM");
                assertThat(metric.path("currency").asString()).isEqualTo("TRY");
                assertThat(metric.path("total").asString()).isEqualTo("17777.77");
            }).anySatisfy(metric -> {
                assertThat(metric.path("metric").asString()).isEqualTo("PREMIUM");
                assertThat(metric.path("currency").asString()).isEqualTo("USD");
                assertThat(metric.path("total").asString()).isEqualTo("800.00");
            });
            verify(chat, times(3)).call(any(Prompt.class));
        } finally {
            controller.stop();
        }
    }

    @Test
    void streamsActualAgentStepsAndGroundedJsonThroughThePublicEndpoint() throws Exception {
        var configuration = mock(AnalysisModel.class);
        var data = mock(AnalysisData.class);
        var chat = mock(ChatModel.class);
        when(configuration.available()).thenReturn(Optional.of(chat));
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "3000.25")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"F1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));
        var controller = new AnalysisController(
                new AnalysisOrchestrator(configuration, new OperationsAnalysisAgent(data), new ReportingAgent()));
        try {
            var mvc = MockMvcBuilders.standaloneSetup(controller).build();
            mvc.perform(get("/api/analysis/status")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.available").value(true));
            var async = mvc.perform(post("/api/analysis").contentType(MediaType.APPLICATION_JSON)
                            .content("{\"question\":\"Konut prim analizi\",\"from\":\"2026-11-01\","
                                    + "\"to\":\"2026-11-30\",\"product\":\"HOME\"}"))
                    .andExpect(status().isOk()).andExpect(request().asyncStarted()).andReturn();
            var response = mvc.perform(asyncDispatch(async)).andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                    .andReturn().getResponse();
            assertThat(response.getContentAsString()).containsSubsequence("event:step", "ANALYSIS_STARTED", "TOOL_STARTED",
                    "TOOL_COMPLETED", "FINDINGS_STARTED", "ANALYSIS_VALIDATED", "REPORTING_STARTED", "REPORTING_COMPLETED",
                    "event:result", "COMPLETED", "3000.25");
        } finally {
            controller.stop();
        }
    }
}
