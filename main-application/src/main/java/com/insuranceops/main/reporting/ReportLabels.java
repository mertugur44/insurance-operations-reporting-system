package com.insuranceops.main.reporting;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class ReportLabels {
    static final String BRAND = "MU Sigorta";
    static final String SUBTITLE = "Sigorta Operasyonları";
    static final String DATE_BASIS = "İki tarih de dahildir. Poliçeler ve primler düzenleme, hasarlar bildirim tarihine göre hesaplanır.";
    static final String PAYMENT_BASIS = "Ödemeler vade ve tahsilat tarihlerine göre ayrı ayrı toplanır. Saatli kayıtlar UTC gününe göre değerlendirilir.";
    static final String MONTH_BASIS = "Aylık özet, tam aylar için son başarılı toplu işlemin verilerini gösterir. Yenileme saati Türkiye saatidir.";
    static final Locale TURKISH = Locale.forLanguageTag("tr-TR");
    static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu", TURKISH);
    static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("MMMM uuuu", TURKISH);
    static final DateTimeFormatter REFRESH_TIME = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm", TURKISH)
            .withZone(ZoneId.of("Europe/Istanbul"));

    private ReportLabels() {}

    static String product(String code) {
        return switch (code) {
            case "VEHICLE" -> "Araç";
            case "HOME" -> "Konut";
            default -> code;
        };
    }

    static String status(String code) {
        return switch (code) {
            case "ACTIVE" -> "Aktif";
            case "EXPIRED" -> "Süresi doldu";
            case "CANCELLED" -> "İptal edildi";
            case "PENDING" -> "Ödeme bekliyor";
            case "OVERDUE" -> "Gecikmiş";
            case "PAID" -> "Tahsil edildi";
            case "OPEN" -> "Açık";
            case "APPROVED" -> "Onaylandı";
            case "REJECTED" -> "Reddedildi";
            default -> code;
        };
    }
}
