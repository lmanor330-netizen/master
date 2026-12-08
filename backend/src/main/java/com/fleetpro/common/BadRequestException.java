package com.fleetpro.common;

/** Invalid input that bean validation cannot express (HTTP 400). Message is shown to the user. */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
