package com.opalzora.liveview.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;

/**
 * Response envelope used by every endpoint: {@code { success, data, error, timestamp, path, requestId }}.
 * Matches frontend/src/api/httpApi.ts.
 */
public record ApiResponse<T>(
        boolean success,
        T data,
        @JsonInclude(JsonInclude.Include.NON_NULL) ApiError error,
        String timestamp,
        @JsonInclude(JsonInclude.Include.NON_NULL) String path,
        @JsonInclude(JsonInclude.Include.NON_NULL) String requestId) {

    public record ApiError(
            String code,
            String message,
            @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> fieldErrors) {}

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, Instant.now().toString(), null, null);
    }

    public static ApiResponse<Void> error(ErrorCode code, String message, Map<String, String> fieldErrors, String path, String requestId) {
        return new ApiResponse<>(false, null, new ApiError(code.name(), message, fieldErrors), Instant.now().toString(), path, requestId);
    }
}
