package com.fleetpro.common;

import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.Sort;

/**
 * Parses the optional {@code sort} list parameter, {@code field} or {@code field,asc|desc}, against a
 * whitelist of client-facing names mapped to entity properties. Without a value the list keeps its
 * default order; unknown fields are rejected so typos do not silently change the order.
 */
public final class Sorting {

    private Sorting() {
    }

    public static Sort parse(String sort, Map<String, String> allowed, Sort fallback) {
        if (sort == null || sort.isBlank()) {
            return fallback;
        }
        String[] parts = sort.trim().split(",", 2);
        String property = allowed.get(parts[0].trim());
        if (property == null) {
            throw new BadRequestException("Cannot sort by '" + parts[0].trim() + "'. Allowed: "
                    + String.join(", ", new java.util.TreeSet<>(allowed.keySet())));
        }
        Sort.Direction direction = Sort.Direction.ASC;
        if (parts.length > 1) {
            String dir = parts[1].trim().toLowerCase(Locale.ROOT);
            if (dir.equals("desc")) {
                direction = Sort.Direction.DESC;
            } else if (!dir.equals("asc")) {
                throw new BadRequestException("Sort direction must be asc or desc");
            }
        }
        // Tie-break on id so paging is stable when values repeat.
        return Sort.by(new Sort.Order(direction, property).nullsLast(), Sort.Order.desc("id"));
    }
}
