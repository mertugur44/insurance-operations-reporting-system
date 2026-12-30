package com.insuranceops.main.analysis;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public final class AnalysisMetrics {
    private AnalysisMetrics() {}

    public enum Tool {
        PORTFOLIO("portfolio", "Düzenlenen poliçe sayısı, yazılan prim ve hâlâ yürürlükteki poliçeler. Ürün karşılaştırması."),
        PAYMENTS("payments", "Vadesi gelen, tahsil edilen ve gecikmiş tahsil edilebilir taksitlerin sayısı ve tutarı."),
        CLAIMS("claims", "Hasar ihbarları, talep tutarı ve henüz sonuçlanmamış dosyaların sayısı."),
        RENEWALS("renewals", "Teminatı yakında sona erecek aktif poliçe sayısı. Yenileme planı."),
        MONTHLY("monthly_performance", "Tam ayların karşılaştırması. Poliçe, prim, vade, tahsilat ve hasar özeti.");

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
