
package com.gamagerecruiters.marketplace.modules.provider.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.Optional;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.provider.crypto.ProviderPayoutEncryptionService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderPayoutDetailsResponse;
import com.gamagerecruiters.marketplace.modules.provider.dto.UpdateProviderPayoutDetailsRequest;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

@ExtendWith(MockitoExtension.class)
class ProviderPayoutMetadataUpdateTest {

    private static final String USER_ID = "provider-user-1";
    private static final String ENCRYPTED_ACCOUNT = "v1:encrypted-test";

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
                USER_ID,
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
    void metadataUpdatePreservesEncryptedAccountNumber() {
        ProviderProfile profile = new ProviderProfile();
        profile.setUserId(USER_ID);
        profile.setPayoutBankName("Old Bank");
        profile.setPayoutAccountHolderName("Test Provider");
        profile.setPayoutAccountNumberEncrypted(ENCRYPTED_ACCOUNT);

        when(providerProfileRepository.findByUserId(USER_ID))
                .thenReturn(Optional.of(profile));

        when(encryptionService.decrypt(ENCRYPTED_ACCOUNT))
                .thenReturn("123456789012");

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(ProviderProfile.class)
        )).thenAnswer(invocation -> {
            Update update = invocation.getArgument(1);

            Document changes = update.getUpdateObject()
                    .get("$set", Document.class);

            assertEquals(3, changes.size());

            assertFalse(
                    changes.containsKey("payoutAccountNumberEncrypted"),
                    "Metadata-only updates must not overwrite the account"
            );

            profile.setPayoutBankName(
                    changes.getString("payoutBankName")
            );

            profile.setPayoutAccountHolderName(
                    changes.getString("payoutAccountHolderName")
            );

            return profile;
        });

        UpdateProviderPayoutDetailsRequest request =
                new UpdateProviderPayoutDetailsRequest();

        request.setBankName("New Bank");
        request.setAccountHolderName("Test Provider");

        // Deliberately omit the account number.
        ProviderPayoutDetailsResponse response =
                service.updateMyPayoutDetails(request);

        assertTrue(response.configured());
        assertEquals("New Bank", response.bankName());
        assertEquals("********9012", response.maskedAccountNumber());

        assertEquals(
                ENCRYPTED_ACCOUNT,
                profile.getPayoutAccountNumberEncrypted()
        );

        verify(encryptionService, never()).encrypt(anyString());
        verify(providerProfileRepository, never())
                .save(any(ProviderProfile.class));
    }

    @Test
    void initialSetupStillRequiresAccountNumber() {
        ProviderProfile profile = new ProviderProfile();
        profile.setUserId(USER_ID);

        when(providerProfileRepository.findByUserId(USER_ID))
                .thenReturn(Optional.of(profile));

        UpdateProviderPayoutDetailsRequest request =
                new UpdateProviderPayoutDetailsRequest();

        request.setBankName("Test Bank");
        request.setAccountHolderName("Test Provider");

        ResponseStatusException exception = assertThrows(
                ResponseStatusException.class,
                () -> service.updateMyPayoutDetails(request)
        );

        assertEquals(
                HttpStatus.BAD_REQUEST,
                exception.getStatusCode()
        );

        verifyNoInteractions(mongoTemplate);
        verifyNoInteractions(encryptionService);
    }
}
