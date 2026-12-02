package com.gamagerecruiters.marketplace.modules.auth.service;

import java.time.Instant;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.util.ValidationUtils;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.dto.AuthResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.GoogleAuthRequest;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.service.GoogleIdTokenVerifier.GoogleIdentity;

@Service
public class GoogleAuthServiceImpl implements GoogleAuthService {

    private static final Logger log = LoggerFactory.getLogger(GoogleAuthServiceImpl.class);

    private final UserRepository userRepository;
    private final AuthTokenRepository authTokenRepository;
    private final TokenService tokenService;
    private final GoogleIdTokenVerifier googleIdTokenVerifier;
    private final MongoTemplate mongoTemplate;
    private final String googleClientId;
    private final int lockDurationMinutes;

    public GoogleAuthServiceImpl(
            UserRepository userRepository,
            AuthTokenRepository authTokenRepository,
            TokenService tokenService,
            GoogleIdTokenVerifier googleIdTokenVerifier,
            MongoTemplate mongoTemplate,
            @Value("${google.client-id:}") String googleClientId,
            @Value("${app.auth.lock-duration-minutes:15}") int lockDurationMinutes
    ) {
        this.userRepository = userRepository;
        this.authTokenRepository = authTokenRepository;
        this.tokenService = tokenService;
        this.googleIdTokenVerifier = googleIdTokenVerifier;
        this.mongoTemplate = mongoTemplate;
        this.googleClientId = googleClientId != null ? googleClientId.trim() : "";
        this.lockDurationMinutes = lockDurationMinutes;
    }

    @Override
    public AuthResponse authenticate(GoogleAuthRequest request) {
        if (googleClientId.isBlank()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "GOOGLE_SIGN_IN_UNAVAILABLE",
                    "Google sign-in is currently unavailable"
            );
        }

        GoogleIdentity identity = googleIdTokenVerifier.verify(request.idToken(), googleClientId);

        // 1. Existing user linked by googleId
        Optional<User> byGoogleId = userRepository.findByGoogleId(identity.sub());
        if (byGoogleId.isPresent()) {
            User user = byGoogleId.get();
            rejectAdminSignIn(user.getRole());
            AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, lockDurationMinutes);
            if (user.getStatus() != UserStatus.ACTIVE) {
                AuthAccountSupport.throwForNonActiveStatus(user.getStatus());
            }
            AuthAccountSupport.resetFailedLoginTrackingAtomic(user, userRepository, mongoTemplate);
            AuthAccountSupport.recordLastActiveAt(mongoTemplate, user.getId(), log);
            return AuthAccountSupport.issueTokens(user, tokenService, authTokenRepository);
        }

        // 2. Fail closed for non-authoritative emails before any email lookup or account creation
        if (!identity.emailAuthoritative()) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "GOOGLE_EMAIL_NOT_AUTHORITATIVE",
                    "Google cannot confirm ownership of this email address. Please sign up or log in with your email and password instead."
            );
        }

        // 3. Existing user matched by normalized email (atomic conditional linking)
        Optional<User> byEmail = userRepository.findByEmail(identity.email());
        if (byEmail.isPresent()) {
            User linkedUser = linkExistingUserAtomically(byEmail.get(), identity.sub());
            AuthAccountSupport.resetFailedLoginTrackingAtomic(linkedUser, userRepository, mongoTemplate);
            AuthAccountSupport.recordLastActiveAt(mongoTemplate, linkedUser.getId(), log);
            return AuthAccountSupport.issueTokens(linkedUser, tokenService, authTokenRepository);
        }

        // 3. New account creation
        if (request.role() != null && request.role() != Role.CUSTOMER && request.role() != Role.PROVIDER) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "GOOGLE_SIGN_IN_NOT_ALLOWED",
                    "Google sign-in is only permitted for CUSTOMER or PROVIDER roles"
            );
        }

        if (request.role() == null
                || !Boolean.TRUE.equals(request.acceptedTerms())
                || request.policyVersion() == null
                || request.policyVersion().isBlank()) {
            throw new ResourceConflictException(
                    "GOOGLE_SIGNUP_REQUIRED",
                    "Role, terms acceptance, and policy version are required to complete Google sign-up"
            );
        }

        String normalizedName = resolveAndValidateName(identity.name(), identity.email());

        User newUser = new User();
        newUser.setName(normalizedName);
        newUser.setEmail(identity.email());
        newUser.setPhone(null);
        newUser.setPasswordHash(null);
        newUser.setMustChangePassword(false);
        newUser.setRole(request.role());
        newUser.setStatus(UserStatus.ACTIVE);
        newUser.setEmailVerified(true);
        newUser.setConsentStatus(true);
        newUser.setConsentAt(Instant.now());
        newUser.setConsentPolicyVersion(request.policyVersion().trim());
        newUser.setGoogleId(identity.sub());
        newUser.setFailedLoginCount(0);
        newUser.setCreatedAt(Instant.now());

        User saved = saveUserSafely(newUser);
        AuthAccountSupport.recordLastActiveAt(mongoTemplate, saved.getId(), log);
        return AuthAccountSupport.issueTokens(saved, tokenService, authTokenRepository);
    }

    private User linkExistingUserAtomically(User candidate, String googleSub) {
        User current = candidate;
        for (int attempt = 0; attempt < 2; attempt++) {
            rejectAdminSignIn(current.getRole());
            if (current.getGoogleId() != null) {
                if (current.getGoogleId().equals(googleSub)) {
                    requireSignInAllowed(current);
                    return current;
                }
                throw new ResourceConflictException(
                        "ACCOUNT_CONFLICT",
                        "An account conflict occurred. Please try again."
                );
            }

            AuthAccountSupport.checkLockAndAutoUnlockAtomic(current, userRepository, mongoTemplate, lockDurationMinutes);
            if (current.getStatus() != UserStatus.ACTIVE && current.getStatus() != UserStatus.PENDING_VERIFICATION) {
                AuthAccountSupport.throwForNonActiveStatus(current.getStatus());
            }

            boolean wasUnverified = !current.isEmailVerified()
                    || current.getStatus() == UserStatus.PENDING_VERIFICATION;

            Criteria criteria = Criteria.where("_id").is(current.getId())
                    .and("googleId").is(null)
                    .and("status").in(UserStatus.ACTIVE, UserStatus.PENDING_VERIFICATION);

            Update update = new Update().set("googleId", googleSub);
            if (wasUnverified) {
                criteria = criteria.orOperator(
                        Criteria.where("emailVerified").is(false),
                        Criteria.where("status").is(UserStatus.PENDING_VERIFICATION)
                );
                update.set("emailVerified", true)
                        .set("status", UserStatus.ACTIVE)
                        .set("passwordHash", null)
                        .set("mustChangePassword", false);
            }

            User updated;
            try {
                updated = mongoTemplate.findAndModify(
                        Query.query(criteria),
                        update,
                        FindAndModifyOptions.options().returnNew(true),
                        User.class
                );
            } catch (DuplicateKeyException ex) {
                throw new ResourceConflictException(
                        "ACCOUNT_CONFLICT",
                        "An account conflict occurred. Please try again."
                );
            }

            if (updated != null) {
                if (wasUnverified) {
                    authTokenRepository.revokeAllActiveTokensByUserId(updated.getId());
                }
                return updated;
            }

            current = userRepository.findById(current.getId())
                    .orElseThrow(() -> new ResourceConflictException(
                            "ACCOUNT_CONFLICT",
                            "An account conflict occurred. Please try again."
                    ));
        }

        if (googleSub.equals(current.getGoogleId())) {
            requireSignInAllowed(current);
            return current;
        }
        throw new ResourceConflictException(
                "ACCOUNT_CONFLICT",
                "An account conflict occurred. Please try again."
        );
    }

    private void requireSignInAllowed(User user) {
        AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, lockDurationMinutes);
        if (user.getStatus() != UserStatus.ACTIVE) {
            AuthAccountSupport.throwForNonActiveStatus(user.getStatus());
        }
    }

    private static void rejectAdminSignIn(Role role) {
        if (role != Role.CUSTOMER && role != Role.PROVIDER) {
            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "GOOGLE_SIGN_IN_NOT_ALLOWED",
                    "Administrative accounts cannot sign in with Google"
            );
        }
    }

    private static String resolveAndValidateName(String googleName, String email) {
        String normalized = normalizeAndTruncateName(googleName);
        if (ValidationUtils.isValidFullName(normalized)) {
            return normalized;
        }

        String localPart = email == null ? "" : email.split("@", 2)[0];
        String fallbackName = localPart
                .replace('.', ' ')
                .replace('_', ' ')
                .replace('-', ' ')
                .replace('+', ' ')
                .replaceAll("\\s+", " ");
        normalized = normalizeAndTruncateName(fallbackName);
        return ValidationUtils.isValidFullName(normalized) ? normalized : "Google User";
    }

    private static String normalizeAndTruncateName(String name) {
        String normalized = ValidationUtils.normalizeFullName(name);
        if (normalized != null && normalized.length() > 100) {
            normalized = ValidationUtils.normalizeFullName(normalized.substring(0, 100));
        }
        return normalized;
    }

    private User saveUserSafely(User user) {
        try {
            return userRepository.save(user);
        } catch (DuplicateKeyException ex) {
            throw new ResourceConflictException(
                    "ACCOUNT_CONFLICT",
                    "An account conflict occurred. Please try again."
            );
        }
    }
}
