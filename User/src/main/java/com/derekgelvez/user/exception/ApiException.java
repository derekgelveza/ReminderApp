package com.derekgelvez.user.exception;

import org.springframework.http.HttpStatus;

/**
 * An error whose message is safe to show to API clients. Anything else that escapes a controller
 * becomes a plain 500 without internal details.
 */
public class ApiException extends RuntimeException {
    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
