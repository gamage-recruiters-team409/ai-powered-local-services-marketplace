package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.common.exception.AccountStatusException;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.mongodb.client.result.UpdateResult;

class AuthAccountSupportTest {

    private UserRepository userRepository;
    private MongoTemplate mongoTemplate;

    @BeforeEach
    void setUp() {
        userRepository = mock(UserRepository.class);
        mongoTemplate = mock(MongoTemplate.class);
    }

    @Test
    void expiredLockUpdateMatchesZero_rereadSuspended_throwsStatusError() {
        Instant expiredLock = Instant.now().minus(30, ChronoUnit.MINUTES);
        User user = lockedUser("u-1", expiredLock, 5);
        User suspended = new User();
        suspended.setId("u-1");
        suspended.setStatus(UserStatus.SUSPENDED);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));
        when(userRepository.findById("u-1")).thenReturn(Optional.of(suspended));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, 15)
        );
        assertEquals("ACCOUNT_SUSPENDED", ex.getErrorCode());
        assertEquals(UserStatus.SUSPENDED, user.getStatus());
    }

    @Test
    void expiredLockUpdateMatchesZero_rereadDeactivated_throwsStatusError() {
        Instant expiredLock = Instant.now().minus(30, ChronoUnit.MINUTES);
        User user = lockedUser("u-2", expiredLock, 5);
        User deactivated = new User();
        deactivated.setId("u-2");
        deactivated.setStatus(UserStatus.DEACTIVATED);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));
        when(userRepository.findById("u-2")).thenReturn(Optional.of(deactivated));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, 15)
        );
        assertEquals("ACCOUNT_DEACTIVATED", ex.getErrorCode());
        assertEquals(UserStatus.DEACTIVATED, user.getStatus());
    }

    @Test
    void expiredLockUpdateMatchesZero_rereadNewerUnexpiredLock_throwsLockedError() {
        Instant expiredLock = Instant.now().minus(30, ChronoUnit.MINUTES);
        Instant newerLock = Instant.now().minus(2, ChronoUnit.MINUTES);
        User user = lockedUser("u-3", expiredLock, 5);
        User newer = lockedUser("u-3", newerLock, 5);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));
        when(userRepository.findById("u-3")).thenReturn(Optional.of(newer));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, 15)
        );
        assertEquals("ACCOUNT_LOCKED", ex.getErrorCode());
        assertEquals(newerLock, user.getLockStartedAt());
    }

    @Test
    void pendingVerificationUserNotLocked_returnsWithoutChangingStatus() {
        User user = new User();
        user.setId("u-pending");
        user.setStatus(UserStatus.PENDING_VERIFICATION);
        user.setFailedLoginCount(2);

        AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, 15);

        assertEquals(UserStatus.PENDING_VERIFICATION, user.getStatus());
        assertEquals(2, user.getFailedLoginCount());
        assertNull(user.getLockStartedAt());
    }

    @Test
    void expiredLockUpdateMatchesZero_rereadPendingVerification_refreshesAndReturns() {
        Instant expiredLock = Instant.now().minus(30, ChronoUnit.MINUTES);
        User user = lockedUser("u-pending-reread", expiredLock, 5);
        User pending = new User();
        pending.setId("u-pending-reread");
        pending.setStatus(UserStatus.PENDING_VERIFICATION);
        pending.setFailedLoginCount(3);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));
        when(userRepository.findById("u-pending-reread")).thenReturn(Optional.of(pending));

        AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, 15);

        assertEquals(UserStatus.PENDING_VERIFICATION, user.getStatus());
        assertEquals(3, user.getFailedLoginCount());
        assertNull(user.getLockStartedAt());
    }

    @Test
    void conditionalUpdateCriteriaIncludeObservedLockTimestampAndResetIncludesStatusActive() {
        Instant expiredLock = Instant.now().minus(30, ChronoUnit.MINUTES);
        User locked = lockedUser("u-4", expiredLock, 5);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(1L, 1L, null));

        AuthAccountSupport.checkLockAndAutoUnlockAtomic(locked, userRepository, mongoTemplate, 15);

        ArgumentCaptor<Query> unlockQueryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).updateFirst(unlockQueryCaptor.capture(), any(), eq(User.class));
        assertTrue(unlockQueryCaptor.getValue().getQueryObject().containsKey("lockStartedAt"));
        assertEquals(UserStatus.ACTIVE, locked.getStatus());

        User activeWithCount = new User();
        activeWithCount.setId("u-5");
        activeWithCount.setStatus(UserStatus.ACTIVE);
        activeWithCount.setFailedLoginCount(3);

        AuthAccountSupport.resetFailedLoginTrackingAtomic(activeWithCount, userRepository, mongoTemplate);

        ArgumentCaptor<Query> resetQueryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, org.mockito.Mockito.times(2)).updateFirst(resetQueryCaptor.capture(), any(), eq(User.class));
        assertEquals("ACTIVE", String.valueOf(resetQueryCaptor.getValue().getQueryObject().get("status")));
        assertEquals(0, activeWithCount.getFailedLoginCount());
    }

    @Test
    void resetUpdateMatchesZero_rereadLocked_throwsLockedError() {
        User user = new User();
        user.setId("u-6");
        user.setStatus(UserStatus.ACTIVE);
        user.setFailedLoginCount(2);

        User locked = lockedUser("u-6", Instant.now(), 5);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));
        when(userRepository.findById("u-6")).thenReturn(Optional.of(locked));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> AuthAccountSupport.resetFailedLoginTrackingAtomic(user, userRepository, mongoTemplate)
        );
        assertEquals("ACCOUNT_LOCKED", ex.getErrorCode());
    }

    @Test
    void resetUpdateMatchesZero_rereadSuspended_throwsStatusError() {
        User user = new User();
        user.setId("u-7");
        user.setStatus(UserStatus.ACTIVE);
        user.setFailedLoginCount(2);

        User suspended = new User();
        suspended.setId("u-7");
        suspended.setStatus(UserStatus.SUSPENDED);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));
        when(userRepository.findById("u-7")).thenReturn(Optional.of(suspended));

        AccountStatusException ex = assertThrows(
                AccountStatusException.class,
                () -> AuthAccountSupport.resetFailedLoginTrackingAtomic(user, userRepository, mongoTemplate)
        );
        assertEquals("ACCOUNT_SUSPENDED", ex.getErrorCode());
    }

    @Test
    void uncontendedUnlockAndReset_succeedAndUpdateInMemoryUser() {
        Instant expiredLock = Instant.now().minus(30, ChronoUnit.MINUTES);
        User user = lockedUser("u-8", expiredLock, 4);

        when(mongoTemplate.updateFirst(any(), any(), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(1L, 1L, null));

        AuthAccountSupport.checkLockAndAutoUnlockAtomic(user, userRepository, mongoTemplate, 15);
        assertEquals(UserStatus.ACTIVE, user.getStatus());
        assertEquals(0, user.getFailedLoginCount());
        assertNull(user.getLockStartedAt());
    }

    private static User lockedUser(String id, Instant lockStartedAt, int failedCount) {
        User u = new User();
        u.setId(id);
        u.setStatus(UserStatus.LOCKED);
        u.setLockStartedAt(lockStartedAt);
        u.setFailedLoginCount(failedCount);
        return u;
    }
}
