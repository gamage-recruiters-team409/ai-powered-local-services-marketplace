package com.gamagerecruiters.marketplace.modules.moderation.security;

import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.security.Roles;

/**
 * {@code @PreAuthorize} expressions for the WP09 moderation console (FR-ADM-005), using the shared admin area-access
 * policy. Moderation is the MODERATOR area.
 *
 * <ul>
 *   <li><b>Reads</b> ({@link #VIEW}): the MODERATOR area — MODERATOR (its own area) and SUPER_ADMIN (read-only);
 *       every other role 403, no token 401. ADMIN is deliberately NOT in the moderation area.</li>
 *   <li><b>Writes</b> ({@link #EDIT}): MODERATOR only; SUPER_ADMIN is read-only (403) and every other role 403.</li>
 *   <li><b>Report</b> ({@link #REPORTER}): any signed-in platform user (customers and providers report content).</li>
 * </ul>
 */
public final class ModerationAccess {

    private static final String POLICY = "@" + AdminAccessPolicyService.BEAN_NAME;

    public static final String VIEW = POLICY + ".canViewArea(authentication, '" + Roles.MODERATOR + "')";

    public static final String EDIT = POLICY + ".canEditArea(authentication, '" + Roles.MODERATOR + "')";

    public static final String REPORTER = "hasAnyRole('" + Roles.CUSTOMER + "', '" + Roles.PROVIDER + "')";

    private ModerationAccess() {
    }
}
