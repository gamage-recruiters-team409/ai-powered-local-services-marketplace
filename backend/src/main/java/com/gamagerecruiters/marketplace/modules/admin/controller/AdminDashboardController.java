package com.gamagerecruiters.marketplace.modules.admin.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.admin.dto.AdminDashboardResponse;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminDashboardService;

/**
 * Controller for the operational Admin Dashboard (WP09).
 * Accessible to ADMIN and SUPER_ADMIN (read-only view).
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/admin/dashboard")
@PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, T(com.gamagerecruiters.marketplace.modules.auth.domain.Role).ADMIN)")
public class AdminDashboardController {

    private final AdminDashboardService dashboardService;

    public AdminDashboardController(AdminDashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    @GetMapping
    public ResponseEntity<AdminDashboardResponse> getDashboard(
            @RequestParam(defaultValue = "30d") String range) {
        return ResponseEntity.ok(dashboardService.getDashboard(range));
    }
}
