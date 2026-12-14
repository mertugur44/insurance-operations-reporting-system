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
import static com.insuranceops.main.reporting.ReportTable.Column.month;
import static com.insuranceops.main.reporting.ReportTable.Column.text;
import static com.insuranceops.main.reporting.ReportLabels.product;
import static com.insuranceops.main.reporting.ReportLabels.status;

@Service
@Profile("oracle")
class OperationsReportService {
    private final ReportRepository repository;

    OperationsReportService(ReportRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true, isolation = Isolation.SERIALIZABLE)
    List<ReportTable> load(ReportFilter filter, boolean detailed) {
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

        var tables = List.of(
                new ReportTable("Para birimi toplamları",
                        List.of(text("Para birimi", 72), count("Poliçeler", 70), money("Primler", 118),
                                money("Vadesi gelen", 118), money("Tahsil edilen", 118), count("Hasar dosyaları", 92),
                                money("Talep tutarı", 118)),
                        totals.entrySet().stream().<List<?>>map(entry -> entry.getValue().row(entry.getKey())).toList()),
                new ReportTable("Poliçeler",
                        List.of(text("Poliçe numarası", 111), text("Ürün", 50), text("Durum", 78), date("Düzenleme (UTC)"),
                                date("Teminat başlangıcı"), date("Teminat bitişi"), text("Para birimi", 61), money("Prim", 92),
                                text("Müşteri adı", 140)),
                        policies.stream().<List<?>>map(p -> List.of(p.policyNumber(), product(p.productType()), status(p.status()),
                                utcDay(p.issuedAt()), p.coverageStartOn(), p.coverageEndOn(), p.currencyCode(),
                                p.premiumAmount(), p.customerName())).toList()),
                new ReportTable("Ödemeler",
                        List.of(text("Ödeme no.", 104), text("Poliçe numarası", 104), text("Ürün", 50), text("Durum", 84),
                                date("Vade tarihi"), date("Tahsilat (UTC)"), text("Para birimi", 61), money("Tutar", 81),
                                text("Müşteri adı", 130)),
                        payments.stream().<List<?>>map(p -> Arrays.asList(p.referenceNumber(), p.policyNumber(),
                                product(p.productType()), status(p.status()), p.dueOn(), utcDay(p.paidAt()),
                                p.currencyCode(), p.amount(), p.customerName()))
                                .toList()),
                new ReportTable("Hasar dosyaları",
                        List.of(text("Hasar dosya no.", 104), text("Poliçe numarası", 104), text("Ürün", 50), text("Durum", 84),
                                date("Hasar tarihi"), date("Bildirim tarihi"), text("Para birimi", 61),
                                money("Talep tutarı", 81), text("Müşteri adı", 130)),
                        claims.stream().<List<?>>map(c -> List.of(c.referenceNumber(), c.policyNumber(), product(c.productType()),
                                status(c.status()), c.incidentOn(), c.reportedOn(), c.currencyCode(), c.claimedAmount(),
                                c.customerName())).toList()),
                new ReportTable("Aylık özet",
                        List.of(month("Ay"), text("Ürün", 61), text("Para birimi", 66), count("Poliçeler", 54),
                                money("Primler", 79), count("Vade adedi", 59), money("Vade tutarı", 77),
                                count("Tahsilat adedi", 59), money("Tahsilat tutarı", 77), count("Hasar dosyaları", 69),
                                money("Talep tutarı", 83)),
                        months.stream().<List<?>>map(m -> List.of(m.monthStart(), product(m.productType()), m.currencyCode(),
                                m.policyCount(), m.premiumTotal(), m.paymentDueCount(), m.paymentDueTotal(),
                                m.paymentPaidCount(), m.paymentPaidTotal(), m.claimCount(), m.claimTotal())).toList())
        );
        return detailed ? tables : List.of(tables.get(0), tables.get(tables.size() - 1));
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
