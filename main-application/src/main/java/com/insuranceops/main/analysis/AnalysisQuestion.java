package com.insuranceops.main.analysis;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
    private static final Pattern ACCENTS = Pattern.compile("\\p{M}+");
    private static final Pattern TOKEN_SEPARATOR = Pattern.compile("[^a-z-]+");
    private static final Pattern RELATIVE_COMPARISON = Pattern.compile(
            "\\b(?:daha|en)\\s+(?:yuksek|dusuk|fazla|cok|az)\\b");
    private static final Map<String, Set<String>> CONCEPTS = Map.ofEntries(
            Map.entry("genel portföy", aliases("portföy", "portföyü", "portföyümüz", "portföyümüzde")),
            Map.entry("poliçe", aliases("poliçe", "poliçesi", "poliçeler", "poliçelerin", "poliçeleri", "poliçelerimiz",
                    "poliçenin", "poliçelerden")),
            Map.entry("prim", aliases("prim", "primi", "primin", "primler", "primleri", "primlerin", "primlerini", "yazılan")),
            Map.entry("ödeme ve tahsilat", aliases("ödeme", "ödemeler", "ödemeleri", "ödemelerin", "ödemelerimizin",
                    "taksit", "taksitler", "taksitlerin")),
            Map.entry("tahsil edilen", aliases("tahsil", "tahsilat", "tahsilatlar", "tahsilatı", "tahsilatın", "tahsilta")),
            Map.entry("gecikmiş", aliases("gecikmiş", "geciken", "gecikme", "ödenmemiş", "ödenmeyen")),
            Map.entry("hasar dosyaları", aliases("hasar", "hasr", "hasarlar", "hasarları", "hasarların", "hasarlarından",
                    "hasardaki", "tazminat", "ihbarlar", "ihbarları")),
            Map.entry("yenileme", aliases("yenileme", "yenilenecek", "yenilemeler", "yenilemeleri", "yenilemeye", "yenlemeye")),
            Map.entry("aylık performans", aliases("aylık", "trend", "eğilim", "eğilimi", "aylar", "aylara", "ayları")),
            Map.entry("karşılaştırma", aliases("karşılaştır", "karşılaştırın", "karşılaştırması", "karşılaştırma",
                    "kıyasla", "kıyaslayın", "kıyaslama", "kıyaslar", "kıyasını", "fark", "göre", "artmış", "azalmış")),
            Map.entry("toplam tutar", aliases("toplam", "toplamı", "tutar", "tutarı", "meblağ", "para")),
            Map.entry("adet", aliases("adet", "adedi", "sayısı", "sayı", "kaç")),
            Map.entry("düzenlenen", aliases("kesilmiş", "düzenlenen", "düzenlenmiş")),
            Map.entry("bildirilen", aliases("bildirilen", "bildirilmiş", "bildirildi")),
            Map.entry("açık", aliases("açık", "bekleyen", "kapanmamış")),
            Map.entry("aktif", aliases("aktif", "yürürlükte")),
            Map.entry("araç", aliases("araç", "aracın", "araçların", "araçlarda", "araba", "kasko", "kaskodan")),
            Map.entry("konut", aliases("konut", "konutun", "konutta", "konutların", "konutlarda", "ev", "evde")),
            Map.entry("operasyonel öncelik", aliases("risk", "öncelik", "öneri", "önemli", "iyileştirme")));
    private static final Map<String, String> PHRASES = Map.of(
            "vadesi gelen", "vadesi gelen", "vadesini gecen", "gecikmiş", "vadesi gecen", "gecikmiş",
            "ay ay", "aylık performans", "aydan aya", "aylık performans", "ne kadar", "toplam tutar");
    private static final Set<String> COVERAGE_END = aliases("bitiş", "bitişi", "bitecek");
    private static final Set<String> COVERAGE_WORDS = aliases("teminat", "teminatı", "teminatın");
    private static final Set<String> PAYMENT_TOPICS = Set.of("ödeme ve tahsilat", "tahsil edilen", "gecikmiş", "vadesi gelen");
    private static final Set<String> PORTFOLIO_TOPICS = Set.of("genel portföy", "poliçe", "prim");
    private static final Set<String> UNSUPPORTED = aliases("müşteri", "müşterinin", "müşterileri", "müşteriler",
            "telefon", "telefonu", "telefonunu", "telefonlarını", "adres", "kimlik", "e-posta", "mail", "iban",
            "plaka", "şasi", "sil", "değiştir", "oluştur",
            "güncelle", "iptal", "kaydet", "onayla", "reddet", "sql", "select", "update", "delete", "insert");

    private AnalysisQuestion() {}

    static boolean requiresPortfolioComparison(String question, String concepts, AnalysisMetrics.Tool preset) {
        if (preset != null) return preset == AnalysisMetrics.Tool.PORTFOLIO;
        String normalized = normalize(question);
        boolean byProduct = concepts.contains("araç") && concepts.contains("konut")
                || normalized.contains("urun bazinda") || normalized.contains("urunler arasi")
                || normalized.contains("sigorta tur") || normalized.contains("sigorta urun");
        return byProduct && concepts.contains("karşılaştırma")
                && (concepts.contains("portföy") || concepts.contains("poliçe") || concepts.contains("prim"));
    }

    static AnalysisMetrics.Tool singleTool(String concepts, boolean comparesProducts) {
        var labels = Set.of(concepts.split(" \\| "));
        boolean monthly = labels.contains("aylık performans");
        boolean renewal = labels.contains("yenileme");
        boolean claims = labels.contains("hasar dosyaları");
        boolean payments = hasAny(labels, PAYMENT_TOPICS);
        if (monthly && !renewal) return AnalysisMetrics.Tool.MONTHLY;
        if ((renewal ? 1 : 0) + (claims ? 1 : 0) + (payments ? 1 : 0) > 1) return null;
        if ((renewal || claims) && (labels.contains("prim") || labels.contains("genel portföy"))) return null;
        if (renewal) return AnalysisMetrics.Tool.RENEWALS;
        if (claims && (labels.contains("açık") || labels.contains("adet") || labels.contains("toplam tutar"))) {
            return AnalysisMetrics.Tool.CLAIMS;
        }
        if (payments && (labels.contains("gecikmiş") || labels.contains("vadesi gelen") || labels.contains("tahsil edilen"))) {
            return AnalysisMetrics.Tool.PAYMENTS;
        }
        if (!claims && !payments && hasAny(labels, PORTFOLIO_TOPICS)
                && (comparesProducts || labels.contains("adet") || labels.contains("toplam tutar"))) {
            return AnalysisMetrics.Tool.PORTFOLIO;
        }
        return null;
    }

    static AnalysisMetrics.Metric monthlyMetric(String concepts) {
        var labels = Set.of(concepts.split(" \\| "));
        var metrics = EnumSet.noneOf(AnalysisMetrics.Metric.class);
        if (labels.contains("poliçe") && (!labels.contains("prim") || labels.contains("adet"))) {
            metrics.add(AnalysisMetrics.Metric.POLICIES);
        }
        if (labels.contains("prim")) metrics.add(AnalysisMetrics.Metric.PREMIUM);
        if (labels.contains("tahsil edilen")) metrics.add(AnalysisMetrics.Metric.PAID);
        if (labels.contains("vadesi gelen")) metrics.add(AnalysisMetrics.Metric.DUE);
        if (labels.contains("hasar dosyaları")) {
            boolean amount = labels.contains("toplam tutar");
            if (labels.contains("adet") || (labels.contains("bildirilen") && !amount)) {
                metrics.add(AnalysisMetrics.Metric.CLAIMS);
            }
            if (amount) metrics.add(AnalysisMetrics.Metric.CLAIMED);
            if (!metrics.contains(AnalysisMetrics.Metric.CLAIMS) && !metrics.contains(AnalysisMetrics.Metric.CLAIMED)) {
                return null;
            }
        }
        return metrics.size() == 1 ? metrics.iterator().next() : null;
    }

    static AnalysisMetrics.Metric duePaymentMetric(String concepts) {
        var labels = Set.of(concepts.split(" \\| "));
        if (!labels.contains("vadesi gelen") || labels.contains("gecikmiş") || labels.contains("tahsil edilen")) {
            return null;
        }
        boolean amount = labels.contains("toplam tutar");
        boolean count = labels.contains("adet");
        if (amount == count) return null;
        return amount ? AnalysisMetrics.Metric.DUE : AnalysisMetrics.Metric.DUE_COUNT;
    }

    static String concepts(String question) {
        if (question == null || question.isBlank() || question.length() > 600 || question.contains("@")) {
            return "";
        }
        String normalized = normalize(question);
        var words = TOKEN_SEPARATOR.splitAsStream(normalized).collect(Collectors.toSet());
        if (words.stream().anyMatch(UNSUPPORTED::contains)) {
            return "";
        }
        // The provider receives fixed concept labels only. User-entered text never crosses the boundary.
        boolean relativeComparison = RELATIVE_COMPARISON.matcher(normalized).find();
        var concepts = CONCEPTS.entrySet().stream()
                .filter(entry -> entry.getValue().stream().anyMatch(words::contains)
                        || (relativeComparison && entry.getKey().equals("karşılaştırma")))
                .map(Map.Entry::getKey).collect(Collectors.toCollection(TreeSet::new));
        String padded = " " + TOKEN_SEPARATOR.matcher(normalized).replaceAll(" ") + " ";
        PHRASES.forEach((phrase, label) -> {
            if (padded.contains(" " + phrase + " ")) concepts.add(label);
        });
        if ((concepts.contains("poliçe") || hasAny(words, COVERAGE_WORDS))
                && (hasAny(words, COVERAGE_END) || padded.contains(" dolmak uzere ") || padded.contains(" sona erecek "))) {
            concepts.add("yenileme");
        }
        boolean supported = hasAny(concepts, PORTFOLIO_TOPICS) || hasAny(concepts, PAYMENT_TOPICS)
                || concepts.contains("hasar dosyaları") || concepts.contains("yenileme");
        return supported ? String.join(" | ", concepts) : "";
    }

    private static boolean hasAny(Set<String> values, Set<String> expected) {
        return expected.stream().anyMatch(values::contains);
    }

    private static Set<String> aliases(String... values) {
        return Arrays.stream(values).map(AnalysisQuestion::normalize).collect(Collectors.toUnmodifiableSet());
    }

    private static String normalize(String value) {
        return ACCENTS.matcher(Normalizer.normalize(value.toLowerCase(TURKISH), Normalizer.Form.NFD))
                .replaceAll("").replace('ı', 'i');
    }
}
