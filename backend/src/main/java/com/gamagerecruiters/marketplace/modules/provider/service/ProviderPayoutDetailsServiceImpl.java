
package com.gamagerecruiters.marketplace.modules.provider.service;

import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.provider.crypto.ProviderPayoutEncryptionService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderPayoutDetailsResponse;
import com.gamagerecruiters.marketplace.modules.provider.dto.UpdateProviderPayoutDetailsRequest;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

@Service
public class ProviderPayoutDetailsServiceImpl
        implements ProviderPayoutDetailsService {

    private static final int VISIBLE_ACCOUNT_NUMBER_DIGITS = 4;
    private static final int MIN_ACCOUNT_NUMBER_DIGITS = 6;
    private static final int MAX_ACCOUNT_NUMBER_DIGITS = 34;

    private static final Pattern ACCOUNT_HOLDER_NAME_PATTERN =
            Pattern.compile(
                    "^[\\p{L}\\p{M}]+(?: [\\p{L}\\p{M}]+)*$"
            );

    private final ProviderProfileRepository providerProfileRepository;
    private final ProviderPayoutEncryptionService encryptionService;
    private final MongoTemplate mongoTemplate;

    public ProviderPayoutDetailsServiceImpl(
            ProviderProfileRepository providerProfileRepository,
            ProviderPayoutEncryptionService encryptionService,
            MongoTemplate mongoTemplate
    ) {
        this.providerProfileRepository = providerProfileRepository;
        this.encryptionService = encryptionService;
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public ProviderPayoutDetailsResponse getMyPayoutDetails() {
        String userId = requireCurrentUserId();

        ProviderProfile profile = requireProviderProfile(userId);

        return toProviderResponse(profile);
    }

    @Override
    public ProviderPayoutDetailsResponse updateMyPayoutDetails(
            UpdateProviderPayoutDetailsRequest request
    ) {
        if (request == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Payout details request is required"
            );
        }

        String userId = requireCurrentUserId();

        String bankName = requireText(
                request.getBankName(),
                "Bank name is required"
        );

        String accountHolderName = validateAccountHolderName(
                request.getAccountHolderName()
        );

        /*
         * If a new number is supplied, the provider is creating
         * or replacing the bank account number.
         *
         * If omitted, the existing encrypted account number
         * is retained.
         */
        boolean replaceAccountNumber =
                request.getAccountNumber() != null;

        String normalizedAccountNumber = null;
        String encryptedAccountNumber = null;

        if (replaceAccountNumber) {
            normalizedAccountNumber = normalizeAccountNumber(
                    request.getAccountNumber()
            );

            encryptedAccountNumber = encryptionService.encrypt(
                    normalizedAccountNumber
            );
        } else {
            ProviderProfile existingProfile =
                    requireProviderProfile(userId);

            if (!hasCompletePayoutDetails(existingProfile)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Account number is required"
                );
            }
        }

        Instant now = Instant.now();

        /*
         * Use an atomic field-level update to avoid overwriting
         * unrelated provider profile information.
         */
        Query query = Query.query(
                Criteria.where("userId").is(userId)
        );

        Update update = new Update()
                .set("payoutBankName", bankName)
                .set("payoutAccountHolderName", accountHolderName)
                .set("updatedAt", now);

        /*
         * Never overwrite the existing encrypted account number
         * when the provider is only updating bank information.
         */
        if (replaceAccountNumber) {
            update.set(
                    "payoutAccountNumberEncrypted",
                    encryptedAccountNumber
            );
        }

        ProviderProfile updatedProfile = mongoTemplate.findAndModify(
                query,
                update,
                FindAndModifyOptions.options().returnNew(true),
                ProviderProfile.class
        );

        if (updatedProfile == null) {
            throw new ResourceNotFoundException(
                    "PROVIDER_PROFILE_NOT_FOUND",
                    "Provider profile not found"
            );
        }

        if (replaceAccountNumber) {
            return toProviderResponse(
                    updatedProfile,
                    normalizedAccountNumber
            );
        }

        return toProviderResponse(updatedProfile);
    }

    @Override
    public Optional<ProviderPayoutDetails> getPayoutDetailsForPayoutProcessing(
            String providerUserId
    ) {
        if (providerUserId == null || providerUserId.isBlank()) {
            return Optional.empty();
        }

        return providerProfileRepository
                .findByUserId(providerUserId.trim())
                .filter(this::hasCompletePayoutDetails)
                .map(profile -> {
                    String accountNumber = encryptionService.decrypt(
                            profile.getPayoutAccountNumberEncrypted()
                    );

                    return new ProviderPayoutDetails(
                            profile.getPayoutBankName(),
                            profile.getPayoutAccountHolderName(),
                            accountNumber
                    );
                });
    }

    private ProviderPayoutDetailsResponse toProviderResponse(
            ProviderProfile profile
    ) {
        if (!hasCompletePayoutDetails(profile)) {
            return new ProviderPayoutDetailsResponse(
                    null,
                    null,
                    null,
                    false,
                    profile.getUpdatedAt()
            );
        }

        String accountNumber = encryptionService.decrypt(
                profile.getPayoutAccountNumberEncrypted()
        );

        return toProviderResponse(profile, accountNumber);
    }

    private ProviderPayoutDetailsResponse toProviderResponse(
            ProviderProfile profile,
            String accountNumber
    ) {
        return new ProviderPayoutDetailsResponse(
                profile.getPayoutBankName(),
                profile.getPayoutAccountHolderName(),
                maskAccountNumber(accountNumber),
                true,
                profile.getUpdatedAt()
        );
    }

    private boolean hasCompletePayoutDetails(ProviderProfile profile) {
        return profile != null
                && hasText(profile.getPayoutBankName())
                && hasText(profile.getPayoutAccountHolderName())
                && hasText(profile.getPayoutAccountNumberEncrypted());
    }

    private String maskAccountNumber(String accountNumber) {
        if (accountNumber == null || accountNumber.isBlank()) {
            return null;
        }

        int visibleDigits = Math.min(
                VISIBLE_ACCOUNT_NUMBER_DIGITS,
                accountNumber.length()
        );

        int maskedLength = accountNumber.length() - visibleDigits;

        return "*".repeat(maskedLength)
                + accountNumber.substring(maskedLength);
    }

    private String normalizeAccountNumber(String accountNumber) {
        if (!hasText(accountNumber)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Account number is required"
            );
        }

        /*
         * Preserve compatibility with older clients that send
         * formatted numbers. Only digits reach encryption/storage.
         */
        if (!accountNumber.matches("[0-9\\s-]+")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Account number must contain only digits"
            );
        }

        String normalized = accountNumber.replaceAll(
                "[\\s-]",
                ""
        );

        if (!normalized.matches(
                "\\d{" + MIN_ACCOUNT_NUMBER_DIGITS
                        + "," + MAX_ACCOUNT_NUMBER_DIGITS + "}"
        )) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Account number must contain between "
                            + MIN_ACCOUNT_NUMBER_DIGITS
                            + " and "
                            + MAX_ACCOUNT_NUMBER_DIGITS
                            + " digits"
            );
        }

        return normalized;
    }

    private String validateAccountHolderName(String value) {
        String name = requireText(
                value,
                "Account holder name is required"
        );

        if (!ACCOUNT_HOLDER_NAME_PATTERN.matcher(name).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Account holder name must contain only letters and spaces"
            );
        }

        if (name.length() > 150) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Account holder name must not exceed 150 characters"
            );
        }

        return name;
    }

    private String requireText(String value, String message) {
        if (!hasText(value)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    message
            );
        }

        return value.trim();
    }

    private ProviderProfile requireProviderProfile(String providerUserId) {
        return providerProfileRepository
                .findByUserId(providerUserId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "PROVIDER_PROFILE_NOT_FOUND",
                        "Provider profile not found"
                ));
    }

    private String requireCurrentUserId() {
        String userId = CurrentUser.getUserId();

        if (!hasText(userId)) {
            throw new AccessDeniedException("Authentication required");
        }

        return userId.trim();
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
