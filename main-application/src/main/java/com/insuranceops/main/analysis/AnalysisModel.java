package com.insuranceops.main.analysis;

import java.io.InterruptedIOException;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import javax.net.ssl.SSLException;

import com.openai.errors.OpenAIIoException;
import com.openai.errors.OpenAIServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

import static com.insuranceops.main.analysis.AnalysisOutput.*;

@Component
@Profile("oracle")
final class AnalysisModel {
    private static final Logger LOG = LoggerFactory.getLogger(AnalysisModel.class);
    static final Duration EXECUTION_TIMEOUT = Duration.ofSeconds(85);
    private static final ThreadLocal<Transport> TRANSPORT = new ThreadLocal<>();
    static final String DEFAULT_MODEL = "@cf/google/gemma-4-26b-a4b-it";
    static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .build();
    private final ChatModel model;

    AnalysisModel(@Value("${analysis.enabled:false}") boolean enabled,
                  @Value("${analysis.account-id:}") String account,
                  @Value("${analysis.api-token:}") String token,
                  @Value("${analysis.model:" + DEFAULT_MODEL + "}") String modelId) {
        model = enabled && account.matches("[a-fA-F0-9]{32}") && !token.isBlank()
                && modelId.matches("@[a-zA-Z0-9._/-]{3,100}")
                ? openAi("https://api.cloudflare.com/client/v4/accounts/" + account + "/ai/v1", token, modelId)
                : null;
    }

    Optional<ChatModel> available() {
        return Optional.ofNullable(model);
    }

    static ChatModel openAi(String baseUrl, String token, String modelId) {
        var options = OpenAiChatOptions.builder().baseUrl(baseUrl).apiKey(token).model(modelId)
                .timeout(Phase.TOOL_SELECTION.timeout).maxRetries(0)
                .maxCompletionTokens(1400).replayReasoningContent(false)
                .parallelToolCalls(false).temperature(0.0);
        if (DEFAULT_MODEL.equals(modelId)) {
            options.maxCompletionTokens(512).extraBody(Map.of("chat_template_kwargs", Map.of("enable_thinking", false)));
        } else if ("@cf/qwen/qwen3.8-27b".equals(modelId) || modelId.startsWith("@cf/openai/gpt-oss-")) {
            options.reasoningEffort("low");
        }
        return OpenAiChatModel.builder().options(options.build())
                .httpClientBuilderCustomizer(builder -> builder.interceptor(chain -> {
                    var transport = TRANSPORT.get();
                    var request = chain.request();
                    if (transport != null && request.body() != null) {
                        transport.requestBytes = request.body().contentLength();
                    }
                    var response = chain.proceed(request);
                    if (transport != null) transport.httpStatus = response.code();
                    return response;
                })).build();
    }

    private static final class Transport {
        private long requestBytes = -1;
        private Integer httpStatus;
    }

    static <T> T parse(ChatResponse response, Class<T> type) {
        validateReply(response);
        if (response.hasToolCalls()) throw new InvalidOutput(Problem.UNEXPECTED_TOOL_CALL);
        String text = response.getResult().getOutput().getText();
        if (text == null || text.isBlank() || text.length() > 8000) {
            throw new InvalidOutput(Problem.MISSING_OR_OVERSIZED_JSON);
        }
        try {
            T value = JSON.readValue(text, type);
            if (value != null) return value;
        } catch (RuntimeException invalid) {
            // Raw model output, including reasoning and malformed payloads, stays off logs and responses.
        }
        throw new InvalidOutput(Problem.INVALID_JSON);
    }

    static void validateReply(ChatResponse response) {
        if (response == null || response.getResults().size() != 1 || response.getResult() == null) {
            throw new InvalidOutput(Problem.INVALID_CHOICE_COUNT);
        }
        var finish = response.getResult().getMetadata().getFinishReasonCategory();
        if (finish == FinishReasonCategory.TRUNCATED) throw new InvalidOutput(Problem.TRUNCATED);
        if (finish == FinishReasonCategory.FILTERED) throw new InvalidOutput(Problem.FILTERED);
    }

    enum Phase {
        TOOL_SELECTION(20), FINDINGS(28), REPORT(25);

        final Duration timeout;

        Phase(long seconds) {
            timeout = Duration.ofSeconds(seconds);
        }
    }

    enum Problem {
        INVALID_CHOICE_COUNT, MISSING_NATIVE_TOOL_CALL, UNEXPECTED_TOOL_CALL, INVALID_TOOL_BATCH,
        TOOL_NOT_ALLOWED, INVALID_TOOL_ID, INVALID_TOOL_ARGUMENTS, REPEATED_TOOL, TRUNCATED, FILTERED,
        MISSING_OR_OVERSIZED_JSON, INVALID_JSON, INVALID_FINDING_STRUCTURE, INVALID_EVIDENCE,
        INVALID_COMPARISON, INVALID_REPORT_STRUCTURE, INVALID_REPORT_HIGHLIGHT, INVALID_REPORT_ADVICE
    }

    static final class Session {
        private final ChatModel model;
        private final Consumer<Step> progress;
        private final long deadline = System.nanoTime() + EXECUTION_TIMEOUT.toNanos();
        private boolean retried;
        private Phase phase;
        private int calls;
        private FinishReasonCategory finish;
        private int toolCalls;
        private int contentLength;

        Session(ChatModel model, Consumer<Step> progress) {
            this.model = model;
            this.progress = progress;
        }

        OpenAiChatOptions toolOptions(List<ToolCallback> tools, String choice) {
            return options().toolCallbacks(tools).toolChoice(choice).build();
        }

        OpenAiChatOptions jsonOptions() {
            return options().toolCallbacks(List.of()).responseFormat(OpenAiChatModel.ResponseFormat.builder()
                    .type(OpenAiChatModel.ResponseFormat.Type.JSON_OBJECT).build()).build();
        }

        private OpenAiChatOptions.Builder options() {
            var defaults = model.getOptions();
            return defaults instanceof OpenAiChatOptions openAi ? openAi.mutate().timeout(null) : OpenAiChatOptions.builder();
        }

        ChatResponse call(Phase currentPhase, Prompt prompt) {
            phase = currentPhase;
            try {
                return attempt(prompt);
            } catch (RuntimeException failure) {
                boolean timedOutSelection = currentPhase == Phase.TOOL_SELECTION
                        && prompt.getOptions() instanceof OpenAiChatOptions options
                        && (options.getTimeout() == null || options.getTimeout().compareTo(currentPhase.timeout) >= 0)
                        && deadline - System.nanoTime() >= Duration.ofSeconds(35).toNanos()
                        && selectionTimedOut(failure);
                if ((!timedOutSelection && !retryable(failure)) || Thread.currentThread().isInterrupted() || !reserveRetry()) {
                    throw new ProviderFailure();
                }
                if (rateLimited(failure)) {
                    if (deadline - System.nanoTime() < Duration.ofSeconds(4).toNanos()) throw new ProviderFailure();
                    try {
                        Thread.sleep(2000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        throw new ProviderFailure();
                    }
                }
                try {
                    return attempt(prompt);
                } catch (RuntimeException retryFailed) {
                    throw new ProviderFailure();
                }
            }
        }

        boolean reserveRetry() {
            if (retried || deadline - System.nanoTime() < Duration.ofSeconds(2).toNanos()) return false;
            retried = true;
            progress.accept(new Step(Stage.RETRY, null));
            return true;
        }

        private ChatResponse attempt(Prompt prompt) {
            calls++;
            long startedAt = System.nanoTime();
            long remainingMillis = Duration.ofNanos(deadline - startedAt).toMillis();
            if (remainingMillis < 1) {
                LOG.warn("Analysis provider failure phase={} call={} category=EXECUTION_DEADLINE", phase, calls);
                throw new ProviderFailure();
            }
            long timeoutMillis = Math.min(phase.timeout.toMillis(), remainingMillis);
            var request = prompt;
            if (prompt.getOptions() instanceof OpenAiChatOptions openAi) {
                if (openAi.getTimeout() != null) timeoutMillis = Math.min(timeoutMillis, openAi.getTimeout().toMillis());
                request = new Prompt(prompt.getInstructions(),
                        openAi.mutate().timeout(Duration.ofMillis(timeoutMillis)).build());
            }
            var transport = new Transport();
            ChatResponse response;
            TRANSPORT.set(transport);
            try {
                response = model.call(request);
            } catch (RuntimeException failure) {
                logFailure(failure, transport, startedAt, timeoutMillis);
                throw failure;
            } finally {
                TRANSPORT.remove();
            }
            LOG.debug("Analysis provider timing phase={} call={} httpStatus={} requestBytes={} elapsedMs={} timeoutMs={}",
                    phase, calls, transport.httpStatus, transport.requestBytes, elapsedMillis(startedAt), timeoutMillis);
            if (response != null && response.getMetadata().getUsage() != null) {
                var usage = response.getMetadata().getUsage();
                LOG.debug("Analysis token usage input={} output={}", usage.getPromptTokens(), usage.getCompletionTokens());
            }
            var result = response == null ? null : response.getResult();
            finish = result == null ? FinishReasonCategory.UNSPECIFIED : result.getMetadata().getFinishReasonCategory();
            toolCalls = result == null ? 0 : result.getOutput().getToolCalls().size();
            String text = result == null ? null : result.getOutput().getText();
            contentLength = text == null ? 0 : text.length();
            LOG.debug("Analysis provider reply phase={} call={} finish={} nativeToolCalls={} contentChars={}",
                    phase, calls, finish, toolCalls, contentLength);
            return response;
        }

        void logRejection(InvalidOutput rejection) {
            LOG.warn("Analysis rejected phase={} call={} reason={} finish={} nativeToolCalls={} contentChars={}",
                    phase, calls, rejection.problem, finish, toolCalls, contentLength);
        }

        void logArgumentRejection(AnalysisMetrics.Tool tool, ToolArguments.Validation validation, String arguments) {
            LOG.warn("Analysis tool arguments rejected phase={} call={} tool={} validation={} argumentChars={} shape={}",
                    phase, calls, tool, validation, arguments == null ? 0 : arguments.length(), ToolArguments.shape(arguments));
        }

        void logToolMismatch(AnalysisMetrics.Tool expected, AnalysisMetrics.Tool returned, boolean functionType) {
            LOG.warn("Analysis tool selection mismatch phase={} call={} expected={} recognizedTool={} functionType={}",
                    phase, calls, expected, returned, functionType);
        }

        private void logFailure(RuntimeException failure, Transport transport, long startedAt, long timeoutMillis) {
            Integer status = transport.httpStatus;
            Throwable root = failure;
            boolean io = false;
            String category = null;
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof OpenAIServiceException service) status = service.statusCode();
                if (cause instanceof OpenAIIoException) io = true;
                if (category == null) category = transportCategory(cause);
                root = cause;
            }
            if (category == null) category = io ? "IO" : status != null && status >= 400 ? "HTTP" : "CLIENT";
            LOG.warn("Analysis provider failure phase={} call={} category={} httpStatus={} exception={} cause={} rootCause={} requestBytes={} elapsedMs={} timeoutMs={}",
                    phase, calls, category, status, failure.getClass().getSimpleName(),
                    failure.getCause() == null ? null : failure.getCause().getClass().getSimpleName(),
                    root.getClass().getSimpleName(), transport.requestBytes, elapsedMillis(startedAt), timeoutMillis);
        }

        private static String transportCategory(Throwable cause) {
            if (cause instanceof HttpConnectTimeoutException) return "CONNECT_TIMEOUT";
            if (cause instanceof SocketTimeoutException) return "SOCKET_TIMEOUT";
            if (cause instanceof HttpTimeoutException) return "REQUEST_TIMEOUT";
            if (cause instanceof InterruptedIOException) {
                return "timeout".equals(cause.getMessage()) ? "REQUEST_TIMEOUT" : "INTERRUPTED_IO";
            }
            if (cause instanceof UnknownHostException) return "DNS";
            if (cause instanceof SSLException) return "TLS";
            if (cause instanceof ConnectException) return "CONNECT";
            if (cause instanceof SocketException) return "SOCKET_IO";
            return null;
        }

        private static long elapsedMillis(long startedAt) {
            return Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
        }

        private static boolean selectionTimedOut(Throwable error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException
                        || cause instanceof InterruptedIOException && "timeout".equals(cause.getMessage())) return true;
            }
            return false;
        }

        private static boolean rateLimited(Throwable error) {
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof OpenAIServiceException service) return service.statusCode() == 429;
            }
            return false;
        }

        private static boolean retryable(Throwable error) {
            boolean io = false;
            for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                if (cause instanceof SSLException || cause instanceof UnknownHostException) return false;
                if (cause instanceof InterruptedIOException || cause instanceof HttpTimeoutException) return false;
                if (cause instanceof OpenAIServiceException service) {
                    return service.statusCode() == 429 || service.statusCode() >= 500;
                }
                if (cause instanceof OpenAIIoException) io = true;
            }
            return io;
        }
    }

    static final class InvalidOutput extends RuntimeException {
        private final Problem problem;

        InvalidOutput(Problem problem) {
            this.problem = problem;
        }
    }
    static final class ProviderFailure extends RuntimeException {}
    static final class DataFailure extends RuntimeException {}
}
