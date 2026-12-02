
package com.gamagerecruiters.marketplace.modules.provider.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.provider.crypto.ProviderPayoutEncryptionService;
import com.gamagerecruiters.marketplace.modules.provider.dto.UpdateProviderPayoutDetailsRequest;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

@ExtendWith(MockitoExtension.class)
class ProviderPayoutNameValidationTest {

    @Mock
    private ProviderProfileRepository providerProfileRepository;

    @Mock
    private ProviderPayoutEncryptionService encryptionService;

    @Mock
    private MongoTemplate mongoTemplate;

    @InjectMocks
    private ProviderPayoutDetailsServiceImpl service;

    @BeforeEach
    void setUp() {
        UserPrincipal principal = new UserPrincipal(
                "provider-user-1",
                "provider@example.com",
                Role.PROVIDER
        );

        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        principal,
                        null,
                        principal.getAuthorities()
                )
        );
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsAccountHolderNameContainingNumbers() {
        assertInvalidName("Yara123");
    }

    @Test
    void rejectsAccountHolderNameContainingSpecialCharacters() {
        assertInvalidName("Yara@Services");
    }

    @Test
    void rejectsAccountHolderNameContainingPunctuation() {
        assertInvalidName("Yara-S");
    }

    private void assertInvalidName(String name) {
        UpdateProviderPayoutDetailsRequest request =
                new UpdateProviderPayoutDetailsRequest();

        request.setBankName("Seylan Bank");
        request.setAccountHolderName(name);
        request.setAccountNumber("123456789012");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.updateMyPayoutDetails(request)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        verifyNoInteractions(encryptionService);
        verifyNoInteractions(mongoTemplate);
        verifyNoInteractions(providerProfileRepository);
    }
}
