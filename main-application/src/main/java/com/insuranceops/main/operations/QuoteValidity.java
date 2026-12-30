package com.insuranceops.main.operations;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;

public final class QuoteValidity {
    private static final ZoneId ISTANBUL = ZoneId.of("Europe/Istanbul");
    private static final int DAYS = 45;

    private QuoteValidity() {}

    public static boolean expired(LocalDate offeredOn, LocalDate asOf) {
        return offeredOn.plusDays(DAYS).isBefore(asOf);
    }

    public static OffsetDateTime cutoff(LocalDate asOf) {
        return asOf.minusDays(DAYS).atStartOfDay(ISTANBUL).toOffsetDateTime();
    }

    static OffsetDateTime todayCutoff() {
        return cutoff(LocalDate.now(ISTANBUL));
    }
}
