package com.gamagerecruiters.marketplace.modules.finance.security;

import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.security.Roles;

/**
 * {@code @PreAuthorize} expressions for Finance Admin console endpoints (FR-ADM-007 + SRS 13.3/13.5).
 * Read-only access is open to FINANCE_ADMIN area (which includes FINANCE_ADMIN and SUPER_ADMIN read-only).
 * All writes or other roles are 403; unauthenticated is 401.
 */
public final class FinanceAdminAccess {

    public static final String FINANCE_AREA_VIEW =
            "@" + AdminAccessPolicyService.BEAN_NAME + ".canViewArea(authentication, '" + Roles.FINANCE_ADMIN + "')";

    private FinanceAdminAccess() {
    }
}
