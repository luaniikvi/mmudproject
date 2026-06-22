package com.payment.common.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record RegisterRequest(
    @NotBlank @Email String email,
    @NotBlank String passwordHash,
    @NotBlank String salt,
    String displayName
) {}
