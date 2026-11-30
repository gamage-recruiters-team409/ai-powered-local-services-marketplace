package com.gamagerecruiters.marketplace.modules.finance.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;

class FinanceAreaSecurityTest {

    private final AdminAccessPolicyService policy = new AdminAccessPolicyService();

    private Authentication auth(Role role) {
        UserPrincipal principal = new UserPrincipal("user-id", "test@test.com", role);
        return new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities());
    }

    @Test
    @DisplayName("FINANCE_ADMIN can view FINANCE_ADMIN area (via canEdit)")
    void financeAdminCanView() {
        assertThat(policy.canViewArea(auth(Role.FINANCE_ADMIN), Role.FINANCE_ADMIN)).isTrue();
    }

    @Test
    @DisplayName("SUPER_ADMIN can view FINANCE_ADMIN area (read-only via canView)")
    void superAdminCanView() {
        assertThat(policy.canViewArea(auth(Role.SUPER_ADMIN), Role.FINANCE_ADMIN)).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "SUPPORT_ADMIN", "MODERATOR", "CUSTOMER", "PROVIDER"})
    @DisplayName("Other roles cannot view FINANCE_ADMIN area → 403")
    void otherRolesCannotView(Role role) {
        assertThat(policy.canViewArea(auth(role), Role.FINANCE_ADMIN)).isFalse();
    }

    @Test
    @DisplayName("Null authentication cannot view FINANCE_ADMIN area → 401/403")
    void nullAuthCannotView() {
        assertThat(policy.canViewArea(null, Role.FINANCE_ADMIN)).isFalse();
    }

    @Test
    @DisplayName("SUPER_ADMIN cannot edit FINANCE_ADMIN area (read-only)")
    void superAdminCannotEdit() {
        assertThat(policy.canEditArea(auth(Role.SUPER_ADMIN), Role.FINANCE_ADMIN)).isFalse();
    }

    @Test
    @DisplayName("FINANCE_ADMIN can edit FINANCE_ADMIN area")
    void financeAdminCanEdit() {
        assertThat(policy.canEditArea(auth(Role.FINANCE_ADMIN), Role.FINANCE_ADMIN)).isTrue();
    }
}
