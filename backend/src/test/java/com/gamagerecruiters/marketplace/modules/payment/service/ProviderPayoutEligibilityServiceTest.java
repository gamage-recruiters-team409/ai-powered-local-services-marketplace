package com.gamagerecruiters.marketplace.modules.payment.service;

import org.junit.jupiter.api.Test;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ProviderPayoutEligibilityServiceTest {
    @Test
    void onlyActiveMatchingAccountIsEligible() {
        var users = mock(UserInternalService.class);
        var service = new ProviderPayoutEligibilityService(users);
        for (var status : UserStatus.values()) {
            when(users.getContactById("provider-1")).thenReturn(
                new UserInternalService.UserContact("provider-1", "Provider", "test@example.test", status));
            if (status == UserStatus.ACTIVE) {
                assertDoesNotThrow(() -> service.requireActiveProvider("provider-1"));
            } else {
                assertThrows(ApiException.class, () -> service.requireActiveProvider("provider-1"));
            }
        }
    }
    @Test
    void missingOrMismatchedAccountIsRejected() {
        var users = mock(UserInternalService.class);
        var service = new ProviderPayoutEligibilityService(users);
        assertThrows(ApiException.class, () -> service.requireActiveProvider("provider-1"));
        when(users.getContactById("provider-1")).thenReturn(
            new UserInternalService.UserContact("other", "Provider", "test@example.test", UserStatus.ACTIVE));
        assertThrows(ApiException.class, () -> service.requireActiveProvider("provider-1"));
    }
}