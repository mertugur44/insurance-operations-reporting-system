package com.insuranceops.main.demo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.text.Normalizer;
import java.util.Locale;
import java.util.SplittableRandom;

import com.insuranceops.main.PremiumCalculator;
import com.insuranceops.main.operations.QuoteValidity;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Profile("oracle")
public class DemoDataGenerator {
    static final int CUSTOMERS = 300;
    static final int POLICIES = 500;
    static final int ADDITIONAL_QUOTES = 60;
    static final int CLAIMS = 140;
    private static final String DATASET = "insurance-demo-v2";
    private static final int[] MONTHLY_POLICY_COUNTS = {27, 34, 43, 32, 56, 49, 45, 40, 39, 47, 38, 50};
    private static final String[] GIVEN_NAMES = {
            "Ada", "Ahmet", "Ayşe", "Berk", "Burcu", "Ceren", "Deniz", "Ece", "Elif", "Emre",
            "İpek", "Kerem", "Mert", "Nehir", "Ozan", "Selin", "Sıla", "Umay", "Yağız", "Zeynep",
            "Aslı", "Barış", "Buse", "Can", "Derya", "Eren", "Gökçe", "Hakan", "Melek", "Yusuf"
    };
    private static final String[] SURNAMES = {
            "Aksoy", "Arslan", "Aydın", "Çelik", "Demir", "Erdoğan", "Güneş", "Kara",
            "Kaya", "Koç", "Özdemir", "Şahin", "Tekin", "Yıldırım", "Yılmaz"
    };
    private static final String[] CITIES = {
            "İstanbul", "Ankara", "İzmir", "Bursa", "Antalya", "Konya", "Adana", "Samsun",
            "Trabzon", "Eskişehir", "Gaziantep", "Diyarbakır"
    };
    private static final String[] NEIGHBORHOODS = {
            "Akpınar", "Güneşli", "Güzeltepe", "Kavaklı", "Mavişehir", "Yeşilova", "Yenikent", "Çamlıca"
    };
    private static final String[] STREETS = {
            "Çınar Sk.", "Ihlamur Cd.", "Yelken Sk.", "Poyraz Sk.", "Sedir Cd.", "Defne Sk.", "Erguvan Sk.",
            "Akasya Cd.", "Kardelen Sk.", "Menekşe Sk.", "Yasemin Cd.", "Gümüşdere Sk."
    };
    private static final String[][] CARS = {
            {"Fiat", "Egea"}, {"Renault", "Clio"}, {"Toyota", "Corolla"}, {"Hyundai", "i20"},
            {"Ford", "Focus"}, {"Honda", "Civic"}, {"Dacia", "Duster"}, {"Volkswagen", "Golf"},
            {"Skoda", "Octavia"}, {"Peugeot", "2008"}, {"Opel", "Corsa"}, {"Nissan", "Qashqai"},
            {"Citroën", "C4"}, {"Kia", "Sportage"}, {"Togg", "T10X"}
    };
    private static final String VIN_CHARACTERS = "ABCDEFGHJKLMNPRSTUVWXYZ0123456789";
    private static final String MODEL_YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789";

    private final DemoDataRepository repository;
    private final PremiumCalculator pricing;

    DemoDataGenerator(DemoDataRepository repository, PremiumCalculator pricing) {
        this.repository = repository;
        this.pricing = pricing;
    }

    @Transactional
    public SeedResult seed(LocalDate asOf) {
        var recorded = repository.lockAndFindDataset(DATASET);
        if (recorded.isPresent()) {
            return new SeedResult(recorded.get(), false);
        }
        if (repository.lockAndFindDataset("insurance-demo-v1").isPresent()) {
            throw new IllegalStateException("Use a new isolated Oracle demo database for dataset v2");
        }
        if (asOf.getYear() < 2 || asOf.getYear() > 9998) {
            throw new IllegalArgumentException("Demo as-of date must use a year between 0002 and 9998");
        }
        var result = new SeedResult(asOf, true);
        var random = new SplittableRandom(7701);
        var issueDates = new LocalDate[POLICIES];
        for (int i = 0; i < POLICIES; i++) {
            var month = result.firstMonth().plusMonths(monthOffset(i));
            issueDates[i] = month.atDay(random.nextInt(4, month.lengthOfMonth() + 1));
        }
        var customers = new Customer[CUSTOMERS];
        for (int i = 0; i < customers.length; i++) {
            int nameIndex = (i * 73) % (GIVEN_NAMES.length * SURNAMES.length);
            String given = GIVEN_NAMES[nameIndex % GIVEN_NAMES.length];
            String surname = SURNAMES[nameIndex / GIVEN_NAMES.length];
            String name = given + (i % 12 == 0 ? " " + (i % 24 == 0 ? "Nur" : "Can") : "") + " " + surname;
            String email = emailPart(given) + "." + emailPart(surname) + "@example.com";
            var firstIssue = i + CUSTOMERS < POLICIES ? earlier(issueDates[i], issueDates[i + CUSTOMERS]) : issueDates[i];
            var registration = firstIssue.minusDays(random.nextInt(3, 200));
            var createdOn = registration.isBefore(LocalDate.of(1, 1, 1)) ? LocalDate.of(1, 1, 1) : registration;
            customers[i] = new Customer(repository.customer(name, email, utc(createdOn, 8)), pick(CITIES, random));
        }

        for (int i = 0; i < POLICIES; i++) {
            var issueDay = issueDates[i];
            var customer = customers[i % CUSTOMERS];
            var asset = createAsset(i, customer, issueDay.getYear(), random);
            var premium = premium(asset, asset.value());
            long quoteId = quote(asset, asset.value(), premium, issueDay.minusDays(2), "ACCEPTED");
            if (i < ADDITIONAL_QUOTES) {
                var offerOn = issueDay.minusDays(1);
                var alternative = asset.value().multiply(new BigDecimal("0.90"));
                quote(asset, alternative, premium(asset, alternative), offerOn,
                        QuoteValidity.expired(offerOn, asOf) ? "EXPIRED" : "OFFERED");
            }

            int termMonths = i % 5 == 0 ? 6 : 12;
            var end = issueDay.plusMonths(termMonths);
            var cancellationDay = issueDay.plusDays(random.nextInt(35, 111));
            boolean cancelled = i % 11 == 0 && !cancellationDay.isAfter(asOf);
            String status = cancelled ? "CANCELLED" : end.isAfter(asOf) ? "ACTIVE" : "EXPIRED";
            String policyNumber = String.format(Locale.ROOT, "DEMO-V1-%04d", i + 1);
            long policy = repository.policy(quoteId, policyNumber, issueDay, end, status, utc(issueDay, 11),
                    cancelled ? cancellationDay : null);
            var lastActivityDay = cancelled ? cancellationDay.minusDays(1) : asOf;

            var firstInstallment = premium.multiply(i % 5 == 0 ? new BigDecimal("0.40") : new BigDecimal("0.50"))
                    .setScale(2, RoundingMode.DOWN);
            payment(policy, firstInstallment, issueDay, issueDay, asOf, lastActivityDay, cancelled, random);
            payment(policy, premium.subtract(firstInstallment), issueDay.plusMonths(termMonths / 2),
                    issueDay, asOf, lastActivityDay, cancelled, random);
            if ((i * 53) % POLICIES < CLAIMS) {
                claim(policy, asset, issueDay, end, lastActivityDay, asOf, cancelled, random);
            }
        }
        repository.recordDataset(DATASET, asOf);
        return result;
    }

    private Asset createAsset(int index, Customer customer, int issueYear, SplittableRandom random) {
        int productSlot = (index + (index >= CUSTOMERS ? 2 : 0)) % 5;
        if (productSlot < 3) {
            int segment = random.nextInt(CARS.length);
            var model = CARS[segment];
            int age = segment == 14 ? random.nextInt(0, 4) : random.nextInt(0, 16);
            String vin = vin(index, issueYear - age, random);
            long vehicle = repository.vehicle(customer.id(), vin, model[0], model[1]);
            long segmentValue = 1_000_000L + (segment % 5) * 145_000L + (segment == 14 ? 420_000L : 0L);
            var value = BigDecimal.valueOf((segmentValue + random.nextLong(-145, 210) * 1000)
                    * (100 - Math.min(57, age * 4)) / 100);
            int previousClaims = random.nextInt(100) < 79 ? 0 : random.nextInt(1, 4);
            return new Asset(vehicle, null, value, age, previousClaims, null);
        }
        String address = pick(NEIGHBORHOODS, random) + " Mah., " + pick(STREETS, random)
                + " No: " + random.nextInt(1, 118) + "/" + random.nextInt(1, 34);
        long home = repository.home(customer.id(), address, customer.city());
        // Use the insured rebuilding and contents limit, rather than the sale price including land.
        var value = BigDecimal.valueOf((random.nextLong(650, 1750) + (index % 9 == 0 ? 850 : 0)) * 1000);
        int risk = random.nextInt(100);
        return new Asset(null, home, value, random.nextInt(0, 46), null,
                risk < 54 ? "LOW" : risk < 91 ? "MEDIUM" : "HIGH");
    }

    private BigDecimal premium(Asset asset, BigDecimal value) {
        return asset.vehicleId() != null
                ? pricing.calculateVehicle(value, asset.age(), asset.previousClaims())
                : pricing.calculateHome(value, asset.age(), asset.locationRisk());
    }

    private long quote(Asset asset, BigDecimal value, BigDecimal premium, LocalDate createdOn, String status) {
        return repository.quote(asset.vehicleId(), asset.homeId(), premium, status, utc(createdOn, 9),
                value, asset.age(), asset.previousClaims(), asset.locationRisk());
    }

    private void payment(long policy, BigDecimal amount, LocalDate due, LocalDate issuedOn, LocalDate asOf,
                         LocalDate lastActivityDay, boolean cancelled, SplittableRandom random) {
        var paidOn = due.plusDays(random.nextInt(-3, 15));
        if (paidOn.isBefore(issuedOn)) {
            paidOn = issuedOn;
        }
        boolean paid = !paidOn.isAfter(lastActivityDay) && random.nextInt(100) < 82;
        String status = paid ? "PAID" : !cancelled && due.isBefore(asOf) ? "OVERDUE" : "PENDING";
        repository.payment(policy, amount, due, status, paid ? utc(paidOn, 13) : null);
    }

    private void claim(long policy, Asset asset, LocalDate start, LocalDate end, LocalDate lastActivityDay,
                       LocalDate asOf, boolean cancelled, SplittableRandom random) {
        var reportCutoff = cancelled ? lastActivityDay.minusDays(10) : lastActivityDay;
        var lastCovered = earlier(end.minusDays(1), reportCutoff);
        var incident = start.plusDays(random.nextLong(ChronoUnit.DAYS.between(start, lastCovered) + 1));
        var reported = earlier(incident.plusDays(random.nextInt(0, 9)), reportCutoff);
        int severity = random.nextInt(100);
        int damage = severity < 66 ? random.nextInt(3, 28) : severity < 94 ? random.nextInt(28, 90)
                : random.nextInt(90, 275);
        var amount = asset.value().multiply(BigDecimal.valueOf(damage, 3)).setScale(2, RoundingMode.HALF_UP);
        int decision = random.nextInt(100);
        String status = !cancelled && (reported.plusDays(10).isAfter(asOf) || decision < 24) ? "OPEN"
                : decision < 83 ? "APPROVED" : "REJECTED";
        repository.claim(policy, incident, reported, amount, status);
    }

    private static int monthOffset(int index) {
        int position = index * 137 % POLICIES;
        int month = 0;
        while (position >= MONTHLY_POLICY_COUNTS[month]) {
            position -= MONTHLY_POLICY_COUNTS[month++];
        }
        return month;
    }

    private static String emailPart(String text) {
        return Normalizer.normalize(text.toLowerCase(Locale.ROOT).replace('ı', 'i'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
    }

    private static String vin(int index, int modelYear, SplittableRandom random) {
        // Use a fictional manufacturer prefix and a model-year character at position 10.
        var descriptor = new StringBuilder("ZZ7");
        for (int i = 0; i < 6; i++) {
            descriptor.append(VIN_CHARACTERS.charAt(random.nextInt(VIN_CHARACTERS.length())));
        }
        int yearCode = Math.floorMod(modelYear - 1980, MODEL_YEAR_CODES.length());
        return descriptor.append(MODEL_YEAR_CODES.charAt(yearCode))
                .append(VIN_CHARACTERS.charAt(random.nextInt(23)))
                .append(String.format(Locale.ROOT, "%06d", index + 1)).toString();
    }

    private static LocalDate earlier(LocalDate first, LocalDate second) {
        return first.isBefore(second) ? first : second;
    }

    private static OffsetDateTime utc(LocalDate date, int hour) {
        return date.atTime(hour, 0).atOffset(ZoneOffset.UTC);
    }

    private static String pick(String[] values, SplittableRandom random) {
        return values[random.nextInt(values.length)];
    }

    private record Customer(long id, String city) {}

    private record Asset(Long vehicleId, Long homeId, BigDecimal value, int age, Integer previousClaims,
                         String locationRisk) {}

    public record SeedResult(LocalDate asOf, boolean inserted) {
        public YearMonth firstMonth() {
            return YearMonth.from(asOf).minusMonths(12);
        }

        public YearMonth lastMonth() {
            return YearMonth.from(asOf).minusMonths(1);
        }
    }
}
