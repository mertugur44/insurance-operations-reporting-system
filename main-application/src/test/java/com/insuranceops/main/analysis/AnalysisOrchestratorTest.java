package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.insuranceops.main.reporting.AnalysisData;
import com.openai.errors.OpenAIIoException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.metadata.ChatGenerationMetadata;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisOutput.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AnalysisOrchestratorTest {
    static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    static final LocalDate TO = FROM.plusMonths(1).minusDays(1);
    private final AnalysisModel config = mock(AnalysisModel.class);
    private final AnalysisData data = mock(AnalysisData.class);
    private final ChatModel chat = mock(ChatModel.class);
    private final AnalysisOrchestrator orchestrator = new AnalysisOrchestrator(config,
            new OperationsAnalysisAgent(data), new ReportingAgent());
    private final List<Step> steps = new ArrayList<>();

    @Test
    void showsOnlySelectableMonthlyIdsForEachPeriod() {
        enable();
        var from = FROM.minusMonths(7);
        var months = java.util.stream.IntStream.range(0, 8).mapToObj(index -> {
            var month = from.plusMonths(index);
            return new Value(Metric.PREMIUM, Product.HOME, "TRY", month, month.plusMonths(1).minusDays(1),
                    BigDecimal.valueOf(500L + index));
        }).toList();
        when(data.read(eq(Tool.MONTHLY), any())).thenReturn(months);
        when(chat.call(any(Prompt.class))).thenReturn(calls(call(Tool.MONTHLY.name)), answer("Veriler alındı.")).thenAnswer(invocation -> {
            String text = invocation.<Prompt>getArgument(0).getUserMessage().getText();
            var payload = AnalysisModel.JSON.readTree(text.substring(text.lastIndexOf('\n') + 1));
            assertThat(payload.propertyNames()).containsExactly("options");
            var ids = payload.path("options").values().stream().map(row -> row.path(0).asString()).toList();
            assertThat(ids).containsExactly("C7", "C6", "C5", "C4", "C3", "C2", "C1", "F1");
            return answer("{\"supported\":true,\"findings\":[\"" + ids.get(0) + "\"]}");
        }).thenReturn(answer("{\"highlights\":[1],\"priorities\":[1]}"));

        assertThat(orchestrator.run(new AnalysisOrchestrator.Request("Ay ay yazılan primi karşılaştır.",
                from, TO, null), steps::add).status()).isEqualTo(Status.COMPLETED);
    }

    @Test
    void offersDueAmountsWithoutConfusingThemWithOverdueAmounts() {
        enable();
        when(data.read(eq(Tool.PAYMENTS), any())).thenReturn(List.of(
                new Value(Metric.OVERDUE, Product.HOME, "TRY", FROM, TO, BigDecimal.TEN),
                new Value(Metric.DUE, Product.HOME, "TRY", FROM, TO, BigDecimal.valueOf(23)),
                new Value(Metric.PAID, Product.HOME, "TRY", FROM, TO, BigDecimal.ONE)));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call(Tool.PAYMENTS.name)), answer("Veriler alındı.")).thenAnswer(invocation -> {
            String text = invocation.<Prompt>getArgument(0).getUserMessage().getText();
            var payload = AnalysisModel.JSON.readTree(text.substring(text.lastIndexOf('\n') + 1));
            assertThat(payload.path("evidence").values()).extracting(row -> row.path(2).asString())
                    .containsExactly("OVERDUE", "DUE", "PAID");
            return answer("{\"supported\":true,\"findings\":[\"F2\"]}");
        }).thenReturn(answer("{\"highlights\":[1],\"priorities\":[1]}"));

        var result = run("Vadesi gelen taksitlerin toplamı ne kadar?");
        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).singleElement().satisfies(finding ->
                assertThat(finding.evidence().metric()).isEqualTo(Metric.DUE));
    }

    @Test
    void rejectsAMonthlySelectionThatUsesAReferenceOnlyFact() {
        enable();
        var prior = FROM.minusMonths(1);
        when(data.read(eq(Tool.MONTHLY), any())).thenReturn(List.of(
                new Value(Metric.PAID, Product.HOME, "TRY", prior, FROM.minusDays(1), new BigDecimal("500")),
                new Value(Metric.PAID, Product.HOME, "TRY", FROM, TO, new BigDecimal("700"))));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call(Tool.MONTHLY.name)),
                answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"F2\"]}"));

        assertThat(orchestrator.run(new AnalysisOrchestrator.Request("Ay ay tahsil edilen tutar nedir?",
                prior, TO, null), steps::add).status()).isEqualTo(Status.INVALID_RESPONSE);
        assertThat(steps).extracting(Step::stage).doesNotContain(Stage.REPORTING_STARTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Araç ve konut sigortalarından hangisinin prim tutarı daha yüksek?",
            "Konut ile araç sigortasında hangisinde daha fazla prim var?",
            "Araç ve konut primlerini kıyaslayın.",
            "En çok hangi sigorta türünden prim elde etmişiz?"
    })
    void routesNaturalLanguageProductPremiumComparisonsToPortfolio(String question) {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(
                premium(Product.VEHICLE, "TRY", "12345.67"), premium(Product.HOME, "TRY", "5432.10")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call(Tool.PORTFOLIO.name)),
                answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"C1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));

        var result = run(question);

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.evidence().product()).isEqualTo(Product.VEHICLE);
            assertThat(finding.comparison().product()).isEqualTo(Product.HOME);
            assertThat(finding.difference()).isEqualTo("6913.57");
        });
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chat, times(4)).call(prompts.capture());
        var selection = prompts.getAllValues().get(0);
        assertThat(((ToolCallingChatOptions) selection.getOptions()).getToolCallbacks()).hasSize(5);
        assertThat(selection.getUserMessage().getText()).contains(question);
        verify(data).read(eq(Tool.PORTFOLIO), any(Scope.class));
        verifyNoMoreInteractions(data);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void stillRejectsAProductOverrideOnARoutedPortfolioComparison(CapturedOutput output) {
        enable();
        when(chat.call(any(Prompt.class))).thenReturn(calls(new AssistantMessage.ToolCall(
                "call_portfolio", "function", "portfolio", "{\"product\":\"VEHICLE\"}")));

        assertThat(run("Araç ile konutun primi arasında hangisi daha yüksek?").status())
                .isEqualTo(Status.INVALID_RESPONSE);
        assertThat(output.getAll()).contains("phase=TOOL_SELECTION call=1 tool=PORTFOLIO validation=PRODUCT_MISMATCH");
        var prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chat).call(prompt.capture());
        assertThat(((ToolCallingChatOptions) prompt.getValue().getOptions()).getToolCallbacks()).hasSize(5);
        verifyNoInteractions(data);
    }

    @Test
    void executesRealSpringToolCallbackAndHandsExactValidatedEvidenceToReportingAgent() {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(
                premium(Product.VEHICLE, "TRY", "12345.67"), premium(Product.HOME, "TRY", "5432.10")));
        when(chat.call(any(Prompt.class))).thenReturn(
                calls(call("portfolio")),
                answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"C1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));

        var result = run("Deniz Yılmaz portföy primlerini karşılaştır");
        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).singleElement().satisfies(finding -> {
            assertThat(finding.evidence().value()).isEqualTo("12345.67");
            assertThat(finding.comparison().value()).isEqualTo("5432.10");
            assertThat(finding.difference()).isEqualTo("6913.57");
        });
        assertThat(result.priorities()).singleElement().satisfies(priority -> assertThat(priority.risk()).isEqualTo("Gösterge farkı"));
        assertThat(steps).extracting(Step::stage).containsExactly(Stage.ANALYSIS_STARTED, Stage.TOOL_STARTED,
                Stage.TOOL_COMPLETED, Stage.FINDINGS_STARTED, Stage.ANALYSIS_VALIDATED,
                Stage.REPORTING_STARTED, Stage.REPORTING_COMPLETED);

        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chat, times(4)).call(prompts.capture());
        var captured = prompts.getAllValues();
        assertThat(captured.get(0).getUserMessage().getText()).doesNotContain("Deniz", "Yılmaz");
        assertThat(((ToolCallingChatOptions) captured.get(0).getOptions()).getToolCallbacks()).hasSize(5);
        assertThat(captured.get(1).getInstructions()).anyMatch(ToolResponseMessage.class::isInstance);
        assertThat(captured.get(2).getUserMessage().getText()).contains("12345.67", "5432.10").doesNotContain("Veriler alındı.");
        assertThat(captured.get(3).getUserMessage().getText()).contains("12345.67", "5432.10", "6913.57")
                .doesNotContain("Deniz", "Yılmaz");
        assertThat(((OpenAiChatOptions) captured.get(3).getOptions()).getToolCallbacks()).isEmpty();
        verify(data).read(eq(Tool.PORTFOLIO), argThat(scope -> scope.from().equals(FROM) && scope.to().equals(TO)));
        verifyNoMoreInteractions(data);
    }

    @ParameterizedTest
    @CsvSource({
            "PORTFOLIO, Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.",
            "PAYMENTS, Gecikmiş ödemeleri ve tahsilat önceliklerini değerlendir.",
            "CLAIMS, 'Hasar dosyalarını, talep tutarlarını ve açık dosyaları incele.'",
            "RENEWALS, Yenileme dönemi yaklaşan poliçeleri incele.",
            "MONTHLY, 'Aylık performansı poliçe, prim, tahsilat ve hasar göstergelerine göre karşılaştır.'"
    })
    void eachPresetMakesOneNativeSelectionAndKeepsBothStructuredTurns(Tool tool, String question) {
        enable();
        when(data.read(eq(tool), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "28361.25")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call(tool.name)),
                answer("{\"supported\":true,\"findings\":[\"F1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));

        var result = run(question);

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings().get(0).evidence().value()).isEqualTo("28361.25");
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chat, times(3)).call(prompts.capture());
        assertThat(((ToolCallingChatOptions) prompts.getAllValues().get(0).getOptions()).getToolCallbacks())
                .singleElement().satisfies(callback -> assertThat(callback.getToolDefinition().name()).isEqualTo(tool.name));
        assertThat(AnalysisModel.JSON.readTree((String) ((OpenAiChatOptions) prompts.getAllValues().get(0).getOptions())
                .getToolChoice()).path("function").path("name").asString()).isEqualTo(tool.name);
        assertThat(prompts.getAllValues()).extracting(prompt -> ((OpenAiChatOptions) prompt.getOptions()).getTimeout().toSeconds())
                .containsExactly(20L, 28L, 25L);
        assertThat(steps).contains(new Step(Stage.TOOL_COMPLETED, tool), new Step(Stage.REPORTING_COMPLETED, null));
        verify(data).read(eq(tool), any(Scope.class));
        verifyNoMoreInteractions(data);
    }

    @Test
    void rejectsAProviderToolOutsideThePresetBeforeReadingData() {
        enable();
        when(chat.call(any(Prompt.class))).thenReturn(calls(call(Tool.MONTHLY.name)));

        assertThat(run("Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.").status())
                .isEqualTo(Status.INVALID_RESPONSE);
        verify(chat, times(2)).call(any(Prompt.class));
        verifyNoInteractions(data);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void correctsOnePortfolioNameMismatchWithoutForwardingTheRejectedCall(CapturedOutput output) {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "28901.50")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("unknown-name-with-private-data")),
                calls(call(Tool.PORTFOLIO.name)),
                answer("{\"supported\":true,\"findings\":[\"F1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));

        var result = run("Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.");

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings().get(0).evidence().value()).isEqualTo("28901.50");
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chat, times(4)).call(prompts.capture());
        assertThat(prompts.getAllValues().get(1).getInstructions()).hasSize(2);
        assertThat(prompts.getAllValues().get(1).getSystemMessage().getText())
                .contains("portfolio").doesNotContain("monthly_performance", "unknown-name-with-private-data");
        assertThat(output.getAll()).contains("expected=PORTFOLIO recognizedTool=null functionType=true")
                .doesNotContain("unknown-name-with-private-data");
        assertThat(steps).containsSubsequence(new Step(Stage.RETRY, null), new Step(Stage.TOOL_STARTED, Tool.PORTFOLIO));
        verify(data).read(eq(Tool.PORTFOLIO), any());
        verifyNoMoreInteractions(data);
    }

    @Test
    void remainsUnavailableWithoutExplicitConfiguration() {
        var disabled = new AnalysisModel(false, "a".repeat(32), "fake-token", AnalysisModel.DEFAULT_MODEL);
        var noToken = new AnalysisModel(true, "a".repeat(32), "", AnalysisModel.DEFAULT_MODEL);
        assertThat(disabled.available()).isEmpty();
        assertThat(noToken.available()).isEmpty();
        assertThat(run("Portföy analizi").status()).isEqualTo(Status.UNAVAILABLE);
        assertThat(steps).isEmpty();
        verifyNoInteractions(data, chat);
    }

    @Test
    void rejectsPersonalDataMutationsAndUnrelatedRequestsBeforeContactingTheModel() {
        enable();
        for (String question : List.of("Müşteri adresini göster", "poliçe güncelle",
                "Hasardaki musterinin telefonunu ver.")) {
            assertThat(run(question).status()).isEqualTo(Status.UNSUPPORTED);
        }
        assertThat(orchestrator.run(new AnalysisOrchestrator.Request("Portföy", TO, FROM, null), steps::add).status())
                .isEqualTo(Status.INVALID_REQUEST);
        verifyNoInteractions(data, chat);
    }

    @Test
    void keepsOrdinaryWordsWhileMaskingPolicyReferences() {
        assertThat(AnalysisQuestion.prepare("Aktif police adedi?")).isEqualTo("Aktif police adedi?");
        assertThat(AnalysisQuestion.prepare("POL-12345 için primler")).isEqualTo("[gizli] için primler");
    }

    @Test
    void removesIdentifiersBeforeEveryModelTurn() {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"F1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));
        String question = "Portföy toplamı? +90 (555) 000 00 00, a@example.test, 12345678901, "
                + "TR00 0000 0000 0000 0000 0000 00, POL-12345-ABCDE, ARC-2026-00001";
        assertThat(run(question).status()).isEqualTo(Status.COMPLETED);
        var prompts = ArgumentCaptor.forClass(Prompt.class);
        verify(chat, times(4)).call(prompts.capture());
        assertThat(prompts.getAllValues()).allSatisfy(prompt -> assertThat(prompt.getUserMessage().getText())
                .contains("Portföy toplamı?").doesNotContain("555", "example.test", "12345678901",
                        "TR00", "POL-12345", "ARC-2026", "ABCDE"));
    }

    @Test
    void rejectsUnrelatedQuestionsWithoutExecutingTools() {
        enable();
        when(chat.call(any(Prompt.class))).thenReturn(answer("{\"supported\":false,\"findings\":[]}"));
        for (String question : List.of("Hava nasıl?", "Aylık hava tahmini nasıl?", "Maç ne zaman bitecek?")) {
            assertThat(run(question).status()).isEqualTo(Status.UNSUPPORTED);
        }
        verifyNoInteractions(data);
    }

    @Test
    void doesNotCallReportingAgentWithoutSourceData() {
        enable();
        when(data.read(eq(Tool.CLAIMS), any())).thenReturn(List.of());
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("claims")),
                answer("{\"supported\":true,\"findings\":[]}"));
        assertThat(run("Hasar dosyaları").status()).isEqualTo(Status.NO_DATA);
        assertThat(steps).extracting(Step::stage).doesNotContain(Stage.REPORTING_STARTED);
        verify(chat, times(2)).call(any(Prompt.class));
    }

    @ParameterizedTest
    @EnumSource(Tool.class)
    void acceptsScopeEchoForEveryToolAndQueriesOnlyTheServerScope(Tool tool) {
        enable();
        when(data.read(eq(tool), any())).thenReturn(List.of());
        when(chat.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt selection = invocation.getArgument(0);
            assertThat(selection.getUserMessage().getText()).isEqualTo("Portföy ve prim analizi");
            return calls(new AssistantMessage.ToolCall("scope_echo", "function", tool.name,
                    "{\"from\":\"2026-11-01\",\"to\":\"2026-11-30\",\"product\":\"VEHICLE\"}"));
        }).thenReturn(answer("Veriler alındı."));
        var request = new AnalysisOrchestrator.Request("Portföy ve prim analizi", FROM, TO, Product.VEHICLE);
        var result = orchestrator.run(request, steps::add);
        assertThat(result.status()).isEqualTo(Status.NO_DATA);
        verify(data).read(tool, result.scope());
        assertThat(result.scope()).extracting(Scope::from, Scope::to, Scope::product)
                .containsExactly(FROM, TO, Product.VEHICLE);
        verifyNoMoreInteractions(data);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"from\":\"2026-01-01\"}", "{\"to\":\"2026-12-31\"}",
            "{\"product\":\"HOME\"}", "{\"asOf\":\"1990-01-01\"}", "{\"extra\":\"value\"}",
            "{\"from\":123}", "{\"from\":\"2026-11-01\",\"from\":\"2026-11-01\"}", "[]"})
    void rejectsSpoofedAndUnsupportedScopeBeforeExecutingATool(String arguments) {
        enable();
        when(chat.call(any(Prompt.class))).thenReturn(calls(
                new AssistantMessage.ToolCall("spoof", "function", Tool.PORTFOLIO.name, arguments)));
        var request = new AnalysisOrchestrator.Request("Portföy ve prim analizi", FROM, TO, Product.VEHICLE);
        assertThat(orchestrator.run(request, steps::add).status()).isEqualTo(Status.INVALID_RESPONSE);
        verifyNoInteractions(data);
    }

    @Test
    void blocksUnregisteredToolsAndUnsolicitedArgumentsBeforeCallingAnyTool() {
        enable();
        when(chat.call(any(Prompt.class))).thenReturn(
                calls(call("execute_sql")),
                calls(new AssistantMessage.ToolCall("c2", "function", "portfolio", "{\"sql\":\"SELECT id FROM customer\"}")));
        assertThat(run("Portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        assertThat(run("Portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        verifyNoInteractions(data);
    }

    @Test
    void blocksRepeatedToolEvenIfItUsesANewCallId() {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")),
                calls(new AssistantMessage.ToolCall("second", "function", "portfolio", "{}")));
        assertThat(run("Portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        verify(data, times(1)).read(eq(Tool.PORTFOLIO), any());
    }

    @Test
    void enforcesTotalToolLimitBeforeDispatchingTheBatch() {
        enable();
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio"), call("claims"),
                call("payments"), call("renewals")));
        assertThat(run("Portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        verifyNoInteractions(data);
    }

    @Test
    void keepsEveryValidatedTopicWhenTheReporterHighlightsOnlyOne() {
        enable();
        when(data.read(eq(Tool.PAYMENTS), any())).thenReturn(List.of(
                new Value(Metric.PAID, Product.HOME, "TRY", FROM, TO, BigDecimal.TEN),
                new Value(Metric.DUE, Product.HOME, "TRY", FROM, TO, BigDecimal.ONE)));
        when(data.read(eq(Tool.CLAIMS), any())).thenReturn(List.of(
                new Value(Metric.CLAIMS, Product.HOME, "TRY", FROM, TO, BigDecimal.ONE)));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("payments"), call("claims")), answer("Tamam"),
                answer("{\"supported\":true,\"findings\":[\"F1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":[1]}"));
        var result = run("Tahsilat ve bildirilen hasarları incele.");
        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).extracting(item -> item.evidence().metric())
                .containsExactly(Metric.PAID, Metric.CLAIMS);
    }

    @Test
    void retriesAnInvalidPresetIdOnlyOnceAndStillRejectsInventedEvidence() {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")),
                answer("{\"supported\":true,\"findings\":[\"F99\"]}"),
                answer("{\"supported\":true,\"findings\":[\"F98\"]}"));
        assertThat(run("Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.").status())
                .isEqualTo(Status.INVALID_RESPONSE);
        verify(chat, times(3)).call(any(Prompt.class));
        verify(data).read(eq(Tool.PORTFOLIO), any());
    }

    @Test
    void rejectsUnverifiableIdsExtraFieldsAndCrossCurrencyComparisons() {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(
                premium(Product.VEHICLE, "TRY", "10"), premium(Product.HOME, "EUR", "20")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"F99\"]}"),
                calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[{\"evidence\":\"F1\",\"value\":20}]}"),
                calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"C1\"]}"));
        for (int i = 0; i < 3; i++) assertThat(run("Portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        assertThat(steps).extracting(Step::stage).doesNotContain(Stage.REPORTING_STARTED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[2]", "[1,1]", "[{\"finding\":1,\"action\":\"PLAN_RENEWALS\"}]"})
    void rejectsReportingAdviceOutsideTheServerOptions(String reply) {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":true,\"findings\":[\"F1\"]}"),
                answer("{\"highlights\":[1],\"priorities\":" + reply + "}"));
        assertThat(run("Portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        assertThat(steps).extracting(Step::stage).doesNotContain(Stage.REPORTING_COMPLETED);
    }

    @ParameterizedTest
    @CsvSource({
            "MONTHLY, 2, 'Aylık performansı poliçe, prim, tahsilat ve hasar göstergelerine göre karşılaştır.'",
            "PAYMENTS, 3, Gecikmiş ödemeleri ve tahsilat önceliklerini değerlendir."
    })
    void doesNotSendTheSameInferenceAgainAfterFindingsOrReportTimesOut(Tool tool, int failedCall, String question) {
        enable();
        when(data.read(eq(tool), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        var attempts = new ArrayList<Prompt>();
        when(chat.call(any(Prompt.class))).thenAnswer(invocation -> {
            attempts.add(invocation.getArgument(0));
            if (attempts.size() == failedCall) throw new OpenAIIoException("provider I/O", new SocketTimeoutException());
            if (attempts.size() == 1) return calls(call(tool.name));
            return answer("{\"supported\":true,\"findings\":[\"F1\"]}");
        });

        assertThat(run(question).status()).isEqualTo(Status.PROVIDER_FAILURE);
        assertThat(attempts).hasSize(failedCall);
        assertThat(steps).extracting(Step::stage).doesNotContain(Stage.RETRY, Stage.REPORTING_COMPLETED);
    }

    @Test
    void offersRenewalPlanningOnlyForPositiveCountsAndIncludesTheChosenFinding() {
        enable();
        when(data.read(eq(Tool.RENEWALS), any())).thenReturn(List.of(
                new Value(Metric.RENEWALS, Product.HOME, "TRY", FROM, TO, BigDecimal.ZERO),
                new Value(Metric.RENEWALS, Product.VEHICLE, "TRY", FROM, TO, new BigDecimal("12"))));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("renewals")),
                answer("{\"supported\":true,\"findings\":[\"F1\",\"F2\"]}"))
                .thenAnswer(invocation -> {
                    var reportPrompt = invocation.<Prompt>getArgument(0).getUserMessage().getText();
                    assertThat(reportPrompt).contains("[1,1,\"MONITOR_PORTFOLIO\"]", "[2,2,\"PLAN_RENEWALS\"]")
                            .doesNotContain("1,\"PLAN_RENEWALS\"");
                    return answer("{\"highlights\":[1],\"priorities\":[2]}");
                });

        var result = run("Yenileme dönemi yaklaşan poliçeleri incele.");

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.findings()).extracting(Observation::finding).containsExactly(1, 2);
        assertThat(result.priorities()).containsExactly(new Priority(2, 2, "Yenileme planı",
                "Araç poliçelerinde yenileme görüşmelerini teminat bitiş tarihine göre planlayın."));
    }

    @Test
    void retriesOnlyOneTransientFailureAndNeverReturnsProviderMessages() {
        enable();
        when(chat.call(any(Prompt.class))).thenThrow(new OpenAIIoException("internal-token-like-message"))
                .thenThrow(new OpenAIIoException("raw-provider-error"));
        var result = run("Portföy");
        assertThat(result.status()).isEqualTo(Status.PROVIDER_FAILURE);
        assertThat(AnalysisModel.JSON.writeValueAsString(result)).doesNotContain("token", "raw-provider");
        assertThat(steps).extracting(Step::stage).containsExactly(Stage.ANALYSIS_STARTED, Stage.RETRY);
        verify(chat, times(2)).call(any(Prompt.class));
        verifyNoInteractions(data);
    }

    @Test
    void modelCanRejectARecognizedButUnsupportedQuestionAndToolFailuresStayPrivate() {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        when(chat.call(any(Prompt.class))).thenReturn(calls(call("portfolio")), answer("Veriler alındı."),
                answer("{\"supported\":false,\"findings\":[]}"), calls(call("claims")));
        when(data.read(eq(Tool.CLAIMS), any())).thenThrow(new IllegalStateException("private Oracle exception"));
        assertThat(run("Hasar").status()).isEqualTo(Status.UNSUPPORTED);
        assertThat(run("Hasar").status()).isEqualTo(Status.DATA_FAILURE);
        assertThat(steps).extracting(Step::stage).doesNotContain(Stage.REPORTING_STARTED);
    }

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void rejectsTextualToolCallsAndTruncatedJsonWithSanitizedDiagnostics(CapturedOutput output) {
        enable();
        when(data.read(eq(Tool.PORTFOLIO), any())).thenReturn(List.of(premium(Product.HOME, "TRY", "10")));
        var truncated = new ChatResponse(List.of(new Generation(
                new AssistantMessage("{\"supported\":true,\"findings\":[\"F1\"]}"),
                ChatGenerationMetadata.builder().finishReason("length").build())));
        when(chat.call(any(Prompt.class))).thenReturn(answer("fake-secret-text {tool:portfolio}"),
                calls(call("portfolio")), answer("Veriler alındı."), truncated);
        assertThat(run("Deniz Yılmaz portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        assertThat(run("Deniz Yılmaz portföy").status()).isEqualTo(Status.INVALID_RESPONSE);
        assertThat(output.getAll()).contains("phase=TOOL_SELECTION call=1 reason=MISSING_NATIVE_TOOL_CALL",
                "phase=FINDINGS call=3 reason=TRUNCATED").doesNotContain("fake-secret-text", "Deniz", "Yılmaz", "Veriler alındı");
        verify(data, times(1)).read(eq(Tool.PORTFOLIO), any());
    }

    private void enable() {
        when(config.available()).thenReturn(Optional.of(chat));
    }

    private Result run(String question) {
        return orchestrator.run(new AnalysisOrchestrator.Request(question, FROM, TO, null), steps::add);
    }

    static Value premium(Product product, String currency, String amount) {
        return new Value(Metric.PREMIUM, product, currency, FROM, TO, new BigDecimal(amount));
    }

    static AssistantMessage.ToolCall call(String name) {
        return new AssistantMessage.ToolCall("call_" + name, "function", name, "{}");
    }

    static ChatResponse calls(AssistantMessage.ToolCall... calls) {
        return new ChatResponse(List.of(new Generation(AssistantMessage.builder().content("").toolCalls(List.of(calls)).build())));
    }

    static ChatResponse answer(String answer) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(answer))));
    }
}
