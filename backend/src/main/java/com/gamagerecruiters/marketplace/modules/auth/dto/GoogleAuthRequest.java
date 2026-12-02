package com.gamagerecruiters.marketplace.modules.auth.dto;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record GoogleAuthRequest(
        @NotBlank(message = "Google ID token is required")
        @Size(max = 4096, message = "Google ID token must not exceed 4096 characters")
        String idToken,

        Role role,

        Boolean acceptedTerms,

        @Size(max = 20, message = "Policy version must not exceed 20 characters")
        String policyVersion
) {
}
