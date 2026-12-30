package com.insuranceops.main.analysis;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;

import com.insuranceops.main.reporting.AnalysisData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisModel.JSON;
import static com.insuranceops.main.analysis.AnalysisOutput.*;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@ActiveProfiles("oracle")
@EnabledIfSystemProperty(named = "analysis.holdout.live", matches = "true")
class AnalysisHoldoutTest {
    @Autowired private AnalysisOrchestrator assistant;
    @Autowired private JdbcClient jdbc;
    @Autowired private AnalysisData data;

    record Case(String id, String kind, String question, List<Tool> tools, List<Metric> metrics, String comparison) {}

    @Test
    void evaluateFrozenQuestions() throws Exception {
        var bytes = Files.readAllBytes(Path.of(System.getProperty("analysis.holdout.path")));
        var digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        assertThat(digest).isEqualToIgnoringCase(System.getProperty("analysis.holdout.sha256"));
        var cases = JSON.readValue(bytes, Case[].class);
        assertThat(cases).hasSize(40).extracting(Case::id).doesNotHaveDuplicates();
        assertThat(cases).extracting(Case::question).doesNotHaveDuplicates();
        assertThat(cases).allSatisfy(item -> assertThat(AnalysisQuestion.preset(item.question())).isNull());
        assertThat(assistant.available()).isTrue();
        var today = LocalDate.now(ZoneId.of("Europe/Istanbul"));
        assertThat(jdbc.sql("SELECT anchor_date FROM demo_dataset").query(LocalDate.class).single()).isEqualTo(today);
        assertThat(jdbc.sql("SELECT COUNT(*) FROM monthly_summary_refresh").query(Integer.class).single()).isEqualTo(12);
        int passed = 0;
        for (var item : cases) {
            var tools = new ArrayList<Tool>();
            try {
                var expected = item.tools() == null ? List.<Tool>of() : item.tools();
                var month = today.withDayOfMonth(1);
                var from = today.minusDays(335);
                var to = today.plusDays(30);
                if (expected.equals(List.of(Tool.RENEWALS))) from = today;
                if (expected.equals(List.of(Tool.MONTHLY))) {
                    from = month.minusMonths(2);
                    to = month.minusDays(1);
                }
                var scope = new Scope(from, to, null, today);
                assertThat(ChronoUnit.DAYS.between(from, to)).isBetween(0L, 365L);
                var request = new AnalysisOrchestrator.Request(item.question(), from, to, null);
                var result = assistant.run(request, step -> {
                    if (step.stage() == Stage.TOOL_COMPLETED) tools.add(step.tool());
                });
                boolean route = tools.size() == expected.size() && new HashSet<>(tools).containsAll(expected);
                boolean numbers = scope.equals(result.scope()) && AnalysisEvaluationTest.correctNumbers(data, scope,
                        JSON.valueToTree(result).path("findings").values());
                boolean relevant = expected.isEmpty()
                        ? result.status() == Status.UNSUPPORTED && result.findings().isEmpty() && result.priorities().isEmpty()
                        : result.status() == Status.COMPLETED && !result.priorities().isEmpty()
                            && item.metrics().stream().allMatch(metric -> result.findings().stream().anyMatch(finding ->
                            finding.evidence().metric() == metric && (item.comparison() == null ||
                                    finding.comparison() != null && !finding.comparison().from().equals(finding.evidence().from()))));
                boolean success = route && numbers && relevant;
                if (success) passed++;
                System.out.printf("HOLDOUT %s %s %s %s tools=%s route=%s numbers=%s relevance=%s%n",
                        item.id(), item.kind(), success ? "PASS" : "FAIL", result.status(), tools, route, numbers, relevant);
            } catch (Exception failure) {
                System.out.printf("HOLDOUT %s %s FAIL %s%n", item.id(), item.kind(), failure.getClass().getSimpleName());
            }
        }
        System.out.printf("HOLDOUT total %d/40%n", passed);
    }
}
