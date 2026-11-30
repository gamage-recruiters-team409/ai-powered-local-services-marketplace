package com.gamagerecruiters.marketplace.modules.provider.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.catalog.service.CategoryService;
import com.gamagerecruiters.marketplace.modules.customer.service.DistrictCatalog;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderType;
import com.gamagerecruiters.marketplace.modules.provider.dto.CreateProviderProfileRequest;
import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderProfileResponse;
import com.gamagerecruiters.marketplace.modules.provider.filestorage.ProfileImageStorageService;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationReverificationService;

@ExtendWith(MockitoExtension.class)
class ProviderProfileOptionalLocationServiceTest {

    private static final String USER_ID = "profile-test-provider";

    @Mock private ProviderProfileRepository repository;
    @Mock private MongoTemplate mongoTemplate;
    @Mock private CategoryService categoryService;
    @Mock private DistrictCatalog districtCatalog;
    @Mock private ProviderVerificationReverificationService reverificationService;
    @Mock private ProfileImageStorageService imageStorage;

    @InjectMocks private ProviderProfileServiceImpl service;

    @BeforeEach
    void authenticate() {
        UserPrincipal principal = new UserPrincipal(USER_ID, "test@example.com", Role.PROVIDER);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities())
        );
    }

    @AfterEach
    void cleanup() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void allowsCreationWithServiceAreasButWithoutDistrictAndCity() {
        CreateProviderProfileRequest request = new CreateProviderProfileRequest();
        request.setProviderType(ProviderType.INDIVIDUAL);
        request.setDisplayName("Test Provider");
        request.setServiceAreaDistricts(List.of("Colombo"));

        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(districtCatalog.getAllDistricts()).thenReturn(Set.of("Colombo"));
        when(repository.save(any(ProviderProfile.class))).thenAnswer(invocation -> {
            ProviderProfile p = invocation.getArgument(0);
            p.setId("new-profile");
            return p;
        });

        ProviderProfileResponse result = service.createMyProfile(request);

        assertEquals("Test Provider", result.getDisplayName());
        assertEquals(ProviderType.INDIVIDUAL, result.getProviderType());
        assertNull(result.getDistrict());
        assertNull(result.getCity());
        assertEquals(List.of("Colombo"), result.getServiceAreaDistricts());
        verify(repository).save(any(ProviderProfile.class));
    }
}
