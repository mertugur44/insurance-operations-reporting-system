package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;

import com.insuranceops.main.demo.DemoDataGenerator;
import com.insuranceops.main.reporting.AnalysisData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisModel.JSON;
import static com.insuranceops.main.analysis.AnalysisOrchestratorTest.*;
import static com.insuranceops.main.analysis.AnalysisOutput.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("oracle")
@Transactional
@EnabledIfSystemProperty(named = "oracle.tests", matches = "true")
class AnalysisPresetOracleTest {
    @Autowired private JdbcClient jdbc;
    @Autowired private AnalysisData data;
    @Autowired private DemoDataGenerator demo;

    @ParameterizedTest
    @CsvSource({
            "PAID, Ay ay ne kadar tahsil ettik?",
            "CLAIMS, Aylik hasar adedi nasil degismis?",
            "POLICIES, Düzenlenen poliçe sayısını aylara göre kıyasla."
    })
    void keepsFocusedMonthlyPeriodComparisonWhenBothAgentsSelectOnlyTheFirstMonth(Metric metric, String question) {
        var first = LocalDate.of(2091, 1, 1);
        for (int index = 0; index < 3; index++) {
            jdbc.sql("""
                    INSERT INTO monthly_insurance_summary (month_start, product_type, currency_code,
                        policy_count, premium_total, payment_due_count, payment_due_total,
                        payment_paid_count, payment_paid_total, claim_count, claim_total)
                    VALUES (?, 'HOME', 'TRY', ?, 91000, 7, 20000, 6, ?, ?, 10000)
                    """).params(first.plusMonths(index), 31 + index, 12000 + 500 * index, 5 + index).update();
        }
        var model = mock(ChatModel.class);
        var configuration = mock(AnalysisModel.class);
        when(configuration.available()).thenReturn(Optional.of(model));
        when(model.call(any(Prompt.class))).thenReturn(calls(call(Tool.MONTHLY.name)), answer("Veriler alındı.")).thenAnswer(invocation -> {
            var payload = findingsPayload(invocation.getArgument(0));
            assertThat(payload.propertyNames()).containsExactly("options");
            var options = payload.path("options").values().stream()
                    .filter(row -> row.path(1).asString().equals(metric.name())).toList();
            assertThat(options).hasSize(3)
                    .allSatisfy(row -> assertThat(row.path(1).asString()).isEqualTo(metric.name()));
            var selectable = options.stream().map(row -> row.path(0).asString()).toList();
            var firstFact = options.stream()
                    .filter(row -> row.path(4).asString().equals(first.toString())).findFirst().orElseThrow();
            String firstId = firstFact.path(0).asString();
            assertThat(selectable).contains(firstId).filteredOn(id -> id.startsWith("C")).hasSize(2);
            return select(firstId);
        }).thenReturn(answer("{\"highlights\":[1],\"priorities\":[1]}"));

        var result = new AnalysisOrchestrator(configuration, new OperationsAnalysisAgent(data), new ReportingAgent())
                .run(new AnalysisOrchestrator.Request(question, first, first.plusMonths(3).minusDays(1), null), step -> {});

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).hasSize(2).filteredOn(finding -> finding.comparison() != null)
                .singleElement().satisfies(finding -> {
                    assertThat(finding.evidence().metric()).isEqualTo(metric);
                    assertThat(finding.evidence().from()).isEqualTo(first.plusMonths(2));
                    assertThat(finding.comparison().from()).isEqualTo(first.plusMonths(1));
                    assertThat(new BigDecimal(finding.difference())).isEqualByComparingTo(
                            metric == Metric.PAID ? "500" : "1");
                });
    }

    @Test
    @EnabledIfSystemProperty(named = "demo.tests", matches = "true")
    void comparesOnlyMatchingPortfolioMetricsUsingActualDemoPremiums() {
        var seed = demo.seed(LocalDate.of(2026, 12, 14));
        var from = seed.firstMonth().atDay(1);
        var to = seed.lastMonth().atEndOfMonth();
        var model = mock(ChatModel.class);
        var configuration = mock(AnalysisModel.class);
        when(configuration.available()).thenReturn(Optional.of(model));
        when(model.call(any(Prompt.class))).thenReturn(calls(call(Tool.PORTFOLIO.name)), answer("Veriler alındı.")).thenAnswer(invocation -> {
            var payload = findingsPayload(invocation.getArgument(0));
            var rows = payload.path("evidence").values();
            assertThat(rows).hasSize(6);
            var pairs = payload.path("comparisons").values();
            assertThat(pairs).hasSize(3).allSatisfy(pair -> {
                var vehicle = byId(rows, pair.path(1).asString());
                var home = byId(rows, pair.path(2).asString());
                assertThat(vehicle.path(2)).isEqualTo(home.path(2));
                assertThat(vehicle.path(3).asString()).isEqualTo("VEHICLE");
                assertThat(home.path(3).asString()).isEqualTo("HOME");
                for (int index : java.util.List.of(4, 5, 6)) {
                    assertThat(vehicle.path(index)).isEqualTo(home.path(index));
                }
            });
            var policy = rows.stream().filter(row -> row.path(2).asString().equals("POLICIES"))
                    .findFirst().orElseThrow();
            var premium = rows.stream().filter(row -> row.path(2).asString().equals("PREMIUM")
                    && row.path(3).asString().equals("VEHICLE")).findFirst().orElseThrow();
            var pair = pairs.stream().filter(row -> row.path(1).equals(premium.path(0))).findFirst().orElseThrow();
            return answer("{\"supported\":true,\"findings\":[\"" + policy.path(0).asString() + "\",\"" + pair.path(0).asString() + "\"]}");
        }).thenReturn(answer("{\"highlights\":[1,2],\"priorities\":[1]}"));

        var result = new AnalysisOrchestrator(configuration, new OperationsAnalysisAgent(data), new ReportingAgent())
                .run(new AnalysisOrchestrator.Request("Araç ve konut sigortalarından hangisinin prim tutarı daha yüksek?",
                        from, to, null), step -> {});

        var vehiclePremiums = demoPremiums(Product.VEHICLE);
        var homePremiums = demoPremiums(Product.HOME);
        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).hasSize(2).filteredOn(finding -> finding.comparison() != null)
                .singleElement().satisfies(finding -> {
            assertThat(new BigDecimal(finding.evidence().value())).isEqualByComparingTo(vehiclePremiums);
            assertThat(new BigDecimal(finding.comparison().value())).isEqualByComparingTo(homePremiums);
            assertThat(new BigDecimal(finding.difference())).isEqualByComparingTo(vehiclePremiums.subtract(homePremiums));
        });
        var inForce = jdbc.sql("""
                SELECT COUNT(*) FROM policy WHERE policy_number LIKE 'DEMO-V1-%' AND status = 'ACTIVE'
                  AND coverage_start_on <= :asOf AND coverage_end_on > :asOf
                """).param("asOf", result.scope().asOf()).query(Long.class).single();
        assertThat(result.portfolioMetrics()).hasSize(3).allSatisfy(metric -> {
            assertThat(metric.currency()).isEqualTo("TRY");
            assertThat(metric.vehicle()).isNotNull();
            assertThat(metric.home()).isNotNull();
        });
        assertThat(portfolioMetric(result, Metric.POLICIES).total()).isEqualTo("500");
        assertThat(portfolioMetric(result, Metric.IN_FORCE).total()).isEqualTo(inForce.toString());
        var premiumSummary = portfolioMetric(result, Metric.PREMIUM);
        assertThat(new BigDecimal(premiumSummary.total())).isEqualByComparingTo(vehiclePremiums.add(homePremiums));
        assertThat(new BigDecimal(premiumSummary.vehicle())).isEqualByComparingTo(vehiclePremiums);
        assertThat(new BigDecimal(premiumSummary.home())).isEqualByComparingTo(homePremiums);
        verify(model, times(4)).call(any(Prompt.class));
    }

    @Test
    void summarizesOnlyTheSelectedProductAndPeriod() {
        var month = LocalDate.of(2026, 11, 1);
        var end = month.plusMonths(1).minusDays(1);
        var values = java.util.List.of(
                new Evidence("F1", Tool.PORTFOLIO, premium(Product.HOME, "TRY", "1200.50")),
                new Evidence("F2", Tool.PORTFOLIO, premium(Product.VEHICLE, "TRY", "8500.75")),
                new Evidence("F3", Tool.PORTFOLIO, new Value(Metric.PREMIUM, Product.HOME, "TRY",
                        month.minusMonths(1), month.minusDays(1), new BigDecimal("2900.60"))),
                new Evidence("F4", Tool.MONTHLY, premium(Product.HOME, "TRY", "1200.50")));
        assertThat(PortfolioMetric.summarize(values, new Scope(month, end, Product.HOME, end)))
                .containsExactly(new PortfolioMetric(Metric.PREMIUM, Metric.PREMIUM.label, "TRY", "1200.50", null, "1200.50"));
    }

    private static PortfolioMetric portfolioMetric(Result result, Metric metric) {
        return result.portfolioMetrics().stream().filter(row -> row.metric() == metric).findFirst().orElseThrow();
    }

    @Test
    void usesCompactCompleteOracleBatchEvidenceAndValidatesExactPeriodComparison() {
        var firstMonth = LocalDate.of(2090, 1, 1);
        var lastMonth = firstMonth.plusMonths(11);
        for (int month = 0; month < 12; month++) {
            for (var product : Product.values()) {
                jdbc.sql("""
                        INSERT INTO monthly_insurance_summary (
                            month_start, product_type, currency_code, policy_count, premium_total,
                            payment_due_count, payment_due_total, payment_paid_count, payment_paid_total, claim_count, claim_total)
                        VALUES (?, ?, 'TRY', ?, ?, 48, 225421.30, 41, 192854.92, 5, 123508.25)
                        """).params(firstMonth.plusMonths(month), product.name(), 31 + month,
                        new BigDecimal("412810.25").add(BigDecimal.valueOf(5000L * month + product.ordinal()))).update();
            }
        }
        var to = lastMonth.plusMonths(1).minusDays(1);
        var model = mock(ChatModel.class);
        var configuration = mock(AnalysisModel.class);
        when(configuration.available()).thenReturn(Optional.of(model));
        when(model.call(any(Prompt.class))).thenReturn(calls(call(Tool.MONTHLY.name))).thenAnswer(invocation -> {
            var payload = findingsPayload(invocation.getArgument(0));
            var rows = payload.path("evidence").values();
            assertThat(rows).hasSize(144);
            var scope = new Scope(firstMonth, to, null, firstMonth);
            var original = data.read(Tool.MONTHLY, scope).stream()
                    .map(value -> new Evidence("F000", Tool.MONTHLY, value)).toList();
            assertThat(JSON.writeValueAsBytes(rows).length).isLessThan(JSON.writeValueAsBytes(original).length / 2);
            var first = premiumId(rows, firstMonth);
            var last = premiumId(rows, lastMonth);
            var pair = payload.path("comparisons").values().stream()
                    .filter(row -> row.path(1).asString().equals(last) && row.path(2).asString().equals(first))
                    .findFirst().orElseThrow();
            return select(pair.path(0).asString());
        }).thenReturn(answer("""
                {"highlights":[1],"priorities":[1]}
                """));

        var result = new AnalysisOrchestrator(configuration, new OperationsAnalysisAgent(data), new ReportingAgent())
                .run(new AnalysisOrchestrator.Request(
                        "Aylık performansı poliçe, prim, tahsilat ve hasar göstergelerine göre karşılaştır.",
                        firstMonth, to, null), step -> {});

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.evidence().value()).isEqualTo("467810.25");
            assertThat(finding.comparison().value()).isEqualTo("412810.25");
            assertThat(finding.difference()).isEqualTo("55000.00");
        });
        verify(model, times(3)).call(any(Prompt.class));
    }

    private static JsonNode findingsPayload(Prompt prompt) {
        String text = prompt.getUserMessage().getText();
        return JSON.readTree(text.substring(text.lastIndexOf('\n') + 1));
    }

    private static JsonNode byId(Collection<JsonNode> rows, String id) {
        return rows.stream().filter(row -> row.path(0).asString().equals(id)).findFirst().orElseThrow();
    }

    private static org.springframework.ai.chat.model.ChatResponse select(String id) {
        return answer("{\"supported\":true,\"findings\":[\"" + id + "\"]}");
    }

    private BigDecimal demoPremiums(Product product) {
        return jdbc.sql("""
                SELECT SUM(q.premium_amount) FROM policy p JOIN quote q ON q.id = p.quote_id
                WHERE p.policy_number LIKE 'DEMO-V1-%'
                  AND CASE WHEN q.vehicle_id IS NULL THEN 'HOME' ELSE 'VEHICLE' END = ?
                """).param(product.name()).query(BigDecimal.class).single();
    }

    private static String premiumId(Collection<JsonNode> rows, LocalDate month) {
        return rows.stream().filter(row -> row.path(2).asString().equals("PREMIUM")
                        && row.path(3).asString().equals("VEHICLE") && row.path(5).asString().equals(month.toString()))
                .findFirst().orElseThrow().path(0).asString();
    }
}
