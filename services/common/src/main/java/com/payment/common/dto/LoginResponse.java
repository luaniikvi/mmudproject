package com.payment.common.dto;

public record LoginResponse(
    String accessToken,
    String refreshToken,
    long expiresIn,
    String userId,
    String email,
    String role
) {}
