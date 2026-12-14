package com.insuranceops.main.reporting;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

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

    @Transactional(readOnly = true, isolation = Isolation.SERIALIZABLE, timeout = 30)
    List<ReportTable> load(ReportFilter filter, boolean detailed) {
        var tables = new ArrayList<ReportTable>();
        tables.add(new ReportTable("Para birimi toplamları",
                List.of(text("Para birimi", 72), count("Poliçeler", 70), money("Primler", 118),
                        money("Vadesi gelen", 118), money("Tahsil edilen", 118), count("Hasar dosyaları", 92),
                        money("Talep tutarı", 118)),
                repository.totals(filter).stream().<List<?>>map(t -> List.of(t.currencyCode(), t.policyCount(),
                        t.premiumTotal(), t.dueTotal(), t.receivedTotal(), t.claimCount(), t.claimedTotal())).toList()));
        if (detailed) {
            tables.addAll(details(filter));
        }
        tables.add(new ReportTable("Aylık özet",
                List.of(month("Ay"), text("Ürün", 38), text("Para birimi", 49), count("Poliçeler", 47),
                        money("Primler", 66), count("Vade adedi", 53), money("Vade tutarı", 66),
                        count("Tahsilat adedi", 55), money("Tahsilat tutarı", 67), count("Hasar dosyaları", 56),
                        money("Talep tutarı", 70), text("Son yenileme", 98)),
                repository.months(filter).stream().<List<?>>map(m -> List.of(m.monthStart(), product(m.productType()),
                        m.currencyCode(), m.policyCount(), m.premiumTotal(), m.paymentDueCount(), m.paymentDueTotal(),
                        m.paymentPaidCount(), m.paymentPaidTotal(), m.claimCount(), m.claimTotal(),
                        m.refreshedAt() == null ? "Bilinmiyor" : ReportLabels.REFRESH_TIME.format(m.refreshedAt()))).toList()));
        return List.copyOf(tables);
    }

    private List<ReportTable> details(ReportFilter filter) {
        return List.of(
                new ReportTable("Poliçeler",
                        List.of(text("Poliçe numarası", 111), text("Ürün", 50), text("Durum", 78), date("Düzenleme (UTC)"),
                                date("Teminat başlangıcı"), date("Teminat bitişi"), text("Para birimi", 61), money("Prim", 92),
                                text("Müşteri adı", 140)),
                        repository.policies(filter).stream().<List<?>>map(p -> List.of(p.policyNumber(), product(p.productType()), status(p.status()),
                                utcDay(p.issuedAt()), p.coverageStartOn(), p.coverageEndOn(), p.currencyCode(),
                                p.premiumAmount(), p.customerName())).toList()),
                new ReportTable("Ödemeler",
                        List.of(text("Ödeme no.", 104), text("Poliçe numarası", 104), text("Ürün", 50), text("Durum", 84),
                                date("Vade tarihi"), date("Tahsilat (UTC)"), text("Para birimi", 61), money("Tutar", 81),
                                text("Müşteri adı", 130)),
                        repository.payments(filter).stream().<List<?>>map(p -> Arrays.asList(p.referenceNumber(), p.policyNumber(),
                                product(p.productType()), status(p.status()), p.dueOn(), utcDay(p.paidAt()),
                                p.currencyCode(), p.amount(), p.customerName()))
                                .toList()),
                new ReportTable("Hasar dosyaları",
                        List.of(text("Hasar dosya no.", 104), text("Poliçe numarası", 104), text("Ürün", 50), text("Durum", 84),
                                date("Hasar tarihi"), date("Bildirim tarihi"), text("Para birimi", 61),
                                money("Talep tutarı", 81), text("Müşteri adı", 130)),
                        repository.claims(filter).stream().<List<?>>map(c -> List.of(c.referenceNumber(), c.policyNumber(), product(c.productType()),
                                status(c.status()), c.incidentOn(), c.reportedOn(), c.currencyCode(), c.claimedAmount(),
                                c.customerName())).toList())
        );
    }

    private static LocalDate utcDay(OffsetDateTime timestamp) {
        return timestamp == null ? null : timestamp.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate();
    }
}
