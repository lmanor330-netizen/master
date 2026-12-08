package com.fleetpro.traccar.dto;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Subset of the Traccar {@code Device} model returned by {@code GET /api/devices}.
 * Unknown fields are ignored so Traccar upgrades do not break deserialization.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TraccarDevice(
        long id,
        String name,
        String uniqueId,
        String status,
        Boolean disabled,
        OffsetDateTime lastUpdate,
        Long positionId,
        Long groupId,
        String phone,
        String model,
        String contact,
        String category) {
}
