package com.gamagerecruiters.marketplace.modules.auth.service;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.common.exception.AccountStatusException;
import com.gamagerecruiters.marketplace.modules.auth.domain.AuthToken;
import com.gamagerecruiters.marketplace.modules.auth.domain.TokenType;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.dto.AuthResponse;
import com.gamagerecruiters.marketplace.modules.auth.dto.UserSummaryResponse;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;

/**
 * Shared account-status, activity-tracking, and token-issuance helpers
 * reused across password login and Google sign-in.
 */
final class AuthAccountSupport {

    private AuthAccountSupport() {
    }

    static void checkLockAndAutoUnlock(User user, UserRepository userRepository, int lockDurationMinutes) {
        if (user.getStatus() != UserStatus.LOCKED) {
            return;
        }
        if (user.getLockStartedAt() != null) {
            long minutesLocked = Duration.between(user.getLockStartedAt(), Instant.now()).toMinutes();
            if (minutesLocked >= lockDurationMinutes) {
                user.setStatus(UserStatus.ACTIVE);
                user.setFailedLoginCount(0);
                user.setLockStartedAt(null);
                userRepository.save(user);
                return;
            }
            throw new AccountStatusException(
                    "ACCOUNT_LOCKED",
                    "Your account is temporarily locked due to multiple failed login attempts. Please try again later."
            );
        }
        throw new AccountStatusException(
                "ACCOUNT_LOCKED",
                "Your account is temporarily locked. Please contact support."
        );
    }

    static void checkLockAndAutoUnlockAtomic(User user, MongoTemplate mongoTemplate, int lockDurationMinutes) {
        if (user.getStatus() != UserStatus.LOCKED) {
            return;
        }
        if (user.getLockStartedAt() != null) {
            long minutesLocked = Duration.between(user.getLockStartedAt(), Instant.now()).toMinutes();
            if (minutesLocked >= lockDurationMinutes) {
                if (mongoTemplate != null && user.getId() != null) {
                    mongoTemplate.updateFirst(
                            Query.query(Criteria.where("_id").is(user.getId()).and("status").is(UserStatus.LOCKED)),
                            new Update()
                                    .set("status", UserStatus.ACTIVE)
                                    .set("failedLoginCount", 0)
                                    .set("lockStartedAt", null),
                            User.class
                    );
                }
                user.setStatus(UserStatus.ACTIVE);
                user.setFailedLoginCount(0);
                user.setLockStartedAt(null);
                return;
            }
            throw new AccountStatusException(
                    "ACCOUNT_LOCKED",
                    "Your account is temporarily locked due to multiple failed login attempts. Please try again later."
            );
        }
        throw new AccountStatusException(
                "ACCOUNT_LOCKED",
                "Your account is temporarily locked. Please contact support."
        );
    }

    static void throwForNonActiveStatus(UserStatus status) {
        switch (status) {
            case PENDING_VERIFICATION -> throw new AccountStatusException(
                    "EMAIL_NOT_VERIFIED",
                    "Email verification is required before logging in."
            );
            case SUSPENDED -> throw new AccountStatusException(
                    "ACCOUNT_SUSPENDED",
                    "Your account has been suspended. Please contact support."
            );
            case DEACTIVATED -> throw new AccountStatusException(
                    "ACCOUNT_DEACTIVATED",
                    "Your account has been deactivated."
            );
            default -> throw new AccountStatusException(
                    "ACCOUNT_INACTIVE",
                    "Your account is not active."
            );
        }
    }

    static void resetFailedLoginTrackingIfNeeded(User user, UserRepository userRepository) {
        if (user.getFailedLoginCount() > 0 || user.getLockStartedAt() != null) {
            user.setFailedLoginCount(0);
            user.setLockStartedAt(null);
            userRepository.save(user);
        }
    }

    static void resetFailedLoginTrackingAtomic(User user, MongoTemplate mongoTemplate) {
        if (user.getFailedLoginCount() > 0 || user.getLockStartedAt() != null) {
            if (mongoTemplate != null && user.getId() != null) {
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(user.getId())),
                        new Update()
                                .set("failedLoginCount", 0)
                                .set("lockStartedAt", null),
                        User.class
                );
            }
            user.setFailedLoginCount(0);
            user.setLockStartedAt(null);
        }
    }

    static void recordLastActiveAt(MongoTemplate mongoTemplate, String userId, Logger log) {
        if (mongoTemplate != null && userId != null) {
            try {
                mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(userId)),
                        new Update().set("lastActiveAt", Instant.now()),
                        User.class
                );
            } catch (Exception ex) {
                log.warn("Failed to record lastActiveAt for user {}: {}", userId, ex.getClass().getSimpleName());
            }
        }
    }

    static AuthResponse issueTokens(
            User user,
            TokenService tokenService,
            AuthTokenRepository authTokenRepository
    ) {
        String accessToken = tokenService.generateAccessToken(user.getId(), user.getEmail(), user.getRole());
        String rawRefreshToken = tokenService.generateRefreshToken();
        String refreshTokenHash = tokenService.hashToken(rawRefreshToken);

        Instant now = Instant.now();
        Instant refreshExpiry = now.plusSeconds(tokenService.getRefreshTokenExpirationSeconds());

        AuthToken authToken = new AuthToken(
                user.getId(),
                TokenType.REFRESH,
                refreshTokenHash,
                refreshExpiry,
                now
        );
        authTokenRepository.save(authToken);

        UserSummaryResponse summary = new UserSummaryResponse(
                user.getId(),
                user.getName(),
                user.getEmail(),
                user.getRole(),
                user.getStatus()
        );

        return AuthResponse.of(
                accessToken,
                rawRefreshToken,
                tokenService.getAccessTokenExpirationSeconds(),
                summary,
                user.isMustChangePassword()
        );
    }
}
