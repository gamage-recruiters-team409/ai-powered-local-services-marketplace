package com.gamagerecruiters.marketplace.modules.auth.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock
    private TokenService tokenService;

    @Mock
    private UserInternalService userInternalService;

    private JwtAuthenticationEntryPoint entryPoint;
    private JwtAuthenticationFilter jwtAuthenticationFilter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        entryPoint = new JwtAuthenticationEntryPoint();
        ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());
        jwtAuthenticationFilter = new JwtAuthenticationFilter(tokenService, userInternalService, entryPoint, objectMapper);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("Valid token with active user in DB should authenticate and proceed down filter chain")
    void shouldAuthenticateWhenTokenIsValidAndUserIsActive() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.CUSTOMER);

        User activeUser = new User();
        activeUser.setId("user-1");
        activeUser.setEmail("active@marketplace.local");
        activeUser.setRole(Role.CUSTOMER);
        activeUser.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById("user-1")).thenReturn(activeUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isInstanceOf(UserPrincipal.class);
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        assertThat(principal.getUserId()).isEqualTo("user-1");
        assertThat(principal.getEmail()).isEqualTo("active@marketplace.local");
        assertThat(principal.getRole()).isEqualTo(Role.CUSTOMER);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("Missing Authorization header should pass through filter chain without authenticating")
    void shouldAllowRequestWhenAuthorizationHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/public");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("Public search request with a valid token should authenticate without a database lookup")
    void shouldAuthenticatePublicRequestWithoutDatabaseLookup() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/search");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.CUSTOMER);
        when(tokenService.getEmailFromToken("valid-token")).thenReturn("public@marketplace.local");

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(userInternalService, never()).getById("user-1");
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        assertThat(principal.getUserId()).isEqualTo("user-1");
        assertThat(principal.getEmail()).isEqualTo("public@marketplace.local");
        assertThat(principal.getRole()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    @DisplayName("Public AI match click request with a valid token should validate the current account")
    void shouldValidateCurrentAccountForAiMatchClick() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/search/ai-match-click");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.CUSTOMER);

        User activeUser = new User();
        activeUser.setId("user-1");
        activeUser.setEmail("public@marketplace.local");
        activeUser.setRole(Role.CUSTOMER);
        activeUser.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById("user-1")).thenReturn(activeUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(userInternalService).getById("user-1");
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        UserPrincipal principal = (UserPrincipal) authentication.getPrincipal();
        assertThat(principal.getUserId()).isEqualTo("user-1");
        assertThat(principal.getRole()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    @DisplayName("Suspended account cannot use a valid token for semantic search")
    void shouldRejectSuspendedAccountOnSemanticSearch() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/search/semantic");
        request.addHeader("Authorization", "Bearer suspended-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("suspended-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("suspended-token")).thenReturn("u-suspended-ai");
        when(tokenService.getRoleFromToken("suspended-token")).thenReturn(Role.CUSTOMER);

        User suspendedUser = new User();
        suspendedUser.setId("u-suspended-ai");
        suspendedUser.setEmail("suspended-ai@marketplace.local");
        suspendedUser.setRole(Role.CUSTOMER);
        suspendedUser.setStatus(UserStatus.SUSPENDED);
        when(userInternalService.getById("u-suspended-ai")).thenReturn(suspendedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(userInternalService).getById("u-suspended-ai");
        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("User account is inactive or does not exist");
    }

    @Test
    @DisplayName("Deleted account cannot use a valid token for comparison summaries")
    void shouldRejectDeletedAccountOnComparisonSummary() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/search/comparison-summary");
        request.addHeader("Authorization", "Bearer deleted-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("deleted-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("deleted-token")).thenReturn("u-deleted-ai");
        when(tokenService.getRoleFromToken("deleted-token")).thenReturn(Role.CUSTOMER);
        when(userInternalService.getById("u-deleted-ai"))
                .thenThrow(new ResourceNotFoundException("User not found"));

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("User account is inactive or does not exist");
    }

    @Test
    @DisplayName("Changed role cannot use a stale token for the public AI match click endpoint")
    void shouldRejectChangedRoleOnAiMatchClick() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/search/ai-match-click");
        request.addHeader("Authorization", "Bearer stale-role-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("stale-role-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("stale-role-token")).thenReturn("u-changed-role");
        when(tokenService.getRoleFromToken("stale-role-token")).thenReturn(Role.CUSTOMER);

        User changedRoleUser = new User();
        changedRoleUser.setId("u-changed-role");
        changedRoleUser.setEmail("changed-role@marketplace.local");
        changedRoleUser.setRole(Role.PROVIDER);
        changedRoleUser.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById("u-changed-role")).thenReturn(changedRoleUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("Token permissions have been superseded by account changes");
    }

    @Test
    @DisplayName("Account requiring password change cannot use a valid token for semantic search")
    void shouldRejectPasswordChangeRequiredAccountOnSemanticSearch() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/search/semantic");
        request.addHeader("Authorization", "Bearer flagged-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("flagged-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("flagged-token")).thenReturn("u-flagged-ai");
        when(tokenService.getRoleFromToken("flagged-token")).thenReturn(Role.CUSTOMER);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged-ai");
        flaggedUser.setEmail("flagged-ai@marketplace.local");
        flaggedUser.setRole(Role.CUSTOMER);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged-ai")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("Public listing detail route with a token should still load the current user from the database")
    void shouldLoadCurrentUserForPublicListingDetailRoute() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/listings/listing-1");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.CUSTOMER);

        User activeUser = new User();
        activeUser.setId("user-1");
        activeUser.setEmail("public@marketplace.local");
        activeUser.setRole(Role.CUSTOMER);
        activeUser.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById("user-1")).thenReturn(activeUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(userInternalService).getById("user-1");
    }

    @Test
    @DisplayName("Protected provider profile route should still load the current user from the database")
    void shouldLoadCurrentUserForProtectedProviderMeRoute() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/providers/me");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.PROVIDER);

        User activeProvider = new User();
        activeProvider.setId("user-1");
        activeProvider.setEmail("provider@marketplace.local");
        activeProvider.setRole(Role.PROVIDER);
        activeProvider.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById("user-1")).thenReturn(activeProvider);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        verify(userInternalService).getById("user-1");
    }

    @Test
    @DisplayName("Malformed or invalid token should return 401 with standard error body and halt filter chain")
    void shouldRejectWhenTokenIsMalformedOrInvalid() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer invalid-garbage-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("invalid-garbage-token")).thenReturn(false);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).contains("application/json");
        assertThat(response.getContentAsString()).contains("\"status\":401");
        assertThat(response.getContentAsString()).contains("\"error\":\"UNAUTHORIZED\"");
        assertThat(response.getContentAsString()).contains("Authentication token is invalid or expired");
    }

    @Test
    @DisplayName("Expired token should return 401 with standard error body and halt filter chain")
    void shouldRejectWhenTokenIsExpired() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer expired-jwt-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("expired-jwt-token")).thenReturn(false);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentType()).contains("application/json");
        assertThat(response.getContentAsString()).contains("\"status\":401");
        assertThat(response.getContentAsString()).contains("\"error\":\"UNAUTHORIZED\"");
        assertThat(response.getContentAsString()).contains("Authentication token is invalid or expired");
    }

    @Test
    @DisplayName("User suspended after token issuance should return 401 and halt filter chain")
    void shouldRejectWhenUserIsSuspendedAfterTokenIssued() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("user-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("user-token")).thenReturn("u-suspended");
        when(tokenService.getRoleFromToken("user-token")).thenReturn(Role.CUSTOMER);

        User suspendedUser = new User();
        suspendedUser.setId("u-suspended");
        suspendedUser.setEmail("suspended@marketplace.local");
        suspendedUser.setRole(Role.CUSTOMER);
        suspendedUser.setStatus(UserStatus.SUSPENDED);
        when(userInternalService.getById("u-suspended")).thenReturn(suspendedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"status\":401");
        assertThat(response.getContentAsString()).contains("User account is inactive or does not exist");
    }

    @Test
    @DisplayName("User deactivated after token issuance should return 401 and halt filter chain")
    void shouldRejectWhenUserIsDeactivatedAfterTokenIssued() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("user-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("user-token")).thenReturn("u-deactivated");
        when(tokenService.getRoleFromToken("user-token")).thenReturn(Role.CUSTOMER);

        User deactivatedUser = new User();
        deactivatedUser.setId("u-deactivated");
        deactivatedUser.setEmail("deactivated@marketplace.local");
        deactivatedUser.setRole(Role.CUSTOMER);
        deactivatedUser.setStatus(UserStatus.DEACTIVATED);
        when(userInternalService.getById("u-deactivated")).thenReturn(deactivatedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"status\":401");
        assertThat(response.getContentAsString()).contains("User account is inactive or does not exist");
    }

    @Test
    @DisplayName("User deleted from DB after token issuance should return 401 and halt filter chain")
    void shouldRejectWhenUserIsDeletedAfterTokenIssued() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer user-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("user-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("user-token")).thenReturn("u-deleted");
        when(tokenService.getRoleFromToken("user-token")).thenReturn(Role.CUSTOMER);

        when(userInternalService.getById("u-deleted")).thenThrow(new ResourceNotFoundException("User not found"));

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"status\":401");
        assertThat(response.getContentAsString()).contains("User account is inactive or does not exist");
    }

    @Test
    @DisplayName("Role in DB differing from token claim should return 401, granting no stale rights")
    void shouldRejectWhenDatabaseRoleDiffersFromTokenClaim() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/protected");
        request.addHeader("Authorization", "Bearer stale-admin-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        // Token claims ADMIN
        when(tokenService.validateToken("stale-admin-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("stale-admin-token")).thenReturn("u-demoted");
        when(tokenService.getRoleFromToken("stale-admin-token")).thenReturn(Role.ADMIN);

        // Database has CUSTOMER
        User demotedUser = new User();
        demotedUser.setId("u-demoted");
        demotedUser.setEmail("demoted@marketplace.local");
        demotedUser.setRole(Role.CUSTOMER);
        demotedUser.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById("u-demoted")).thenReturn(demotedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("\"status\":401");
        assertThat(response.getContentAsString()).contains("Token permissions have been superseded by account changes");
    }

    @Test
    @DisplayName("User with mustChangePassword=true accessing standard endpoint gets 403 PASSWORD_CHANGE_REQUIRED")
    void shouldRejectNormalEndpointWith403PasswordChangeRequiredWhenUserMustChangePassword() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/customers/me");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("u-flagged");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.ADMIN);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged");
        flaggedUser.setEmail("flagged@marketplace.local");
        flaggedUser.setRole(Role.ADMIN);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("\"status\":403");
        assertThat(response.getContentAsString()).contains("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("User with mustChangePassword=true calling POST /api/v1/auth/change-password is allowed to proceed")
    void shouldAllowPasswordChangePostWhenUserMustChangePassword() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/change-password");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("u-flagged");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.ADMIN);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged");
        flaggedUser.setEmail("flagged@marketplace.local");
        flaggedUser.setRole(Role.ADMIN);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("User with mustChangePassword=true calling POST /api/v1/auth/logout is allowed to proceed")
    void shouldAllowLogoutPostWhenUserMustChangePassword() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/logout");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("u-flagged");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.ADMIN);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged");
        flaggedUser.setEmail("flagged@marketplace.local");
        flaggedUser.setRole(Role.ADMIN);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("User with mustChangePassword=true calling POST /api/v1/auth/refresh is allowed to proceed")
    void shouldAllowRefreshPostWhenUserMustChangePassword() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/refresh");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("u-flagged");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.ADMIN);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged");
        flaggedUser.setEmail("flagged@marketplace.local");
        flaggedUser.setRole(Role.ADMIN);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("GET to /api/v1/auth/change-password is NOT allow-listed and returns 403 PASSWORD_CHANGE_REQUIRED")
    void shouldRejectChangePasswordGetWith403PasswordChangeRequired() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/auth/change-password");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("u-flagged");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.ADMIN);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged");
        flaggedUser.setEmail("flagged@marketplace.local");
        flaggedUser.setRole(Role.ADMIN);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("Similar-looking path /api/v1/auth/change-password-x returns 403 PASSWORD_CHANGE_REQUIRED")
    void shouldRejectSimilarLookingPathWith403PasswordChangeRequired() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/auth/change-password-x");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("u-flagged");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.ADMIN);

        User flaggedUser = new User();
        flaggedUser.setId("u-flagged");
        flaggedUser.setEmail("flagged@marketplace.local");
        flaggedUser.setRole(Role.ADMIN);
        flaggedUser.setStatus(UserStatus.ACTIVE);
        flaggedUser.setMustChangePassword(true);
        when(userInternalService.getById("u-flagged")).thenReturn(flaggedUser);

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        verify(filterChain, never()).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(403);
        assertThat(response.getContentAsString()).contains("PASSWORD_CHANGE_REQUIRED");
    }

    @Test
    @DisplayName("WP01-DEF-005: returns 503 SERVICE_UNAVAILABLE when getById throws DataAccessException")
    void doFilterInternal_dataAccessException_returns503() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/users/me");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.CUSTOMER);
        when(userInternalService.getById("user-1"))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("MongoDB unreachable"));

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(response.getContentAsString()).contains("SERVICE_UNAVAILABLE");
        assertThat(response.getContentAsString()).contains("Service temporarily unavailable. Please try again shortly.");
        assertThat(response.getContentAsString()).doesNotContain("DataAccessResourceFailureException");
        verify(filterChain, never()).doFilter(any(), any());
    }

    @Test
    @DisplayName("WP01-DEF-005: returns 401 when getById throws non-infrastructure exception")
    void doFilterInternal_notFoundException_returns401() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/users/me");
        request.addHeader("Authorization", "Bearer valid-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain filterChain = spy(new MockFilterChain());

        when(tokenService.validateToken("valid-token")).thenReturn(true);
        when(tokenService.getUserIdFromToken("valid-token")).thenReturn("user-1");
        when(tokenService.getRoleFromToken("valid-token")).thenReturn(Role.CUSTOMER);
        when(userInternalService.getById("user-1"))
                .thenThrow(new com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException("User not found"));

        jwtAuthenticationFilter.doFilter(request, response, filterChain);

        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("User account is inactive or does not exist");
        verify(filterChain, never()).doFilter(any(), any());
    }
}
