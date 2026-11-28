package com.gamagerecruiters.marketplace.modules.admin.dto;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import jakarta.validation.constraints.NotNull;

public record ChangeAdminRoleRequest(
        @NotNull(message = "role is required")
        Role role,
        String reason
) {}
