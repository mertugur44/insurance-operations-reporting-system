package com.insuranceops.main.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import com.insuranceops.main.reporting.AnalysisData;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.FinishReasonCategory;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingManager;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.ai.tool.function.FunctionToolCallback;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import static com.insuranceops.main.analysis.AnalysisMetrics.*;
import static com.insuranceops.main.analysis.AnalysisModel.*;
import static com.insuranceops.main.analysis.AnalysisOutput.*;

@Component
@Profile("oracle")
final class OperationsAnalysisAgent {
    private static final int MAX_TOOLS = 3;
    private static final int MAX_FINDINGS = 6;
    private static final int MAX_EVIDENCE = 240;
    private static final int MAX_EVIDENCE_BYTES = 24 * 1024;
    private static final Map<String, Tool> ALLOWED = Arrays.stream(Tool.values())
            .collect(Collectors.toUnmodifiableMap(tool -> tool.name, tool -> tool));
    private static final ToolCallingManager MANAGER = ToolCallingManager.builder()
            .resolutionFallbackEnabled(false).maxTotalToolCalls(MAX_TOOLS).maxCallsPerTool(1)
            .toolExecutionExceptionProcessor(new DefaultToolExecutionExceptionProcessor(true)).build();
    private static final String TOOL_INSTRUCTIONS = """
            Soruya uygun en fazla üç farklı sigorta veri aracını çağır. Veri yeterliyse dur.
            Aylık karşılaştırma için monthly_performance kullan.
            Kapsam alanlarını gönderirsen verilen from, to, product ve asOf değerlerini aynen kullan.
            Başka argüman ekleme. Araç satırı: kimlik, kaynak, gösterge, ürün, para birimi, başlangıç, bitiş, değer.
            """;
    private static final String PRESET_INSTRUCTIONS = """
            Yalnızca %s adlı işlevi, işlev adını değiştirmeden bir kez çağır.
            Argüman olarak {} gönder. Yanıt metni yazma.
            """;
    private static final String FINDINGS_INSTRUCTIONS = """
            Soruyla ilgili en fazla altı kimlik seç. Karşılaştırma isteniyorsa uygun bir karşılaştırma kimliğine öncelik ver.
            Kanıt satırı: kimlik, kaynak, gösterge, ürün, para birimi, başlangıç, bitiş, değer.
            Karşılaştırma satırı: kimlik, ilk kanıt, ikinci kanıt. Yalnızca verilen kimlikleri kullan.
            Karşılaştırma listesi boşsa yalnızca kanıt kimliklerini kullan.
            Her bulgunun ilk kanıtı farklı olsun. Yalnızca JSON döndür: {"supported":true,"findings":["F1"]}
            Konu desteklenmiyorsa {"supported":false,"findings":[]}
            """;
    private final AnalysisData data;

    OperationsAnalysisAgent(AnalysisData data) {
        this.data = data;
    }

    Findings analyze(Session session, String concepts, Scope scope, Tool preset, boolean requiresComparison,
                     Consumer<Step> progress) {
        var evidence = new LinkedHashMap<String, Evidence>();
        var permitted = preset == null ? List.of(Tool.values()) : List.of(preset);
        List<ToolCallback> tools = permitted.stream().map(tool -> callback(tool, scope, evidence, progress)).toList();
        String toolName = preset == null ? null : tools.get(0).getToolDefinition().name();
        String choice = toolName == null ? "required"
                : JSON.writeValueAsString(Map.of("type", "function", "function", Map.of("name", toolName)));
        var options = session.toolOptions(tools, choice);
        String request = concepts + "\n" + JSON.writeValueAsString(scope);
        String instructions = toolName == null ? TOOL_INSTRUCTIONS : PRESET_INSTRUCTIONS.formatted(toolName);
        var prompt = new Prompt(List.of(new SystemMessage(instructions), new UserMessage(request)), options);
        var executed = new HashSet<Tool>();
        var ids = new HashSet<String>();
        while (executed.size() < MAX_TOOLS) {
            var response = session.call(Phase.TOOL_SELECTION, prompt);
            validateReply(response);
            if (!response.hasToolCalls()) {
                if (executed.isEmpty() || response.hasFinishReasonCategory(FinishReasonCategory.TOOL_CALL)) {
                    throw new InvalidOutput(Problem.MISSING_NATIVE_TOOL_CALL);
                }
                break;
            }
            var calls = response.getResult().getOutput().getToolCalls();
            if (calls.isEmpty() || calls.size() + executed.size() > MAX_TOOLS || (preset != null && calls.size() != 1)) {
                throw new InvalidOutput(Problem.INVALID_TOOL_BATCH);
            }
            if (preset != null) {
                var call = calls.get(0);
                if (!toolName.equals(call.name()) || !"function".equals(call.type())) {
                    var returned = call.name() == null ? null : ALLOWED.get(call.name());
                    session.logToolMismatch(preset, returned, "function".equals(call.type()));
                    if (!session.reserveRetry()) throw new InvalidOutput(Problem.TOOL_NOT_ALLOWED);
                    prompt = new Prompt(List.of(new SystemMessage(instructions
                            + "Verilen işlevin tam adını kullan: " + toolName), new UserMessage(request)), options);
                    continue;
                }
            }
            for (var call : calls) {
                var tool = call.name() == null ? null : ALLOWED.get(call.name());
                if (tool == null || !permitted.contains(tool) || !"function".equals(call.type())) {
                    throw new InvalidOutput(Problem.TOOL_NOT_ALLOWED);
                }
                if (call.id() == null || call.id().isBlank() || !ids.add(call.id())) throw new InvalidOutput(Problem.INVALID_TOOL_ID);
                var scopeCheck = ToolArguments.validateScope(call.arguments(), scope);
                if (scopeCheck != ToolArguments.Validation.VALID) {
                    session.logArgumentRejection(tool, scopeCheck, call.arguments());
                    throw new InvalidOutput(Problem.INVALID_TOOL_ARGUMENTS);
                }
                if (!executed.add(tool)) throw new InvalidOutput(Problem.REPEATED_TOOL);
            }
            try {
                var history = MANAGER.executeToolCalls(prompt, response).conversationHistory();
                if (executed.size() == permitted.size() || executed.size() == MAX_TOOLS) break;
                var remaining = tools.stream().filter(callback ->
                        !executed.contains(ALLOWED.get(callback.getToolDefinition().name()))).toList();
                prompt = new Prompt(history, session.toolOptions(remaining, "auto"));
            } catch (RuntimeException failure) {
                throw new DataFailure();
            }
        }
        if (evidence.isEmpty()) return new Findings(Status.NO_DATA, List.of(), null, List.of());
        var monthlyMetric = preset == Tool.MONTHLY ? AnalysisQuestion.monthlyMetric(concepts) : null;
        var focusMetric = preset == Tool.PAYMENTS ? AnalysisQuestion.duePaymentMetric(concepts) : monthlyMetric;
        if (focusMetric != null) evidence.values().removeIf(fact -> fact.metric() != focusMetric);
        if (evidence.isEmpty()) return new Findings(Status.NO_DATA, List.of(), null, List.of());
        var comparisons = comparisons(evidence.values());
        var required = requiresComparison ? portfolioComparison(comparisons.values(), concepts) : null;
        var payload = new LinkedHashMap<String, Object>();
        Set<String> selectable = new HashSet<>(evidence.keySet());
        String instructionsForFindings = FINDINGS_INSTRUCTIONS;
        if (monthlyMetric != null) {
            // Offer one like-for-like period comparison per primary fact, with the nearest prior period first.
            var compared = new HashSet<String>();
            comparisons.values().removeIf(pair -> pair.first().product() != pair.second().product()
                    || !compared.add(pair.first().id()));
            selectable.removeAll(compared);
            required = comparisons.values().stream()
                    .max(Comparator.comparing((Comparison pair) -> pair.first().from())
                            .thenComparing(pair -> pair.first().currency().equals("TRY")))
                    .orElse(null);
            instructionsForFindings = """
                    Aylık bulgular için yalnızca options satırlarının başındaki kimliklerden bir ila altı farklı kimlik seç.
                    Satır sırası: kimlik, gösterge, ürün, para birimi, başlangıç, bitiş, değer, karşılaştırılan dönem.
                    Karşılaştırılan dönem varsa sırasıyla başlangıç, bitiş ve değeri içerir.
                    Sadece iki alanlı JSON döndür. supported true ise findings seçilen kimliklerin dizisi olmalı.
                    Konu desteklenmiyorsa {"supported":false,"findings":[]} döndür.
                    """;
        }
        selectable.addAll(comparisons.keySet());
        if (monthlyMetric != null) {
            var selectionIds = selectable.stream().sorted(Comparator
                            .comparing((String id) -> comparisons.containsKey(id)
                                    ? comparisons.get(id).first().from() : evidence.get(id).from())
                            .reversed().thenComparing(Comparator.naturalOrder()))
                    .limit(MAX_FINDINGS).toList();
            selectable.retainAll(selectionIds);
            payload.put("options", selectionIds.stream().map(id -> {
                var pair = comparisons.get(id);
                var first = pair == null ? evidence.get(id) : pair.first();
                var second = pair == null ? null : pair.second();
                return List.of(id, first.metric(), first.product(), first.currency(), first.from(), first.to(), first.value(),
                        second == null ? List.of() : List.of(second.from(), second.to(), second.value()));
            }).toList());
        } else {
            payload.put("evidence", compact(evidence.values()));
            payload.put("comparisons", comparisons.entrySet().stream()
                    .map(entry -> List.of(entry.getKey(), entry.getValue().first().id(), entry.getValue().second().id())).toList());
        }
        progress.accept(new Step(Stage.FINDINGS_STARTED, null));
        var synthesis = new Prompt(List.of(new SystemMessage(instructionsForFindings),
                new UserMessage(request + "\n" + JSON.writeValueAsString(payload))), session.jsonOptions());
        return validate(parse(session.call(Phase.FINDINGS, synthesis), AnalystDecision.class), evidence, comparisons,
                selectable, required, scope);
    }

    static List<List<Object>> compact(Collection<Evidence> evidence) {
        var rows = evidence.stream().map(fact -> List.<Object>of(fact.id(), fact.source(), fact.metric(), fact.product(),
                fact.currency(), fact.from(), fact.to(), fact.value())).toList();
        if (JSON.writeValueAsBytes(rows).length > MAX_EVIDENCE_BYTES) throw new DataFailure();
        return rows;
    }

    private ToolCallback callback(Tool tool, Scope scope, Map<String, Evidence> evidence, Consumer<Step> progress) {
        return FunctionToolCallback.builder(tool.name, (ToolArguments.ScopeEcho ignored) -> {
            progress.accept(new Step(Stage.TOOL_STARTED, tool));
            var values = data.read(tool, scope);
            if (values.size() + evidence.size() > MAX_EVIDENCE) throw new DataFailure();
            var selected = new ArrayList<Evidence>();
            for (var value : values) {
                String id = "F" + (evidence.size() + 1);
                var fact = new Evidence(id, tool, value);
                evidence.put(id, fact);
                selected.add(fact);
            }
            progress.accept(new Step(Stage.TOOL_COMPLETED, tool));
            return compact(selected);
        }).description(tool.description).inputType(ToolArguments.ScopeEcho.class)
                .inputSchema(ToolArguments.SCOPE_SCHEMA).build();
    }

    private static Findings validate(AnalystDecision decision, Map<String, Evidence> evidence,
                                     Map<String, Comparison> comparisons, Set<String> selectable,
                                     Comparison required, Scope scope) {
        if (decision.supported() == null || decision.findings() == null || decision.findings().size() > MAX_FINDINGS) {
            throw new InvalidOutput(Problem.INVALID_FINDING_STRUCTURE);
        }
        if (!decision.supported()) {
            if (!decision.findings().isEmpty()) throw new InvalidOutput(Problem.INVALID_FINDING_STRUCTURE);
            return new Findings(Status.UNSUPPORTED, List.of(), null, List.of());
        }
        if (decision.findings().isEmpty()) throw new InvalidOutput(Problem.INVALID_FINDING_STRUCTURE);
        var findings = new ArrayList<Observation>();
        var keys = new HashSet<String>();
        Integer requiredFinding = null;
        for (var id : decision.findings()) {
            if (id == null) throw new InvalidOutput(Problem.INVALID_EVIDENCE);
            var pair = comparisons.get(id);
            if (pair == null && id.startsWith("C")) throw new InvalidOutput(Problem.INVALID_COMPARISON);
            if (!selectable.contains(id)) throw new InvalidOutput(Problem.INVALID_EVIDENCE);
            var fact = pair == null ? evidence.get(id) : pair.first();
            var other = pair == null ? null : pair.second();
            if (fact == null || !keys.add(fact.id())) throw new InvalidOutput(Problem.INVALID_EVIDENCE);
            if (required != null && required.first().id().equals(fact.id())) {
                other = required.second();
                requiredFinding = findings.size() + 1;
            }
            findings.add(Observation.of(findings.size() + 1, fact, other));
        }
        if (required != null && requiredFinding == null) {
            if (findings.size() == MAX_FINDINGS) findings.remove(MAX_FINDINGS - 1);
            requiredFinding = findings.size() + 1;
            findings.add(Observation.of(requiredFinding, required.first(), required.second()));
        }
        return new Findings(Status.COMPLETED, List.copyOf(findings), requiredFinding,
                PortfolioMetric.summarize(evidence.values(), scope));
    }

    private static Comparison portfolioComparison(Collection<Comparison> comparisons, String concepts) {
        Metric preferred = Metric.POLICIES;
        if (concepts.contains("prim")) preferred = Metric.PREMIUM;
        else if (concepts.contains("aktif")) preferred = Metric.IN_FORCE;
        Metric preferredMetric = preferred;
        return comparisons.stream().filter(pair -> pair.first().source() == Tool.PORTFOLIO)
                .min(Comparator.comparing((Comparison pair) -> pair.first().metric() != preferredMetric)
                        .thenComparing(pair -> !pair.first().currency().equals("TRY")))
                .orElse(null);
    }

    private static Map<String, Comparison> comparisons(Collection<Evidence> evidence) {
        var candidates = new LinkedHashMap<String, Comparison>();
        for (var first : evidence) {
            for (var second : evidence) {
                if (first.product().compareTo(second.product()) < 0 && first.source() == second.source()
                        && first.metric() == second.metric() && first.currency().equals(second.currency())
                        && first.from().equals(second.from()) && first.to().equals(second.to())) {
                    candidates.put("C" + (candidates.size() + 1), new Comparison(first, second));
                }
            }
        }
        var monthly = evidence.stream().filter(fact -> fact.source() == Tool.MONTHLY)
                .collect(Collectors.groupingBy(fact -> new MonthlySeries(fact.metric(), fact.product(), fact.currency()),
                        LinkedHashMap::new, Collectors.toList()));
        for (var series : monthly.values()) {
            series.sort(Comparator.comparing(Evidence::from));
            for (int index = 1; index < series.size(); index++) {
                candidates.put("C" + (candidates.size() + 1), new Comparison(series.get(index), series.get(index - 1)));
            }
            if (series.size() > 2) {
                candidates.put("C" + (candidates.size() + 1), new Comparison(series.get(series.size() - 1), series.get(0)));
            }
        }
        return candidates;
    }

    private record MonthlySeries(Metric metric, Product product, String currency) {}
    private record Comparison(Evidence first, Evidence second) {}
    record Findings(Status status, List<Observation> observations, Integer requiredFinding,
                    List<PortfolioMetric> portfolioMetrics) {}
}
