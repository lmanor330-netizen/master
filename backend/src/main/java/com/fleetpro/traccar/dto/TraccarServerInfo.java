package com.fleetpro.traccar.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Server-wide flags from {@code GET /api/server} that decide whether devices can be edited. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TraccarServerInfo(Boolean readonly, Boolean deviceReadonly, String version) {
}
