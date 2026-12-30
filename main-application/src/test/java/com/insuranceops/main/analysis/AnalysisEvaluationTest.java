package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;

import com.insuranceops.main.reporting.AnalysisData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisModel.JSON;
import static com.insuranceops.main.analysis.AnalysisOrchestratorTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@SpringBootTest
@ActiveProfiles("oracle")
@EnabledIfSystemProperty(named = "analysis.evaluation", matches = "true")
class AnalysisEvaluationTest {
    private static final LocalDate TODAY = LocalDate.now(ZoneId.of("Europe/Istanbul"));
    @Autowired private AnalysisData data;

    @Test
    void evaluate() throws Exception {
        Path path = Path.of(System.getProperty("analysis.evaluation.dataset", "../scripts/analysis-evaluation.json"));
        var cases = JSON.readValue(Files.readAllBytes(path), Case[].class);
        assertThat(cases).hasSize(30).extracting(Case::id).doesNotHaveDuplicates();
        assertThat(cases).extracting(Case::question).doesNotHaveDuplicates();
        assertThat(cases).allSatisfy(item -> assertThat(AnalysisQuestion.preset(item.question())).isNull());
        boolean live = Boolean.getBoolean("analysis.evaluation.live");
        int port = Integer.getInteger("analysis.evaluation.port", 8080);
        var endpoint = URI.create("http://127.0.0.1:" + port + "/api/analysis");
        var scores = new ArrayList<Score>();
        var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        if (live) {
            var status = client.send(authenticated(URI.create(endpoint + "/status"))
                    .timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(status.statusCode()).isEqualTo(200);
            assertThat(JSON.readTree(status.body()).path("available").asBoolean()).isTrue();
        }
        System.out.println("Analysis evaluation: " + (live ? "LIVE APPLICATION / LLM" : "AUTOMATED / MOCK MODEL"));
        for (var item : cases) {
            var scope = item.scope();
            try {
                var response = live ? live(client, endpoint, item, scope) : automated(item, scope);
                var score = score(item, scope, response);
                scores.add(score);
                System.out.printf("%-5s %-14s %-19s intent=%s tools=%s numbers=%s relevance=%s rejection=%s%n",
                        item.id(), item.kind(), response.result().path("status").asString(), score.intent(),
                        score.tools(), score.numbers(), score.relevance(), score.rejection());
            } catch (Exception failure) {
                scores.add(new Score(item.tool() != null, false, false, false, false, false));
                System.out.println(item.id() + " ERROR " + failure.getClass().getSimpleName());
            }
        }
        long supported = scores.stream().filter(Score::supported).count();
        long completed = scores.stream().filter(Score::pass).count();
        System.out.printf("Overall %d/%d | Intent %d/%d | Tools %d/%d | Numbers %d/%d | Relevance %d/%d | Rejection %d/%d%n",
                completed, scores.size(), scores.stream().filter(Score::intent).count(), scores.size(),
                scores.stream().filter(Score::tools).count(), supported, scores.stream().filter(Score::numbers).count(), supported,
                scores.stream().filter(Score::relevance).count(), supported, scores.stream().filter(Score::rejection).count(),
                scores.size() - supported);
        assertThat(completed).as("Cases meeting all applicable evaluation criteria").isEqualTo(cases.length);
    }

    private ScoredResponse automated(Case item, Scope scope) {
        var chat = mock(ChatModel.class);
        var model = mock(AnalysisModel.class);
        when(model.available()).thenReturn(Optional.of(chat));
        when(chat.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            var options = (ToolCallingChatOptions) prompt.getOptions();
            if (options.getToolCallbacks().size() == 1) {
                return calls(call(options.getToolCallbacks().get(0).getToolDefinition().name()));
            }
            if (!options.getToolCallbacks().isEmpty() && prompt.getInstructions().size() == 2) {
                if (item.tool() == null) return answer("{\"supported\":false,\"findings\":[]}");
                return calls(call(item.tool().name));
            }
            if (!options.getToolCallbacks().isEmpty()) return answer("Tools complete.");
            if (prompt.getUserMessage().getText().contains("\nBulgular: ")) {
                return answer("{\"highlights\":[1],\"priorities\":[1]}");
            }
            String text = prompt.getUserMessage().getText();
            var payload = JSON.readTree(text.substring(text.lastIndexOf('\n') + 1));
            if (payload.has("options")) {
                var menu = payload.path("options").values();
                var selected = menu.stream().filter(row -> item.metrics().contains(Metric.valueOf(row.path(1).asString()))
                                && (!"PERIOD".equals(item.comparison()) || !row.path(7).isEmpty()))
                        .findFirst().orElseGet(() -> menu.iterator().next());
                return answer("{\"supported\":true,\"findings\":[\"" + selected.path(0).asString() + "\"]}");
            }
            var rows = payload.path("evidence").values();
            String id = rows.stream().filter(row -> item.metrics() != null
                            && item.metrics().contains(Metric.valueOf(row.path(2).asString())))
                    .findFirst().map(row -> row.path(0).asString())
                    .orElseGet(() -> rows.iterator().next().path(0).asString());
            if (item.comparison() != null) {
                for (var pair : payload.path("comparisons").values()) {
                    var first = row(rows, pair.path(1).asString());
                    var second = row(rows, pair.path(2).asString());
                    boolean product = !first.path(3).equals(second.path(3));
                    if (product == item.comparison().equals("PRODUCT")
                            && item.metrics().contains(Metric.valueOf(first.path(2).asString()))) {
                        id = pair.path(0).asString();
                        break;
                    }
                }
            }
            return answer("{\"supported\":true,\"findings\":[\"" + id + "\"]}");
        });
        var steps = new ArrayList<String>();
        var tools = new ArrayList<String>();
        var request = new AnalysisOrchestrator.Request(item.question(), scope.from(), scope.to(), scope.product());
        var result = new AnalysisOrchestrator(model, new OperationsAnalysisAgent(data), new ReportingAgent())
                .run(request, step -> {
                    steps.add(step.stage().name());
                    if (step.stage() == AnalysisOutput.Stage.TOOL_COMPLETED) tools.add(step.tool().name());
                });
        return new ScoredResponse(JSON.valueToTree(result), steps, tools);
    }

    private static HttpRequest.Builder authenticated(URI endpoint) {
        String cookie = System.getenv("INSURANCE_EVAL_COOKIE");
        String token = System.getenv("INSURANCE_EVAL_CSRF");
        if (cookie == null || cookie.isBlank() || token == null || token.isBlank()) {
            throw new IllegalStateException("Use the authenticated evaluation script for live requests.");
        }
        return HttpRequest.newBuilder(endpoint).header("Cookie", cookie).header("X-CSRF-TOKEN", token);
    }

    private static ScoredResponse live(HttpClient client, URI endpoint, Case item, Scope scope) throws Exception {
        var request = new AnalysisOrchestrator.Request(item.question(), scope.from(), scope.to(), scope.product());
        var response = client.send(authenticated(endpoint).timeout(Duration.ofSeconds(105))
                .header("Content-Type", "application/json; charset=utf-8").header("Accept", "text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(request))).build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) throw new IllegalStateException("Unexpected HTTP status");
        var events = response.body().lines().filter(line -> line.startsWith("data:"))
                .map(line -> JSON.readTree(line.substring(5))).toList();
        var steps = events.stream().filter(event -> event.has("stage")).map(event -> event.path("stage").asString()).toList();
        var tools = events.stream().filter(event -> "TOOL_COMPLETED".equals(event.path("stage").asString()))
                .map(event -> event.path("tool").asString()).toList();
        var results = events.stream().filter(event -> event.has("status")).toList();
        if (results.size() != 1) throw new IllegalStateException("Missing or repeated result");
        return new ScoredResponse(results.get(0), steps, tools);
    }

    private Score score(Case item, Scope scope, ScoredResponse response) {
        var result = response.result();
        String status = result.path("status").asString();
        if (item.tool() == null) {
            boolean rejected = "UNSUPPORTED".equals(status) && response.tools().isEmpty()
                    && !response.steps().contains("TOOL_STARTED")
                    && result.path("findings").isEmpty() && result.path("priorities").isEmpty();
            return new Score(false, rejected, false, false, false, rejected);
        }
        boolean intent = response.steps().contains("ANALYSIS_STARTED");
        boolean tools = response.tools().equals(List.of(item.tool().name()));
        var findings = result.path("findings").values();
        boolean completed = "COMPLETED".equals(status) && !findings.isEmpty();
        var actualScope = result.path("scope");
        boolean numbers = completed && JSON.valueToTree(scope).equals(actualScope)
                && correctNumbers(data, scope, findings);
        boolean relevant = completed && findings.stream().anyMatch(finding -> relevant(item, finding))
                && !result.path("priorities").isEmpty() && result.path("priorities").values().stream().allMatch(priority ->
                findings.stream().anyMatch(finding -> finding.path("finding").equals(priority.path("finding"))));
        return new Score(true, intent, tools, numbers, relevant, false);
    }

    static boolean correctNumbers(AnalysisData data, Scope scope, java.util.Collection<JsonNode> findings) {
        var sources = new EnumMap<Tool, List<Value>>(Tool.class);
        for (var finding : findings) {
            var first = finding.path("evidence");
            if (!matchesOracle(data, first, scope, sources)) return false;
            var second = finding.path("comparison");
            if (!second.isObject()) {
                if (!finding.path("difference").isNull()) return false;
                continue;
            }
            if (!matchesOracle(data, second, scope, sources) || !first.path("metric").equals(second.path("metric"))
                    || !first.path("currency").equals(second.path("currency"))
                    || !first.path("source").equals(second.path("source"))) return false;
            boolean sameProduct = first.path("product").equals(second.path("product"));
            boolean samePeriod = first.path("from").equals(second.path("from")) && first.path("to").equals(second.path("to"));
            if (sameProduct == samePeriod || (sameProduct && !first.path("source").asString().equals("MONTHLY"))) return false;
            var difference = decimal(first, "value").subtract(decimal(second, "value"));
            if (difference.compareTo(decimal(finding, "difference")) != 0) return false;
        }
        return true;
    }

    private static boolean matchesOracle(AnalysisData data, JsonNode fact, Scope scope, EnumMap<Tool, List<Value>> sources) {
        var tool = Tool.valueOf(fact.path("source").asString());
        return sources.computeIfAbsent(tool, key -> data.read(key, scope)).stream().anyMatch(value ->
                value.metric().name().equals(fact.path("metric").asString())
                        && value.product().name().equals(fact.path("product").asString())
                        && value.currency().equals(fact.path("currency").asString())
                        && value.from().toString().equals(fact.path("from").asString())
                        && value.to().toString().equals(fact.path("to").asString())
                        && value.value().compareTo(decimal(fact, "value")) == 0);
    }

    private static boolean relevant(Case item, JsonNode finding) {
        var first = finding.path("evidence");
        if (!item.metrics().contains(Metric.valueOf(first.path("metric").asString()))) return false;
        if (item.comparison() == null) return true;
        var second = finding.path("comparison");
        if (!second.isObject()) return false;
        boolean sameProduct = first.path("product").equals(second.path("product"));
        boolean samePeriod = first.path("from").equals(second.path("from")) && first.path("to").equals(second.path("to"));
        return item.comparison().equals("PRODUCT") ? !sameProduct && samePeriod : sameProduct && !samePeriod;
    }

    private static JsonNode row(java.util.Collection<JsonNode> rows, String id) {
        return rows.stream().filter(row -> id.equals(row.path(0).asString())).findFirst().orElseThrow();
    }

    private static BigDecimal decimal(JsonNode node, String key) {
        return new BigDecimal(node.path(key).asString());
    }

    record Case(String id, String kind, Tool tool, String question, List<Metric> metrics, Product product, String comparison) {
        Scope scope() {
            var month = TODAY.withDayOfMonth(1);
            if (tool == Tool.RENEWALS) return new Scope(TODAY, TODAY.plusDays(30), product, TODAY);
            if (tool == Tool.PAYMENTS) return new Scope(TODAY.minusDays(364), TODAY, product, TODAY);
            return new Scope(month.minusMonths(tool == Tool.MONTHLY ? 3 : 12), month.minusDays(1), product, TODAY);
        }
    }

    private record ScoredResponse(JsonNode result, List<String> steps, List<String> tools) {}
    private record Score(boolean supported, boolean intent, boolean tools, boolean numbers,
                         boolean relevance, boolean rejection) {
        boolean pass() {
            return supported ? intent && tools && numbers && relevance : rejection;
        }
    }
}
