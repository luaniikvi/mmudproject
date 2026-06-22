package com.payment.common.dto;

import java.time.Instant;

public record ApiError(
    int status,
    String error,
    String message,
    Instant timestamp
) {
    public static ApiError of(int status, String error, String message) {
        return new ApiError(status, error, message, Instant.now());
    }

    public static ApiError badRequest(String message) {
        return of(400, "Bad Request", message);
    }

    public static ApiError unauthorized(String message) {
        return of(401, "Unauthorized", message);
    }

    public static ApiError forbidden(String message) {
        return of(403, "Forbidden", message);
    }

    public static ApiError notFound(String message) {
        return of(404, "Not Found", message);
    }

    public static ApiError conflict(String message) {
        return of(409, "Conflict", message);
    }

    public static ApiError internal(String message) {
        return of(500, "Internal Server Error", message);
    }
}
