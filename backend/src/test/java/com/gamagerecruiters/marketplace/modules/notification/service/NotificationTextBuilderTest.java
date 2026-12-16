package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingAddress;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingNotifier;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationReason;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

class NotificationTextBuilderTest {
    private final NotificationTextBuilder builder = new NotificationTextBuilder();
    private final NotificationDataSanitizer sanitizer = new NotificationDataSanitizer();

    @Test
    void suppliesNonBlankTextForEveryType() {
        for (NotificationType type : NotificationType.values()) {
            NotificationText text = builder.build(type, Map.of());
            assertFalse(text.title().isBlank());
            assertFalse(text.message().isBlank());
        }
    }

    @Test
    void appendsOnlyApprovedOptionalDetails() {
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED,
                Map.of("district", "Kandy", "slotStart", "Monday", "reference", "R1", "reason", "Rain", "other", "hidden"));
        assertTrue(text.message().contains("Kandy"));
        assertFalse(text.message().contains("hidden"));
    }

    @Test
    void bookingConfirmedFormatsDateInColomboAndHidesInternalFieldNames() {
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED,
                Map.of("district", "Kandy", "slotStart", "2026-12-29T03:30:00Z"));

        assertEquals("Your booking is confirmed for Tue, 29 Dec, 9:00 AM (Kandy).", text.message());
        assertFalse(text.message().contains("district"));
        assertFalse(text.message().contains("slotStart"));
        assertFalse(text.message().contains("2026-12-29T03:30:00Z"));
    }

    @Test
    void missingDistrictLeavesReadableDate() {
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED,
                Map.of("slotStart", "2026-12-29T03:30:00Z"));

        assertEquals("Your booking is confirmed for Tue, 29 Dec, 9:00 AM.", text.message());
    }

    @Test
    void missingSlotStartUsesDistrictWithoutInternalFieldName() {
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED,
                Map.of("district", "Kandy"));

        assertEquals("Your booking is confirmed in Kandy.", text.message());
    }

    @Test
    void invalidTimestampIsOmittedAndDoesNotHideDistrict() {
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED,
                Map.of("district", "Kandy", "slotStart", "not-a-timestamp"));

        assertEquals("Your booking is confirmed in Kandy.", text.message());
        assertFalse(text.message().contains("not-a-timestamp"));
    }

    @Test
    void nullAndBlankOptionalBookingFieldsLeaveBaseMessage() {
        Map<String, String> data = new HashMap<>();
        data.put("district", null);
        data.put("slotStart", null);
        data.put("reference", null);
        data.put("reason", null);

        assertEquals("Your booking is confirmed.",
                builder.build(NotificationType.BOOKING_CONFIRMED, data).message());
        assertEquals("Your booking is confirmed.",
                builder.build(NotificationType.BOOKING_CONFIRMED,
                        Map.of("district", " ", "slotStart", " ")).message());
    }

    @Test
    void unrelatedNotificationFormattingRemainsUnchanged() {
        NotificationText text = builder.build(NotificationType.PAYMENT_FAILED, Map.of());

        assertEquals("Your payment failed.", text.message());
    }

    @Test
    void confirmedBookingFormatsTheSameDataForCustomerAndProvider() {
        List<NotificationEvent> events = new ArrayList<>();
        BookingNotifier notifier = new BookingNotifier(events::add);
        Booking booking = new Booking();
        booking.setId("booking-1");
        booking.setCustomerId("customer-1");
        booking.setProviderId("provider-1");
        booking.setStatus(BookingStatus.CONFIRMED);
        booking.setSlotStart(Instant.parse("2026-12-29T03:30:00Z"));
        booking.setAddress(new BookingAddress("private street", null, "Kandy", "Kandy", "20000"));

        notifier.confirmed(booking);

        assertEquals(List.of("customer-1", "provider-1"),
                events.stream().map(NotificationEvent::recipientUserId).toList());
        assertEquals(List.of(
                        "Your booking is confirmed for Tue, 29 Dec, 9:00 AM (Kandy).",
                        "Your booking is confirmed for Tue, 29 Dec, 9:00 AM (Kandy)."),
                events.stream().map(event -> builder.build(event.type(), event.data()).message()).toList());
        assertTrue(events.stream().allMatch(event ->
                "2026-12-29T03:30:00Z".equals(event.data().get("slotStart"))
                        && "Kandy".equals(event.data().get("district"))));
    }

    @Test
    void sanitizedStoredMapCannotPutPhoneOrEmailIntoText() {
        Map<String, String> storedData = sanitizer.sanitize(Map.of(
                "reason", "Call +94 77 123 4567 or person@example.com",
                "district", "Nugegoda"), key -> { });
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED, storedData);

        assertFalse(text.title().contains("123"));
        assertFalse(text.message().contains("123"));
        assertFalse(text.title().contains("@"));
        assertFalse(text.message().contains("@"));
    }

    @Test
    void validReasonCodeAppendsItsFixedPlatformLabel() {
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED,
                Map.of("reason", "PROVIDER_UNAVAILABLE"));

        assertTrue(text.message().contains(NotificationReason.PROVIDER_UNAVAILABLE.label()));
        assertFalse(text.message().contains("PROVIDER_UNAVAILABLE"));
    }

    @Test
    void accountWarningUsesFixedTextAndAppendsValidReasonLabel() {
        NotificationText text = builder.build(NotificationType.ACCOUNT_WARNING,
                Map.of("reason", "POLICY_VIOLATION"));

        assertFalse(text.title().isBlank());
        assertFalse(text.message().isBlank());
        assertTrue(text.message().contains(NotificationReason.POLICY_VIOLATION.label()));
        assertFalse(text.message().contains("POLICY_VIOLATION"));
    }

    @Test
    void warn1Text() {
        NotificationText text = builder.build(NotificationType.CANCELLATION_WARNING, Map.of());

        assertEquals("Cancellation warning", text.title());
        assertEquals("You have cancelled several bookings recently. Repeated cancellations can lead to penalties or limits on your account.", text.message());
    }

    @Test
    void legacyRawReasonNeverAppearsInNotificationText() {
        String legacyReason = "Please visit Blue House on Temple Road in Nugegoda";
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED, Map.of("reason", legacyReason));

        assertFalse(text.title().contains(legacyReason));
        assertFalse(text.message().contains(legacyReason));
    }

    @Test
    void unknownReasonCodeDoesNotAppendStoredValue() {
        String unknownReason = "OTHER near the temple";
        NotificationText text = builder.build(NotificationType.BOOKING_CONFIRMED, Map.of("reason", unknownReason));

        assertFalse(text.message().contains(unknownReason));
    }
}
