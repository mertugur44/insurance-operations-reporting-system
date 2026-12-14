package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public final class AnalysisMetrics {
    private AnalysisMetrics() {}

    public enum Tool {
        PORTFOLIO("portfolio", "Policies issued, premiums, and policies currently in force from the selected issue dates."),
        PAYMENTS("payments", "Installments due, receipts collected, and currently collectible arrears for the dates."),
        CLAIMS("claims", "Claims and amounts by reporting date, including the current open claim count."),
        RENEWALS("renewals", "Active policies nearing the end of coverage in the selected dates, from today."),
        MONTHLY("monthly_performance", "Stored Spring Batch snapshots for each complete month by product and currency.");

        public final String name;
        public final String description;

        Tool(String name, String description) {
            this.name = name;
            this.description = description;
        }
    }

    public enum Product { VEHICLE, HOME }

    public enum Metric {
        POLICIES("Düzenlenen poliçeler"), PREMIUM("Yazılan prim"), IN_FORCE("Yürürlükteki poliçeler"),
        DUE_COUNT("Vadesi gelen taksitler"), DUE("Vadesi gelen tutar"),
        PAID_COUNT("Tahsil edilen taksitler"), PAID("Tahsil edilen tutar"),
        OVERDUE_COUNT("Gecikmiş, tahsil edilebilir taksitler"), OVERDUE("Gecikmiş, tahsil edilebilir tutar"),
        CLAIMS("Bildirilen hasar dosyaları"), CLAIMED("Toplam hasar talebi"), OPEN_CLAIMS("Açık hasar dosyaları"),
        RENEWALS("Teminatı sona erecek aktif poliçeler");

        public final String label;

        Metric(String label) {
            this.label = label;
        }
    }

    public record Scope(LocalDate from, LocalDate to, Product product, LocalDate asOf) {}

    public record Value(Metric metric, Product product, String currency, LocalDate from, LocalDate to, BigDecimal value,
                        OffsetDateTime refreshedAt) {
        public Value(Metric metric, Product product, String currency, LocalDate from, LocalDate to, BigDecimal value) {
            this(metric, product, currency, from, to, value, null);
        }
    }
}
