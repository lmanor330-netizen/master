package com.fleetpro.common;

/** A requested record does not exist (HTTP 404). */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String entity, long id) {
        super(entity + " " + id + " not found");
    }

    /** With a message written for the user. */
    public NotFoundException(String message) {
        super(message);
    }
}
