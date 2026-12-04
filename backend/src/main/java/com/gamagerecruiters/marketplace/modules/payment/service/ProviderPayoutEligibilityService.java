package com.gamagerecruiters.marketplace.modules.payment.service;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
@Service
public class ProviderPayoutEligibilityService {
    private final UserInternalService users;
    public ProviderPayoutEligibilityService(UserInternalService users) {
        this.users = Objects.requireNonNull(users);
    }
    public void requireActiveProvider(String providerId) {
        if (providerId == null || providerId.isBlank()) {
            throw new IllegalArgumentException("Provider ID is required");
        }
        var contact = users.getContactById(providerId);
        if (contact == null || !providerId.equals(contact.id()) || contact.status() != UserStatus.ACTIVE) {
            throw new ApiException(HttpStatus.CONFLICT, "PAYOUT_ACCOUNT_RESTRICTED", "Provider account is not eligible for payout");
        }
    }
}
