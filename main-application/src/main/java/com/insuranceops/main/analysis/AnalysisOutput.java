package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.insuranceops.main.analysis.AnalysisMetrics.Metric;
import com.insuranceops.main.analysis.AnalysisMetrics.Product;
import com.insuranceops.main.analysis.AnalysisMetrics.Scope;
import com.insuranceops.main.analysis.AnalysisMetrics.Tool;
import com.insuranceops.main.analysis.AnalysisMetrics.Value;

final class AnalysisOutput {
    private AnalysisOutput() {}

    enum Status { COMPLETED, UNSUPPORTED, NO_DATA, INVALID_REQUEST, PROVIDER_FAILURE, INVALID_RESPONSE, DATA_FAILURE, UNAVAILABLE, BUSY }
    enum Stage {
        ANALYSIS_STARTED, TOOL_STARTED, TOOL_COMPLETED, FINDINGS_STARTED, ANALYSIS_VALIDATED,
        REPORTING_STARTED, REPORTING_COMPLETED, RETRY
    }

    record Step(Stage stage, Tool tool) {}
    record Result(Status status, Scope scope, List<Observation> findings, List<Priority> priorities,
                  List<PortfolioMetric> portfolioMetrics) {
        static Result status(Status status, Scope scope) {
            return new Result(status, scope, List.of(), List.of(), List.of());
        }
    }
    record PortfolioMetric(Metric metric, String label, String currency, String total, String vehicle, String home) {
        static List<PortfolioMetric> summarize(Collection<Evidence> evidence, Scope scope) {
            var currencies = evidence.stream()
                    .filter(fact -> fact.source() == Tool.PORTFOLIO
                            && fact.from().equals(scope.from()) && fact.to().equals(scope.to())
                            && (scope.product() == null || fact.product() == scope.product()))
                    .collect(Collectors.groupingBy(Evidence::currency, TreeMap::new, Collectors.toList()));
            var result = new ArrayList<PortfolioMetric>();
            for (var currency : currencies.entrySet()) {
                for (var metric : List.of(Metric.POLICIES, Metric.PREMIUM, Metric.IN_FORCE)) {
                    var products = currency.getValue().stream().filter(fact -> fact.metric() == metric)
                            .collect(Collectors.toMap(Evidence::product, Evidence::value));
                    if (products.isEmpty()) continue;
                    var total = products.values().stream().map(BigDecimal::new).reduce(BigDecimal.ZERO, BigDecimal::add);
                    result.add(new PortfolioMetric(metric, metric.label, currency.getKey(), total.toPlainString(),
                            products.get(Product.VEHICLE), products.get(Product.HOME)));
                }
            }
            return List.copyOf(result);
        }
    }
    record Evidence(String id, Tool source, Metric metric, String label, Product product, String currency, LocalDate from,
                    LocalDate to, String value, OffsetDateTime refreshedAt) {
        Evidence(String id, Tool source, Value value) {
            this(id, source, value.metric(), value.metric().label, value.product(), value.currency(), value.from(), value.to(),
                    value.value().toPlainString(), value.refreshedAt());
        }
    }
    record Observation(int finding, Evidence evidence, Evidence comparison, String difference) {
        static Observation of(int index, Evidence evidence, Evidence comparison) {
            return new Observation(index, evidence, comparison, comparison == null ? null :
                    new BigDecimal(evidence.value()).subtract(new BigDecimal(comparison.value())).toPlainString());
        }
    }
    record Priority(int id, int finding, String risk, String recommendation) {}

    record AnalystDecision(Boolean supported, List<String> findings) {}
    record ReportDecision(List<Integer> highlights, List<Integer> priorities) {}
    record Advice(Integer finding, Action action) {}

    enum Action {
        REVIEW_ARREARS("Tahsilat takibi"),
        REVIEW_OPEN_CLAIMS("Açık dosya takibi"),
        PLAN_RENEWALS("Yenileme planı"),
        CHECK_VARIANCE("Gösterge farkı"),
        MONITOR_PORTFOLIO("Gösterge takibi");

        private final String risk;

        Action(String risk) {
            this.risk = risk;
        }

        boolean matches(Observation observation) {
            var metric = observation.evidence().metric();
            boolean positive = new BigDecimal(observation.evidence().value()).signum() > 0;
            return switch (this) {
                case REVIEW_ARREARS -> positive && (metric == Metric.OVERDUE || metric == Metric.OVERDUE_COUNT);
                case REVIEW_OPEN_CLAIMS -> positive && metric == Metric.OPEN_CLAIMS;
                case PLAN_RENEWALS -> positive && metric == Metric.RENEWALS;
                case CHECK_VARIANCE -> observation.difference() != null && new BigDecimal(observation.difference()).signum() != 0;
                case MONITOR_PORTFOLIO -> true;
            };
        }

        Priority priority(int id, Observation observation) {
            var evidence = observation.evidence();
            String product = evidence.product() == Product.VEHICLE ? "Araç" : "Konut";
            String metric = evidence.label().toLowerCase(Locale.forLanguageTag("tr-TR"));
            String recommendation = switch (this) {
                case REVIEW_ARREARS -> product + " poliçelerinde geciken taksitleri vade sırasına göre inceleyin.";
                case REVIEW_OPEN_CLAIMS -> product + " hasar dosyalarında açık kayıtları bildirim tarihine göre önceliklendirin.";
                case PLAN_RENEWALS -> product + " poliçelerinde yenileme görüşmelerini teminat bitiş tarihine göre planlayın.";
                case CHECK_VARIANCE -> observation.comparison().product() == evidence.product()
                        ? product + " için " + metric + " göstergesinin dönemler arasındaki farkını kayıtlarla karşılaştırın."
                        : "Araç ve konut için " + metric + " farkını dayanak kayıtlarla karşılaştırın.";
                case MONITOR_PORTFOLIO -> product + " için " + metric + " göstergesini sonraki dönemde aynı kapsamla izleyin.";
            };
            return new Priority(id, observation.finding(), risk, recommendation);
        }
    }
}
