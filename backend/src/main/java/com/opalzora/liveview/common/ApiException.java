package com.opalzora.liveview.common;

import java.util.Map;

/** Expected, client-facing failure. Anything else becomes a generic 500. */
public class ApiException extends RuntimeException {

    private final ErrorCode code;
    private final String safeMessage;
    private final Map<String, String> fieldErrors;
    private final Long retryAfterSeconds;

    public ApiException(ErrorCode code, String safeMessage, Map<String, String> fieldErrors, Long retryAfterSeconds) {
        super(code.name());
        this.code = code;
        this.safeMessage = safeMessage == null ? code.defaultMessage() : safeMessage;
        this.fieldErrors = fieldErrors == null ? Map.of() : Map.copyOf(fieldErrors);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public ApiException(ErrorCode code) {
        this(code, null, null, null);
    }

    public static ApiException notFound() {
        return new ApiException(ErrorCode.NOT_FOUND);
    }

    public static ApiException invalidCredentials() {
        return new ApiException(ErrorCode.INVALID_CREDENTIALS);
    }

    public static ApiException unauthenticated() {
        return new ApiException(ErrorCode.UNAUTHENTICATED);
    }

    public static ApiException validation(Map<String, String> fieldErrors) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, null, fieldErrors, null);
    }

    public static ApiException validation(String field, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message, Map.of(field, message), null);
    }

    public static ApiException conflict(String field, String message) {
        return new ApiException(ErrorCode.CONFLICT, message, field == null ? null : Map.of(field, message), null);
    }

    public static ApiException rateLimited(long retryAfterSeconds) {
        return new ApiException(ErrorCode.RATE_LIMITED, null, null, retryAfterSeconds);
    }

    public static ApiException unavailable() {
        return new ApiException(ErrorCode.SERVICE_UNAVAILABLE);
    }

    public ErrorCode code() {
        return code;
    }

    public String safeMessage() {
        return safeMessage;
    }

    public Map<String, String> fieldErrors() {
        return fieldErrors;
    }

    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }
}
