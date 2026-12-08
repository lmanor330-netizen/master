package com.fleetpro.web;

import java.time.Instant;

/** JSON error body returned by every failing API call. */
public record ApiError(Instant timestamp, int status, String error, String message, String path) {
}
