package com.fleetpro.common;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.springframework.data.jpa.domain.Specification;

import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;

/** Small builders for optional list filters. Each returns {@code null} (no filter) when the input is empty. */
public final class Specs {

    private Specs() {
    }

    /** Case-insensitive "contains" across several string attributes (dotted paths allowed). */
    public static <T> Specification<T> search(String query, String... attributes) {
        String q = Text.clean(query);
        if (q == null) {
            return null;
        }
        String pattern = "%" + q.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return (root, cq, cb) -> {
            List<Predicate> any = new ArrayList<>();
            for (String attribute : attributes) {
                any.add(cb.like(cb.lower(path(root, attribute).as(String.class)), pattern, '\\'));
            }
            return cb.or(any.toArray(Predicate[]::new));
        };
    }

    public static <T> Specification<T> equal(String attribute, Object value) {
        if (value == null) {
            return null;
        }
        return (root, cq, cb) -> cb.equal(path(root, attribute), value);
    }

    /** Inclusive date range on a date attribute. */
    public static <T> Specification<T> between(String attribute, LocalDate from, LocalDate to) {
        if (from == null && to == null) {
            return null;
        }
        return (root, cq, cb) -> {
            Expression<LocalDate> date = path(root, attribute).as(LocalDate.class);
            if (from != null && to != null) {
                return cb.between(date, from, to);
            }
            return from != null ? cb.greaterThanOrEqualTo(date, from) : cb.lessThanOrEqualTo(date, to);
        };
    }

    /** Combines non-null specifications with AND. */
    @SafeVarargs
    public static <T> Specification<T> all(Specification<T>... specs) {
        Specification<T> result = (root, cq, cb) -> cb.conjunction();
        for (Specification<T> spec : specs) {
            if (spec != null) {
                result = result.and(spec);
            }
        }
        return result;
    }

    public static <T> Path<Object> path(Root<T> root, String dotted) {
        Path<Object> path = null;
        for (String part : dotted.split("\\.")) {
            path = (path == null) ? root.get(part) : path.get(part);
        }
        return path;
    }
}
