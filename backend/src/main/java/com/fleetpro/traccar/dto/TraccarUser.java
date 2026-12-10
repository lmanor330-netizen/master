package com.fleetpro.traccar.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** The permission-related subset of a Traccar {@code User}. Never contains or exposes the password. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record TraccarUser(long id, String name, Boolean administrator, Boolean readonly, Boolean deviceReadonly,
        Integer deviceLimit) {

    public boolean isAdministrator() {
        return Boolean.TRUE.equals(administrator);
    }
}
