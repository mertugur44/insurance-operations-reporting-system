package com.insuranceops.main.workspace;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("oracle")
@RequestMapping("/api/workspace")
class WorkspaceController {
    private final WorkspaceRepository repository;

    WorkspaceController(WorkspaceRepository repository) {
        this.repository = repository;
    }

    @GetMapping("/dashboard")
    WorkspaceRepository.Dashboard dashboard() {
        return repository.dashboard();
    }

    @GetMapping("/monthly")
    List<Map<String, Object>> monthly(@RequestParam String from, @RequestParam String to,
                                      @RequestParam(defaultValue = "") String product) {
        validateProduct(product);
        try {
            var start = LocalDate.parse(from);
            var finish = LocalDate.parse(to);
            if (start.isAfter(finish) || start.getYear() < 1 || finish.getYear() > 9999
                    || finish.equals(LocalDate.of(9999, 12, 31))) {
                throw badRequest("Enter a valid date range with the start on or before the end.");
            }
            var firstMonth = start.getDayOfMonth() == 1 ? start : start.plusMonths(1).withDayOfMonth(1);
            var lastBoundary = finish.plusDays(1).withDayOfMonth(1);
            return firstMonth.isBefore(lastBoundary) ? repository.summaries(firstMonth, lastBoundary, product) : List.of();
        } catch (DateTimeParseException error) {
            throw badRequest("Use YYYY-MM-DD for report dates.");
        }
    }

    @GetMapping("/{resource}")
    WorkspaceRepository.Page list(@PathVariable String resource,
                                  @RequestParam(defaultValue = "") String q,
                                  @RequestParam(defaultValue = "") String product,
                                  @RequestParam(defaultValue = "") String status,
                                  @RequestParam(defaultValue = "id") String sort,
                                  @RequestParam(defaultValue = "desc") String direction,
                                  @RequestParam(defaultValue = "0") int page,
                                  @RequestParam(defaultValue = "20") int size) {
        WorkspaceTable table;
        try {
            table = WorkspaceTable.valueOf(resource.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown workspace resource.");
        }
        validateProduct(product);
        Set<String> statuses = switch (table) {
            case QUOTES -> Set.of("DRAFT", "OFFERED", "ACCEPTED", "EXPIRED");
            case POLICIES -> Set.of("ACTIVE", "EXPIRED", "CANCELLED", "EXPIRING");
            case PAYMENTS -> Set.of("PENDING", "OVERDUE", "COLLECTIBLE", "PAID");
            case CLAIMS -> Set.of("OPEN", "APPROVED", "REJECTED");
            default -> Set.of();
        };
        if ((!product.isEmpty() && !table.product) || (!status.isEmpty() && !statuses.contains(status))) {
            throw badRequest("The requested filter is unavailable for this list.");
        }
        if ((!sort.equals("id") && !table.sortable.contains(sort)) || !Set.of("asc", "desc").contains(direction)) {
            throw badRequest("Choose one of the supported sort columns and directions.");
        }
        if (page < 0 || size < 1 || size > 100 || q.length() > 120) {
            throw badRequest("Check the page size and search length.");
        }
        return repository.list(table, q, product, status, sort, direction.equals("desc"), page, size);
    }

    private static void validateProduct(String product) {
        if (!product.isEmpty() && !Set.of("VEHICLE", "HOME").contains(product)) {
            throw badRequest("Choose Vehicle or Home insurance.");
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
