package com.payment.common.dto;

public record RefreshResponse(
    String accessToken,
    long expiresIn
) {}
