package com.insuranceops.main.reporting;

import java.util.ArrayList;
import java.util.List;

import com.insuranceops.main.analysis.AnalysisMetrics.Metric;
import com.insuranceops.main.analysis.AnalysisMetrics.Product;
import com.insuranceops.main.analysis.AnalysisMetrics.Scope;
import com.insuranceops.main.analysis.AnalysisMetrics.Tool;
import com.insuranceops.main.analysis.AnalysisMetrics.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("oracle")
public class AnalysisData {
    private final ReportRepository reports;

    AnalysisData(ReportRepository reports) {
        this.reports = reports;
    }

    @Transactional(readOnly = true, timeout = 5)
    public List<Value> read(Tool tool, Scope scope) {
        var filter = new ReportFilter(scope.from(), scope.to(),
                scope.product() == null ? null : ReportFilter.Product.valueOf(scope.product().name()));
        if (tool == Tool.MONTHLY) {
            var values = new ArrayList<Value>();
            for (var month : reports.months(filter)) {
                var from = month.monthStart();
                var to = from.plusMonths(1).minusDays(1);
                var product = Product.valueOf(month.productType());
                var currency = month.currencyCode();
                var refreshedAt = month.refreshedAt();
                values.addAll(List.of(
                        new Value(Metric.POLICIES, product, currency, from, to, java.math.BigDecimal.valueOf(month.policyCount()), refreshedAt),
                        new Value(Metric.PREMIUM, product, currency, from, to, month.premiumTotal(), refreshedAt),
                        new Value(Metric.DUE, product, currency, from, to, month.paymentDueTotal(), refreshedAt),
                        new Value(Metric.PAID, product, currency, from, to, month.paymentPaidTotal(), refreshedAt),
                        new Value(Metric.CLAIMS, product, currency, from, to, java.math.BigDecimal.valueOf(month.claimCount()), refreshedAt),
                        new Value(Metric.CLAIMED, product, currency, from, to, month.claimTotal(), refreshedAt)));
            }
            return values;
        }
        return reports.analysis(tool, filter, scope.asOf()).stream()
                .map(row -> new Value(Metric.valueOf(row.metric()), Product.valueOf(row.productType()),
                        row.currencyCode(), scope.from(), scope.to(), row.total()))
                .toList();
    }
}
