package com.insuranceops.main.demo;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Locale;
import java.util.SplittableRandom;

import com.insuranceops.main.PremiumCalculator;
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
    private static final String DATASET = "insurance-demo-v1";
    private static final String[] GIVEN_NAMES = {
            "Ada", "Ahmet", "Ayşe", "Berk", "Burcu", "Ceren", "Deniz", "Ece", "Elif", "Emre",
            "İpek", "Kerem", "Mert", "Nehir", "Ozan", "Selin", "Sıla", "Umay", "Yağız", "Zeynep"
    };
    private static final String[] SURNAMES = {
            "Aksoy", "Arslan", "Aydın", "Çelik", "Demir", "Erdoğan", "Güneş", "Kara",
            "Kaya", "Koç", "Özdemir", "Şahin", "Tekin", "Yıldırım", "Yılmaz"
    };
    private static final String[] CITIES = {
            "İstanbul", "Ankara", "İzmir", "Bursa", "Antalya", "Konya", "Adana", "Samsun",
            "Trabzon", "Eskişehir", "Gaziantep", "Diyarbakır"
    };
    private static final String[] STREETS = {"Çınar", "Ihlamur", "Yelken", "Poyraz", "Sedir", "Defne"};
    private static final String[][] CARS = {
            {"Fiat", "Egea"}, {"Renault", "Clio"}, {"Toyota", "Corolla"}, {"Hyundai", "i20"},
            {"Ford", "Focus"}, {"Honda", "Civic"}, {"Dacia", "Duster"}, {"Volkswagen", "Golf"}
    };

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
        if (asOf.getYear() < 2 || asOf.getYear() > 9998) {
            throw new IllegalArgumentException("Demo as-of date must use a year between 0002 and 9998");
        }
        var result = new SeedResult(asOf, true);
        var random = new SplittableRandom(7700);
        var customers = new Customer[CUSTOMERS];
        for (int i = 0; i < customers.length; i++) {
            int nameIndex = (i * 73) % CUSTOMERS;
            String name = GIVEN_NAMES[nameIndex % GIVEN_NAMES.length] + " " + SURNAMES[nameIndex / GIVEN_NAMES.length];
            String email = String.format(Locale.ROOT, "insurance.demo.v1.%03d@example.invalid", i + 1);
            var createdOn = result.firstMonth().plusMonths(i % 12).atDay(1);
            customers[i] = new Customer(repository.customer(name, email, utc(createdOn, 8)), pick(CITIES, random));
        }

        for (int i = 0; i < POLICIES; i++) {
            int monthOffset = i % 12;
            if (i >= CUSTOMERS && monthOffset < 11) {
                monthOffset++;
            }
            var month = result.firstMonth().plusMonths(monthOffset);
            var issueDay = month.atDay(random.nextInt(3, month.lengthOfMonth() + 1));
            var customer = customers[i % CUSTOMERS];
            var asset = createAsset(i, customer, random);
            var premium = premium(asset, asset.value());
            long quoteId = quote(asset, asset.value(), premium, issueDay.minusDays(2), "ACCEPTED");
            if (i < ADDITIONAL_QUOTES) {
                var offerOn = issueDay.minusDays(1);
                var alternative = asset.value().multiply(new BigDecimal("0.90"));
                quote(asset, alternative, premium(asset, alternative), offerOn,
                        offerOn.plusDays(45).isBefore(asOf) ? "EXPIRED" : "OFFERED");
            }

            int termMonths = i % 4 == 0 ? 6 : 12;
            var end = issueDay.plusMonths(termMonths);
            var cancellationDay = issueDay.plusDays(45);
            boolean cancelled = i % 11 == 0 && !cancellationDay.isAfter(asOf);
            String status = cancelled ? "CANCELLED" : end.isAfter(asOf) ? "ACTIVE" : "EXPIRED";
            String policyNumber = String.format(Locale.ROOT, "DEMO-V1-%04d", i + 1);
            long policy = repository.policy(quoteId, policyNumber, issueDay, end, status, utc(issueDay, 11));
            var lastActivityDay = cancelled ? cancellationDay.minusDays(1) : asOf;

            var firstInstallment = premium.divide(BigDecimal.valueOf(2), 2, RoundingMode.DOWN);
            payment(policy, firstInstallment, issueDay, issueDay, asOf, lastActivityDay, cancelled, random);
            payment(policy, premium.subtract(firstInstallment), issueDay.plusMonths(termMonths / 2),
                    issueDay, asOf, lastActivityDay, cancelled, random);
            if (i < CLAIMS) {
                claim(policy, asset.value(), issueDay, end, lastActivityDay, asOf, random);
            }
        }
        repository.recordDataset(DATASET, asOf);
        return result;
    }

    private Asset createAsset(int index, Customer customer, SplittableRandom random) {
        int productSlot = (index + (index >= CUSTOMERS ? 2 : 0)) % 5;
        if (productSlot < 3) {
            var model = CARS[random.nextInt(CARS.length)];
            String vin = String.format(Locale.ROOT, "ZZZ%014d", index + 1);
            long vehicle = repository.vehicle(customer.id(), vin, model[0], model[1]);
            int age = random.nextInt(1, 19);
            var value = BigDecimal.valueOf(random.nextLong(650, 4200) * 1000 / (1 + age / 6));
            int previousClaims = random.nextInt(100) < 72 ? 0 : random.nextInt(1, 5);
            return new Asset(vehicle, null, value, age, previousClaims, null);
        }
        String address = "Demo " + pick(STREETS, random) + " Sokak No: " + (index + 1) + ", Daire " + random.nextInt(1, 25);
        long home = repository.home(customer.id(), address, customer.city());
        var value = BigDecimal.valueOf(random.nextLong(1800, 12_500) * 1000);
        int risk = random.nextInt(100);
        return new Asset(null, home, value, random.nextInt(0, 56), null,
                risk < 42 ? "LOW" : risk < 82 ? "MEDIUM" : "HIGH");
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

    private void claim(long policy, BigDecimal value, LocalDate start, LocalDate end, LocalDate lastActivityDay,
                       LocalDate asOf, SplittableRandom random) {
        var lastCovered = earlier(end.minusDays(1), lastActivityDay);
        var incident = start.plusDays(random.nextLong(ChronoUnit.DAYS.between(start, lastCovered) + 1));
        var reported = earlier(incident.plusDays(random.nextInt(0, 9)), lastActivityDay);
        var amount = value.multiply(BigDecimal.valueOf(random.nextInt(5, 96), 3)).setScale(2, RoundingMode.HALF_UP);
        int decision = random.nextInt(100);
        String status = reported.plusDays(10).isAfter(asOf) || decision < 27 ? "OPEN"
                : decision < 83 ? "APPROVED" : "REJECTED";
        repository.claim(policy, incident, reported, amount, status);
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
