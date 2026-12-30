package com.insuranceops.main.analysis;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

import com.insuranceops.main.reporting.AnalysisData;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisOutput.Status;
import static com.insuranceops.main.analysis.AnalysisOutput.Step;
import static com.insuranceops.main.analysis.AnalysisOrchestratorTest.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AnalysisProviderTest {
    @ParameterizedTest
    @ValueSource(ints = {0, 429, 502, 401})
    @ExtendWith(OutputCaptureExtension.class)
    void logsTransportMetadataWithoutLoggingRequestOrProviderText(int status, CapturedOutput output) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = java.util.concurrent.Executors.newCachedThreadPool();
        var sizes = new CopyOnWriteArrayList<Integer>();
        server.setExecutor(executor);
        server.createContext("/", exchange -> {
            try (exchange) {
                sizes.add(exchange.getRequestBody().readAllBytes().length);
                if (status == 0) {
                    try {
                        Thread.sleep(4000);
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                    }
                    return;
                }
                byte[] body = "{\"error\":{\"message\":\"private-provider-message\"}}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var client = AnalysisModel.openAi("http://127.0.0.1:" + server.getAddress().getPort(), "private-api-key",
                    AnalysisModel.DEFAULT_MODEL);
            var steps = new ArrayList<Step>();
            var session = new AnalysisModel.Session(client, steps::add);
            var options = ((OpenAiChatOptions) client.getOptions()).mutate().timeout(Duration.ofMillis(600)).build();
            assertThatThrownBy(() -> session.call(AnalysisModel.Phase.TOOL_SELECTION, new Prompt("private-prompt", options)))
                    .isInstanceOf(AnalysisModel.ProviderFailure.class);

            boolean retry = status == 429 || status == 502;
            assertThat(sizes).hasSize(retry ? 2 : 1);
            assertThat(steps).hasSize(retry ? 1 : 0);
            assertThat(output.getAll()).contains("phase=TOOL_SELECTION call=1",
                            "requestBytes=" + sizes.get(0) + " elapsedMs=", "timeoutMs=600",
                            "httpStatus=" + (status == 0 ? "null" : status))
                    .doesNotContain("private-api-key", "private-prompt", "private-provider-message");
            if (status == 0) {
                assertThat(output.getAll()).containsPattern("category=(REQUEST|SOCKET)_TIMEOUT");
            } else {
                assertThat(output.getAll()).contains("category=HTTP");
            }
        } finally {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\"{}\"", "{\"arguments\":{}}"})
    void openAiAdapterPassesNonCanonicalArgumentStringsThroughUnchanged(String arguments) throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                var body = """
                        {"id":"local-test","object":"chat.completion","created":1,"model":"%s","choices":[
                        {"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,
                        "tool_calls":[{"id":"call_test","type":"function","function":{"name":"portfolio","arguments":%s}}]}}],
                         "usage":{"prompt_tokens":1,"completion_tokens":1,"total_tokens":2}}
                        """.formatted(AnalysisModel.DEFAULT_MODEL, AnalysisModel.JSON.writeValueAsString(arguments));
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var client = AnalysisModel.openAi("http://127.0.0.1:" + server.getAddress().getPort(), "mock-only-token",
                    AnalysisModel.DEFAULT_MODEL);
            var result = client.call(new Prompt("Local transport test"));
            assertThat(result.getResult().getOutput().getToolCalls()).singleElement()
                    .satisfies(tool -> assertThat(tool.arguments()).isEqualTo(arguments));
        } finally {
            server.stop(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {AnalysisModel.DEFAULT_MODEL, "@cf/qwen/qwen3.8-27b"})
    void sendsCloudflareCompatibleNativeToolAndToolResponseThroughTheOpenAiAdapter(String modelId) throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var destinations = new CopyOnWriteArrayList<String>();
        var authorization = new CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                destinations.add(exchange.getRequestURI().getPath());
                authorization.add(exchange.getRequestHeaders().getFirst("Authorization"));
                var request = AnalysisModel.JSON.readTree(exchange.getRequestBody());
                requests.add(request);
                String choice = switch (requests.size()) {
                    case 1 -> portfolioCallWithScope(request);
                    case 2 -> choice("Araç çağrıları tamamlandı.");
                    case 3 -> choice("{\"supported\":true,\"findings\":[\"F1\"]}");
                    default -> choice("{\"highlights\":[1],\"priorities\":[1]}");
                };
                String text = """
                        {"id":"chatcmpl-mock","object":"chat.completion","created":1,"model":"%s","choices":[%s],
                        "usage":{"prompt_tokens":12,"completion_tokens":8,"total_tokens":20}}
                        """.formatted(modelId, choice);
                byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        try {
            var client = AnalysisModel.openAi("http://127.0.0.1:" + server.getAddress().getPort() +
                    "/client/v4/accounts/test-account/ai/v1", "mock-only-token", modelId);
            var configuration = mock(AnalysisModel.class);
            when(configuration.available()).thenReturn(Optional.of(client));
            var report = run(configuration, step -> {});
            assertThat(report.status()).isEqualTo(Status.COMPLETED);
            assertThat(report.findings().get(0).evidence().value()).isEqualTo("123.45");
            assertThat(destinations).containsOnly("/client/v4/accounts/test-account/ai/v1/chat/completions").hasSize(4);
            assertThat(authorization).containsOnly("Bearer mock-only-token");
            assertThat(requests).allSatisfy(request -> {
                assertThat(request.path("model").asString()).isEqualTo(modelId);
                if (AnalysisModel.DEFAULT_MODEL.equals(modelId)) {
                    assertThat(request.path("max_completion_tokens").asInt()).isEqualTo(512);
                    assertThat(request.has("reasoning_effort")).isFalse();
                    assertThat(request.path("chat_template_kwargs").path("enable_thinking").asBoolean(true)).isFalse();
                } else {
                    assertThat(request.path("max_completion_tokens").asInt()).isEqualTo(1400);
                    assertThat(request.path("reasoning_effort").asString()).isEqualTo("low");
                    assertThat(request.has("chat_template_kwargs")).isFalse();
                }
            });
            assertThat(requests.get(0).path("tools").values()).hasSize(5).allSatisfy(tool -> {
                var parameters = tool.path("function").path("parameters");
                assertThat(parameters.path("properties").propertyNames()).isEmpty();
                assertThat(parameters.path("additionalProperties").asBoolean(true)).isFalse();
            });
            assertThat(requests.get(0).path("parallel_tool_calls").asBoolean(true)).isFalse();
            assertThat(requests.get(0).path("tool_choice").asString()).isEqualTo("auto");
            assertThat(requests.get(1).path("tool_choice").asString()).isEqualTo("auto");
            assertThat(requests.get(1).path("tools").values()).hasSize(4).noneSatisfy(tool ->
                    assertThat(tool.path("function").path("name").asString()).isEqualTo("portfolio"));
            assertThat(requests.get(1).path("messages").values())
                    .anySatisfy(message -> {
                        assertThat(message.path("role").asString()).isEqualTo("tool");
                        assertThat(message.path("tool_call_id").asString()).isEqualTo("mock_call");
                        assertThat(message.path("content").toString()).contains("123.45");
                    });
            for (int i : List.of(0, 1)) {
                assertThat(requests.get(i).has("response_format")).isFalse();
            }
            for (int i : List.of(2, 3)) {
                assertThat(requests.get(i).path("tools").size()).isZero();
                assertThat(requests.get(i).path("response_format").path("type").asString()).isEqualTo("json_object");
            }
            assertThat(requests.toString()).doesNotContain("mock-only-token", "Ada Yılmaz", "private-reasoning-marker",
                    "Araç çağrıları tamamlandı.");
        } finally {
            server.stop(0);
        }
    }

    private static String portfolioCallWithScope(JsonNode request) {
        var content = request.path("messages").path(1).path("content");
        String prompt = content.isString() ? content.asString() : content.path(0).path("text").asString();
        var scope = prompt.contains("\n") ? AnalysisModel.JSON.readTree(prompt.substring(prompt.lastIndexOf('\n') + 1))
                : AnalysisModel.JSON.readTree("""
                        {"from":"2026-11-01","to":"2026-11-30","product":"VEHICLE","asOf":"%s"}
                        """.formatted(java.time.LocalDate.now(java.time.ZoneId.of("Europe/Istanbul"))));
        // The live diagnostic showed 86 characters and four string fields.
        String arguments = ("{\"from\": \"%s\", \"product\": \"%s\", \"to\": \"%s\", \"asOf\": \"%s\"}")
                .formatted(scope.path("from").asString(), scope.path("product").asString(),
                        scope.path("to").asString(), scope.path("asOf").asString());
        assertThat(arguments).hasSize(86);
        return """
                {"finish_reason":"tool_calls","index":0,"message":{"role":"assistant","content":null,
                "reasoning_content":"private-reasoning-marker",
                "tool_calls":[{"id":"mock_call","type":"function","function":{"name":"portfolio","arguments":%s}}]}}
                """.formatted(AnalysisModel.JSON.writeValueAsString(arguments));
    }

    @Test
    void serializesTheSamePresetFunctionNameInGemmaChoiceAndCallback() throws Exception {
        var requests = new CopyOnWriteArrayList<JsonNode>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                var request = AnalysisModel.JSON.readTree(exchange.getRequestBody());
                requests.add(request);
                String reply = switch (requests.size()) {
                    case 1 -> portfolioCallWithScope(request);
                    case 2 -> choice("{\"supported\":true,\"findings\":[\"F1\"]}");
                    default -> choice("{\"highlights\":[1],\"priorities\":[1]}");
                };
                byte[] body = """
                        {"id":"test","object":"chat.completion","created":1,"model":"%s","choices":[%s]}
                        """.formatted(AnalysisModel.DEFAULT_MODEL, reply).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.start();
        try {
            var client = AnalysisModel.openAi("http://127.0.0.1:" + server.getAddress().getPort(), "mock-only-token",
                    AnalysisModel.DEFAULT_MODEL);
            var configuration = mock(AnalysisModel.class);
            when(configuration.available()).thenReturn(Optional.of(client));
            assertThat(run(configuration, step -> {}, "Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.").status())
                    .isEqualTo(Status.COMPLETED);
            assertThat(requests).hasSize(3);
            var request = requests.get(0);
            assertThat(request.path("tool_choice").path("type").asString()).isEqualTo("function");
            assertThat(request.path("tool_choice").path("function").path("name").asString()).isEqualTo("portfolio");
            assertThat(request.path("tools").values()).singleElement().satisfies(definition ->
                    assertThat(definition.path("function").path("name").asString()).isEqualTo("portfolio"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "INSURANCE_AI_LIVE_TEST", matches = "true")
    void liveCloudflareCompletesBothAgentTurnsWithASyntheticAggregate() {
        var configuration = new AnalysisModel(true, System.getenv().getOrDefault("CLOUDFLARE_ACCOUNT_ID", ""),
                System.getenv().getOrDefault("CLOUDFLARE_API_TOKEN", ""),
                System.getenv().getOrDefault("CLOUDFLARE_AI_MODEL", AnalysisModel.DEFAULT_MODEL));
        var steps = new ArrayList<Step>();
        var result = run(configuration, steps::add);
        assertThat(result.status()).as("Live smoke stages: %s", steps).isEqualTo(Status.COMPLETED);
    }

    private static AnalysisOutput.Result run(AnalysisModel configuration, Consumer<Step> progress) {
        return run(configuration, progress, "Ada Yılmaz. Araç portföyünde yazılan prim nedir?");
    }

    private static AnalysisOutput.Result run(AnalysisModel configuration, Consumer<Step> progress, String question) {
        var data = mock(AnalysisData.class);
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.VEHICLE, "TRY", "123.45")));
        return new AnalysisOrchestrator(configuration, new OperationsAnalysisAgent(data), new ReportingAgent())
                .run(new AnalysisOrchestrator.Request(question,
                        FROM, TO, Product.VEHICLE), progress);
    }

    private static String choice(String text) {
        return "{\"finish_reason\":\"stop\",\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":"
                + AnalysisModel.JSON.writeValueAsString(text) + "}}";
    }
}
