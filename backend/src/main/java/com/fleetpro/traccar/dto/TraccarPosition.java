package com.fleetpro.traccar.dto;

import java.time.OffsetDateTime;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Subset of the Traccar {@code Position} model returned by {@code GET /api/positions}.
 * Traccar reports {@code speed} in knots.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TraccarPosition(
        long id,
        long deviceId,
        OffsetDateTime deviceTime,
        OffsetDateTime fixTime,
        OffsetDateTime serverTime,
        Boolean valid,
        double latitude,
        double longitude,
        Double altitude,
        Double speed,
        Double course,
        String address,
        Double accuracy,
        Map<String, Object> attributes) {

    public TraccarPosition {
        attributes = (attributes == null) ? Map.of() : attributes;
    }
}
