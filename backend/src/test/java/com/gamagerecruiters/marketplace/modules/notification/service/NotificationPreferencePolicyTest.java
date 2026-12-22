package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

class NotificationPreferencePolicyTest {

    @Test
    void everyNotificationTypeHasDescriptorAndMandatoryOrOptionalClassification() {
        for (NotificationType type : NotificationType.values()) {
            NotificationPreferencePolicy.TypeDescriptor descriptor = NotificationPreferencePolicy.describe(type);
            assertThat(descriptor).isNotNull();
            assertThat(descriptor.type()).isEqualTo(type);
            assertThat(descriptor.label()).isNotBlank();
            assertThat(descriptor.description()).isNotBlank();
            assertThat(descriptor.category()).isNotBlank();
            if (descriptor.mandatory()) {
                assertThat(descriptor.defaultEnabled()).isTrue();
            }
        }
    }

    @Test
    void paymentDisputeSecurityAndEmailPolicyRequiredTypesAreMandatory() {
        Set<NotificationType> required = EnumSet.of(
                NotificationType.PAYMENT_SUCCESSFUL,
                NotificationType.PAYMENT_FAILED,
                NotificationType.REFUND_PROCESSED,
                NotificationType.PAYOUT_PAID,
                NotificationType.PAYOUT_FAILED,
                NotificationType.PAYOUT_ON_HOLD,
                NotificationType.DISPUTE_OPENED,
                NotificationType.DISPUTE_OUTCOME,
                NotificationType.VERIFICATION_APPROVED,
                NotificationType.VERIFICATION_REJECTED,
                NotificationType.VERIFICATION_RESUBMISSION_REQUESTED,
                NotificationType.VERIFICATION_EXPIRED
        );
        for (NotificationType type : NotificationType.values()) {
            if (NotificationEmailPolicy.allows(type) || required.contains(type)) {
                assertThat(NotificationPreferencePolicy.isMandatory(type)).isTrue();
                assertThat(NotificationPreferencePolicy.defaultEmailEnabled(type)).isTrue();
            }
        }
    }

    @Test
    void marketingAndHighNoiseOptionalTypesDefaultOffWhileOtherOptionalDefaultOn() {
        assertThat(NotificationPreferencePolicy.isMandatory(NotificationType.REVIEW_INVITATION)).isFalse();
        assertThat(NotificationPreferencePolicy.defaultEmailEnabled(NotificationType.REVIEW_INVITATION)).isFalse();

        assertThat(NotificationPreferencePolicy.isMandatory(NotificationType.NEW_MESSAGE)).isFalse();
        assertThat(NotificationPreferencePolicy.defaultEmailEnabled(NotificationType.NEW_MESSAGE)).isFalse();

        assertThat(NotificationPreferencePolicy.isMandatory(NotificationType.BOOKING_RESPONSE_REMINDER)).isFalse();
        assertThat(NotificationPreferencePolicy.defaultEmailEnabled(NotificationType.BOOKING_RESPONSE_REMINDER)).isTrue();
    }
}
