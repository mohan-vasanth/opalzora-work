package com.opalzora.liveview.common;

import org.springframework.http.HttpStatus;

/** Error codes returned in the response envelope. Messages are safe to show to customers. */
public enum ErrorCode {
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Please sign in."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "The email or password is incorrect."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "You do not have access to this."),
    CSRF_INVALID(HttpStatus.FORBIDDEN, "Your session security token is missing or out of date. Please try again."),
    PASSWORD_CHANGE_REQUIRED(HttpStatus.FORBIDDEN, "Please change your temporary password to continue."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "Not found."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This action is not supported."),
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "Please check the highlighted fields."),
    CONFLICT(HttpStatus.CONFLICT, "This conflicts with existing information."),
    PAYLOAD_TOO_LARGE(HttpStatus.PAYLOAD_TOO_LARGE, "The upload is too large."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Please wait and try again."),
    SERVICE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "The service is temporarily unavailable. Please try again shortly."),
    /** Live camera access outside the project's agreed viewing hours (the frontend already maps this code). */
    OUTSIDE_VIEWING_HOURS(HttpStatus.FORBIDDEN, "Live view is available only during the agreed viewing hours."),
    /** The camera, its gateway or its stream cannot be reached right now (the frontend already maps this code). */
    CAMERA_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "This camera is not available right now."),
    SERVER(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong. Please try again.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
