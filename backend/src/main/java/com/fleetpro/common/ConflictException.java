package com.fleetpro.common;

/**
 * The request conflicts with existing data or a business rule (HTTP 409).
 * Messages are written for end users and must not contain internal details.
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
