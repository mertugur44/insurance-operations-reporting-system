package com.insuranceops.main.analysis;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

final class AnalysisQuestion {
    private static final Map<String, AnalysisMetrics.Tool> PRESETS = Map.of(
            "Portföyümüzdeki poliçeleri ve primleri ürün bazında karşılaştır.", AnalysisMetrics.Tool.PORTFOLIO,
            "Gecikmiş ödemeleri ve tahsilat önceliklerini değerlendir.", AnalysisMetrics.Tool.PAYMENTS,
            "Hasar dosyalarını, talep tutarlarını ve açık dosyaları incele.", AnalysisMetrics.Tool.CLAIMS,
            "Yenileme dönemi yaklaşan poliçeleri incele.", AnalysisMetrics.Tool.RENEWALS,
            "Aylık performansı poliçe, prim, tahsilat ve hasar göstergelerine göre karşılaştır.", AnalysisMetrics.Tool.MONTHLY);

    static AnalysisMetrics.Tool preset(String question) {
        return PRESETS.get(question.strip());
    }

    private static final Locale TURKISH = Locale.forLanguageTag("tr-TR");
    private static final Pattern RESTRICTED = Pattern.compile(
            "\\b(?:musteri\\w*|telefon\\w*|adres\\w*|kimlik\\w*|e[- ]?posta\\w*|mail\\w*|iban\\w*|"
            + "plaka\\w*|sasi\\w*|isim\\w*|adlarini|adlari|soyad\\w*|tc\\s*no|"
            + "sil|degistir|olustur|guncelle|iptal|kaydet|onayla|reddet|sql|select|update|delete|insert)\\b");
    private static final Pattern IDENTIFIERS = Pattern.compile(
            "(?iuU)[^\\s@]+@[^\\s@]+|\\bTR(?:[\\s.-]*\\d){24}\\b|"
            + "\\b(?:POL|ARC|KNT|DEMO|TKL|HSR|ODM)(?:[- /][A-Z0-9]+|\\d+)(?:[-/][A-Z0-9]+)*\\b|"
            + "\\b(?:poliçe|police|sözleşme)\\s*(?:no(?:su)?|numara(?:sı)?|#)\\s*[:#-]?\\s*[\\w/-]+|"
            + "(?:\\+?\\d[\\s()./-]*){7,}|\\b\\d{5,}\\b");
    private static final Pattern NAME = Pattern.compile(
            "(?U)\\b\\p{Lu}\\p{Ll}{1,30}\\s+\\p{Lu}\\p{Ll}{1,30}\\b");

    private AnalysisQuestion() {}

    static String prepare(String question) {
        if (question == null || question.isBlank() || question.length() > 600) return "";
        String text = Normalizer.normalize(question.strip(), Normalizer.Form.NFKC);
        String normalized = Normalizer.normalize(text.toLowerCase(TURKISH), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "").replace('ı', 'i');
        if (RESTRICTED.matcher(normalized).find()) return "";
        String filtered = IDENTIFIERS.matcher(text).replaceAll("[gizli]");
        filtered = NAME.matcher(filtered).replaceAll("[gizli]");
        if (filtered.contains("@") || filtered.replace("[gizli]", "").isBlank()) return "";
        return filtered;
    }
}
