package com.insuranceops.main.reporting;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.TreeMap;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import static com.insuranceops.main.reporting.ReportTable.Column.count;
import static com.insuranceops.main.reporting.ReportTable.Column.date;
import static com.insuranceops.main.reporting.ReportTable.Column.money;
import static com.insuranceops.main.reporting.ReportTable.Column.text;

@Service
@Profile("oracle")
class OperationsReportService {
    private final ReportRepository repository;

    OperationsReportService(ReportRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true, isolation = Isolation.SERIALIZABLE)
    List<ReportTable> load(ReportFilter filter) {
        var policies = repository.policies(filter);
        var payments = repository.payments(filter);
        var claims = repository.claims(filter);
        var months = repository.months(filter);
        var totals = new TreeMap<String, Totals>();
        for (var policy : policies) {
            var total = totals.computeIfAbsent(policy.currencyCode(), code -> new Totals());
            total.policies++;
            total.premiums = total.premiums.add(policy.premiumAmount());
        }
        for (var payment : payments) {
            var total = totals.computeIfAbsent(payment.currencyCode(), code -> new Totals());
            if (filter.contains(payment.dueOn())) {
                total.due = total.due.add(payment.amount());
            }
            if (filter.contains(utcDay(payment.paidAt()))) {
                total.received = total.received.add(payment.amount());
            }
        }
        for (var claim : claims) {
            var total = totals.computeIfAbsent(claim.currencyCode(), code -> new Totals());
            total.claims++;
            total.claimed = total.claimed.add(claim.claimedAmount());
        }

        return List.of(
                new ReportTable("Currency totals",
                        List.of(text("Currency", 72), count("Policies", 70), money("Premiums", 118),
                                money("Payments due", 118), money("Payments received", 118), count("Claims", 62),
                                money("Claimed amount", 118)),
                        totals.entrySet().stream().<List<?>>map(entry -> entry.getValue().row(entry.getKey())).toList()),
                new ReportTable("Policies",
                        List.of(text("Policy number", 194), text("Product", 62), text("Status", 78), date("Issued (UTC)"),
                                date("Coverage start"), date("Coverage end"), text("Currency", 60), money("Premium", 119)),
                        policies.stream().<List<?>>map(p -> List.of(p.policyNumber(), p.productType(), p.status(),
                                utcDay(p.issuedAt()), p.coverageStartOn(), p.coverageEndOn(), p.currencyCode(),
                                p.premiumAmount())).toList()),
                new ReportTable("Payments",
                        List.of(text("Payment ID", 76), text("Policy number", 194), text("Product", 62), text("Status", 74),
                                date("Due date"), date("Received (UTC)"), text("Currency", 60), money("Amount", 116)),
                        payments.stream().<List<?>>map(p -> Arrays.asList(Long.toString(p.id()), p.policyNumber(),
                                p.productType(), p.status(), p.dueOn(), utcDay(p.paidAt()), p.currencyCode(), p.amount()))
                                .toList()),
                new ReportTable("Claims",
                        List.of(text("Claim ID", 76), text("Policy number", 194), text("Product", 62), text("Status", 74),
                                date("Incident date"), date("Reported date"), text("Currency", 60),
                                money("Claimed amount", 116)),
                        claims.stream().<List<?>>map(c -> List.of(Long.toString(c.id()), c.policyNumber(), c.productType(),
                                c.status(), c.incidentOn(), c.reportedOn(), c.currencyCode(), c.claimedAmount())).toList()),
                new ReportTable("Monthly summary",
                        List.of(date("Month"), text("Product", 61), text("Currency", 66), count("Policies", 54),
                                money("Premiums", 82), count("Due count", 50), money("Due amount", 83),
                                count("Paid count", 50), money("Paid amount", 83), count("Claims", 48),
                                money("Claimed amount", 90)),
                        months.stream().<List<?>>map(m -> List.of(m.monthStart(), m.productType(), m.currencyCode(),
                                m.policyCount(), m.premiumTotal(), m.paymentDueCount(), m.paymentDueTotal(),
                                m.paymentPaidCount(), m.paymentPaidTotal(), m.claimCount(), m.claimTotal())).toList())
        );
    }

    private static LocalDate utcDay(OffsetDateTime timestamp) {
        return timestamp == null ? null : timestamp.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
    }

    private static class Totals {
        private long policies;
        private long claims;
        private BigDecimal premiums = BigDecimal.ZERO;
        private BigDecimal due = BigDecimal.ZERO;
        private BigDecimal received = BigDecimal.ZERO;
        private BigDecimal claimed = BigDecimal.ZERO;

        List<?> row(String currency) {
            return List.of(currency, policies, premiums, due, received, claims, claimed);
        }
    }
}
