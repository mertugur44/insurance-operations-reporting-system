package com.insuranceops.main.analysis;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.HashSet;
import java.util.List;

import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import static com.insuranceops.main.analysis.AnalysisMetrics.Scope;
import static com.insuranceops.main.analysis.AnalysisModel.*;
import static com.insuranceops.main.analysis.AnalysisOutput.*;

@Component
@Profile("oracle")
final class ReportingAgent {
    private static final String INSTRUCTIONS = """
            MU Sigorta yönetim raporu için doğrulanmış bulguları önem sırasına koy.
            Satır sırası: bulgu numarası, gösterge, ürün, para birimi, başlangıç, bitiş, değer, karşılaştırma, fark.
            Öneri satırı: öneri numarası, bulgu numarası, işlem. Aynı numarayı tekrar seçme.
            highlights için bulgu numaralarını, priorities için 1–3 öneri numarasını kullan.
            Her iki liste de dolu olmalı. Yalnızca verilen numaraları seç. Sadece JSON döndür.
            Örnek: {"highlights":[1,2],"priorities":[3]}
            """;

    Result report(Session session, String question, Scope scope, List<Observation> observations, Integer requiredFinding,
                  List<PortfolioMetric> portfolioMetrics) {
        var choices = new ArrayList<Advice>();
        var rows = new ArrayList<List<Object>>();
        for (var observation : observations) {
            for (var action : Action.values()) {
                if (action.matches(observation)) choices.add(new Advice(observation.finding(), action));
            }
            var fact = observation.evidence();
            var comparison = observation.comparison();
            rows.add(List.of(observation.finding(), fact.metric(), fact.product(), fact.currency(), fact.from(),
                    fact.to(), fact.value(), comparison == null ? List.of()
                            : List.of(comparison.product(), comparison.from(), comparison.to(), comparison.value()),
                    observation.difference() == null ? "" : observation.difference()));
        }
        var offered = new ArrayList<List<Object>>();
        for (int index = 0; index < choices.size(); index++) {
            var choice = choices.get(index);
            offered.add(List.of(index + 1, choice.finding(), choice.action()));
        }
        var response = session.call(Phase.REPORT, new Prompt(List.of(new SystemMessage(INSTRUCTIONS),
                new UserMessage(question + "\nBulgular: " + JSON.writeValueAsString(rows)
                        + "\nÖneriler: " + JSON.writeValueAsString(offered))), session.jsonOptions()));
        var decision = parse(response, ReportDecision.class);
        if (decision.highlights() == null || decision.highlights().isEmpty() ||
                decision.highlights().size() > observations.size() || decision.priorities() == null ||
                decision.priorities().isEmpty() || decision.priorities().size() > 3) {
            throw new InvalidOutput(Problem.INVALID_REPORT_STRUCTURE);
        }
        var included = new LinkedHashSet<Integer>();
        for (Integer number : decision.highlights()) {
            if (number == null || number < 1 || number > observations.size() || !included.add(number)) {
                throw new InvalidOutput(Problem.INVALID_REPORT_HIGHLIGHT);
            }
        }
        var seen = new HashSet<Integer>();
        var priorities = new ArrayList<Priority>();
        for (Integer number : decision.priorities()) {
            if (number == null || number < 1 || number > choices.size() || !seen.add(number)) {
                throw new InvalidOutput(Problem.INVALID_REPORT_ADVICE);
            }
            var choice = choices.get(number - 1);
            included.add(choice.finding());
            priorities.add(choice.action().priority(number, observations.get(choice.finding() - 1)));
        }
        if (requiredFinding != null) included.add(requiredFinding);
        // Ranking must not drop a topic that the analyst already validated.
        if (observations.stream().map(item -> item.evidence().source()).distinct().count() > 1) {
            observations.forEach(item -> included.add(item.finding()));
        }
        var findings = included.stream().map(number -> observations.get(number - 1)).toList();
        return new Result(Status.COMPLETED, scope, findings, List.copyOf(priorities), portfolioMetrics);
    }
}
