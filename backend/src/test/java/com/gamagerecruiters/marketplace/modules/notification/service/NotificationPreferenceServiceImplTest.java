package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationPreference;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationPreferencesResponse;
import com.gamagerecruiters.marketplace.modules.notification.dto.UpdateNotificationPreferencesRequest;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationPreferenceRepository;

@ExtendWith(MockitoExtension.class)
class NotificationPreferenceServiceImplTest {

    private static final String USER_ID = "user-1";

    @Mock
    private NotificationPreferenceRepository repository;

    private NotificationPreferenceServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new NotificationPreferenceServiceImpl(repository);
        loginAs(USER_ID, Role.CUSTOMER);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsDefaultPreferencesWhenUserHasNoSavedDocument() {
        when(repository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        NotificationPreferencesResponse response = service.getMyPreferences();

        assertThat(response.userId()).isEqualTo(USER_ID);
        assertThat(response.preferences().get(NotificationType.PAYMENT_SUCCESSFUL.name())).isTrue();
        assertThat(response.preferences().get(NotificationType.BOOKING_RESPONSE_REMINDER.name())).isTrue();
        assertThat(response.preferences().get(NotificationType.REVIEW_INVITATION.name())).isFalse();
        assertThat(response.preferences().get(NotificationType.NEW_MESSAGE.name())).isFalse();
        assertThat(response.items()).hasSize(NotificationType.values().length);
    }

    @Test
    void updatesOptionalPreferencesForAuthenticatedOwnerOnly() {
        when(repository.findByUserId(USER_ID)).thenReturn(Optional.empty());
        when(repository.save(any(NotificationPreference.class))).thenAnswer(inv -> inv.getArgument(0));

        NotificationPreferencesResponse updated = service.updateMyPreferences(
                new UpdateNotificationPreferencesRequest(Map.of(
                        NotificationType.BOOKING_RESPONSE_REMINDER.name(), false,
                        NotificationType.REVIEW_INVITATION.name(), true
                ))
        );

        assertThat(updated.userId()).isEqualTo(USER_ID);
        assertThat(updated.preferences().get(NotificationType.BOOKING_RESPONSE_REMINDER.name())).isFalse();
        assertThat(updated.preferences().get(NotificationType.REVIEW_INVITATION.name())).isTrue();
        assertThat(updated.updatedAt()).isNotNull();
    }

    @Test
    void disablingMandatoryTypeReturns422AndChangesNothing() {
        Map<String, Boolean> req = new LinkedHashMap<>();
        req.put(NotificationType.BOOKING_RESPONSE_REMINDER.name(), false);
        req.put(NotificationType.PAYMENT_SUCCESSFUL.name(), false);

        assertThatThrownBy(() -> service.updateMyPreferences(new UpdateNotificationPreferencesRequest(req)))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException ex = (ApiException) error;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getErrorCode()).isEqualTo("MANDATORY_NOTIFICATION_TYPE");
                });

        verify(repository, never()).save(any());
    }

    @Test
    void unknownTypeReturns400AndChangesNothing() {
        assertThatThrownBy(() -> service.updateMyPreferences(
                new UpdateNotificationPreferencesRequest(Map.of("NOT_A_REAL_TYPE", false))))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException ex = (ApiException) error;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getErrorCode()).isEqualTo("UNKNOWN_NOTIFICATION_TYPE");
                });

        verify(repository, never()).save(any());
    }

    @Test
    void unauthenticatedCallerGets401() {
        SecurityContextHolder.clearContext();

        assertThatThrownBy(() -> service.getMyPreferences())
                .isInstanceOf(ApiException.class)
                .satisfies(error -> assertThat(((ApiException) error).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void isEmailEnabledUsesDefaultsWhenPreferenceDocumentIsAbsent() {
        when(repository.findByUserId(USER_ID)).thenReturn(Optional.empty());

        assertThat(service.isEmailEnabled(USER_ID, NotificationType.PAYMENT_SUCCESSFUL)).isTrue();
        assertThat(service.isEmailEnabled(USER_ID, NotificationType.BOOKING_RESPONSE_REMINDER)).isTrue();
        assertThat(service.isEmailEnabled(USER_ID, NotificationType.REVIEW_INVITATION)).isFalse();
    }

    @Test
    void isEmailEnabledSuppressesOptionalEmailsWhenLookupFailsWhileKeepingMandatory() {
        when(repository.findByUserId(USER_ID)).thenThrow(new RuntimeException("Mongo timeout"));

        assertThat(service.isEmailEnabled(USER_ID, NotificationType.PAYMENT_SUCCESSFUL)).isTrue();
        assertThat(service.isEmailEnabled(USER_ID, NotificationType.BOOKING_RESPONSE_REMINDER)).isFalse();
        assertThat(service.isEmailEnabled(USER_ID, NotificationType.REVIEW_INVITATION)).isFalse();
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
