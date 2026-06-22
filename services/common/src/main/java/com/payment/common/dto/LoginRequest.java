package com.payment.common.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(
    @NotBlank @Email String email,
    @NotBlank String passwordHash,
    @NotBlank String salt,
    @Size(min = 1, max = 512) String deviceFingerprint
) {}
