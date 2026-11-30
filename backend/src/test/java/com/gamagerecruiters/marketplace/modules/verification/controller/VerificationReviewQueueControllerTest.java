
package com.gamagerecruiters.marketplace.modules.verification.controller;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.verification.service.VerificationAdminService;
import com.gamagerecruiters.marketplace.modules.verification.service.VerificationReviewQueueService;

@WebMvcTest(controllers = {
        VerificationAdminController.class,
        VerificationReviewQueueController.class
})
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class VerificationReviewQueueControllerTest {

    private static final String BASE =
            "/api/v1/admin/provider-verifications";

    private static final String REVIEW_QUEUE =
            BASE + "/review-queue";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private VerificationAdminService verificationAdminService;

    @MockitoBean
    private VerificationReviewQueueService reviewQueueService;

    private void mockUser(
            String token,
            String userId,
            Role role
    ) {
        when(tokenService.validateToken(token))
                .thenReturn(true);

        when(tokenService.getUserIdFromToken(token))
                .thenReturn(userId);

        when(tokenService.getRoleFromToken(token))
                .thenReturn(role);

        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@test.local");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);

        when(userInternalService.getById(userId))
                .thenReturn(user);
    }

    @Test
    void unauthenticatedRequestsCannotReadReviewQueue()
            throws Exception {

        mockMvc.perform(get(REVIEW_QUEUE))
                .andExpect(status().isUnauthorized());

        verify(reviewQueueService, never())
                .getReviewQueue();
    }

    @Test
    void adminCanReadReviewQueue()
            throws Exception {

        mockUser(
                "admin-token",
                "admin-1",
                Role.ADMIN
        );

        when(reviewQueueService.getReviewQueue())
                .thenReturn(List.of());

        mockMvc.perform(
                        get(REVIEW_QUEUE)
                                .header(
                                        "Authorization",
                                        "Bearer admin-token"
                                )
                )
                .andExpect(status().isOk());

        verify(reviewQueueService)
                .getReviewQueue();

        // The fixed review-queue path must not be mistaken
        // for an existing provider-details route.
        verify(verificationAdminService, never())
                .getVerificationDetails("review-queue");
    }

    @Test
    void superAdminCanReadReviewQueue()
            throws Exception {

        mockUser(
                "super-admin-token",
                "super-admin-1",
                Role.SUPER_ADMIN
        );

        when(reviewQueueService.getReviewQueue())
                .thenReturn(List.of());

        mockMvc.perform(
                        get(REVIEW_QUEUE)
                                .header(
                                        "Authorization",
                                        "Bearer super-admin-token"
                                )
                )
                .andExpect(status().isOk());

        verify(reviewQueueService)
                .getReviewQueue();
    }

    @Test
    void restrictedRolesCannotReadReviewQueue()
            throws Exception {

        for (Role role : List.of(
                Role.SUPPORT_ADMIN,
                Role.MODERATOR,
                Role.FINANCE_ADMIN,
                Role.CUSTOMER,
                Role.PROVIDER
        )) {
            String token =
                    "restricted-" + role.name().toLowerCase();

            String userId =
                    "user-" + role.name().toLowerCase();

            mockUser(token, userId, role);

            mockMvc.perform(
                            get(REVIEW_QUEUE)
                                    .header(
                                            "Authorization",
                                            "Bearer " + token
                                    )
                    )
                    .andExpect(status().isForbidden());
        }

        verify(reviewQueueService, never())
                .getReviewQueue();
    }
}
