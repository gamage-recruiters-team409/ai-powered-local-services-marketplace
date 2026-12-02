package com.gamagerecruiters.marketplace.modules.completion.photo;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;

@WebMvcTest(CompletionPhotoController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class
})
@ActiveProfiles("test")
class CompletionPhotoControllerTest {

    private static final String URL = "/api/v1/bookings/booking-1/completion/photos";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private CompletionPhotoService photoService;

    private void mockUser(String token, String userId, Role role) {
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getUserIdFromToken(token)).thenReturn(userId);
        when(tokenService.getRoleFromToken(token)).thenReturn(role);
        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@test.local");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById(userId)).thenReturn(user);
    }

    private static MockMultipartFile photo() {
        return new MockMultipartFile("file", "photo.jpg", "image/jpeg", CompletionPhotoServiceTest.JPEG);
    }

    @Test
    @DisplayName("PROVIDER uploads a photo (201) with the provider ID from the token and the client's upload key")
    void providerUploads() throws Exception {
        mockUser("provider-token", "prov-1", Role.PROVIDER);
        when(photoService.upload(eq("booking-1"), eq("prov-1"), eq("file-key-0001"), any())).thenReturn(new CompletionPhotoResponse(
                "completion/booking-1/abc", "https://signed/abc", Instant.parse("2026-12-01T09:00:00Z")));

        mockMvc.perform(multipart(URL).file(photo()).param("uploadKey", "file-key-0001")
                        .header("Authorization", "Bearer provider-token"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.photoRef").value("completion/booking-1/abc"))
                .andExpect(jsonPath("$.url").value("https://signed/abc"));
    }

    @Test
    @DisplayName("CUSTOMER gets 403 and no token gets 401; nothing is uploaded")
    void othersRejected() throws Exception {
        mockUser("customer-token", "cust-1", Role.CUSTOMER);
        mockMvc.perform(multipart(URL).file(photo()).header("Authorization", "Bearer customer-token"))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart(URL).file(photo()))
                .andExpect(status().isUnauthorized());
        verify(photoService, never()).upload(anyString(), anyString(), any(), any());
    }
}
