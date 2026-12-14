package com.insuranceops.main.reporting;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

record ReportFilter(LocalDate from, LocalDate to, Product product) {
    enum Product { VEHICLE, HOME }

    ReportFilter {
        if (from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "From date must be on or before to date");
        }
        if (from.getYear() < 1 || !to.isBefore(LocalDate.of(9999, 12, 31))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Date range must fit Oracle's supported dates");
        }
    }

    static ReportFilter parse(String from, String to, Product product) {
        try {
            return new ReportFilter(LocalDate.parse(from), LocalDate.parse(to), product);
        } catch (DateTimeParseException invalidDate) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dates must use YYYY-MM-DD format");
        }
    }

    LocalDate until() {
        return to.plusDays(1);
    }

    boolean contains(LocalDate date) {
        return date != null && !date.isBefore(from) && !date.isAfter(to);
    }

    String scope() {
        return ReportLabels.DATE.format(from) + " – " + ReportLabels.DATE.format(to) + "  |  " + productLabel();
    }

    String productLabel() {
        return product == null ? "Tüm sigorta ürünleri" : ReportLabels.product(product.name());
    }
}
