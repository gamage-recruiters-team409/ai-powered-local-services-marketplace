package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.messaging.service.BookingConversationLinkService;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

/** WP06 messaging links: booking created → chat linked; completed → retention starts. Best effort, after commit. */
@ExtendWith(MockitoExtension.class)
class BookingNotifierConversationLinkTest {

    private static final Instant DONE = Instant.parse("2026-12-07T06:00:00Z");

    @Mock
    private NotificationService notificationService;

    @Mock
    private ObjectProvider<BookingConversationLinkService> provider;

    @Mock
    private BookingConversationLinkService links;

    private BookingNotifier notifier;

    @BeforeEach
    void setUp() {
        notifier = new BookingNotifier(notificationService, provider);
    }

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private static Booking booking(String seriesId) {
        Booking b = new Booking();
        b.setId("b-1");
        b.setSeriesId(seriesId);
        b.setListingId("lst-1");
        b.setCustomerId("cust-1");
        b.setProviderId("prov-1");
        b.setStatus(BookingStatus.PENDING_PROVIDER);
        return b;
    }

    @Test
    @DisplayName("Single booking created → linkBookingToConversation(booking, no series, listing, customer, provider)")
    void singleBookingLinked() {
        when(provider.getIfAvailable()).thenReturn(links);

        notifier.bookingCreated(booking(null));

        verify(links).linkBookingToConversation("b-1", null, "lst-1", "cust-1", "prov-1");
    }

    @Test
    @DisplayName("Series created → first visit linked with the series id")
    void seriesLinked() {
        when(provider.getIfAvailable()).thenReturn(links);

        notifier.bookingCreated(booking("s-1"));

        verify(links).linkBookingToConversation("b-1", "s-1", "lst-1", "cust-1", "prov-1");
    }

    @Test
    @DisplayName("Completed → recordBookingCompleted with the completion time")
    void completionRecorded() {
        when(provider.getIfAvailable()).thenReturn(links);

        notifier.bookingCompleted("b-1", DONE);

        verify(links).recordBookingCompleted("b-1", DONE);
    }

    @Test
    @DisplayName("Messaging failure is only logged; the booking action is not affected")
    void failureIsSwallowed() {
        when(provider.getIfAvailable()).thenReturn(links);
        doThrow(new IllegalStateException("down")).when(links)
                .linkBookingToConversation(any(), any(), any(), any(), any());

        notifier.bookingCreated(booking(null));
    }

    @Test
    @DisplayName("Inside a transaction nothing is called until the commit")
    void waitsForCommit() {
        when(provider.getIfAvailable()).thenReturn(links);
        TransactionSynchronizationManager.initSynchronization();

        notifier.bookingCompleted("b-1", DONE);
        verifyNoInteractions(links);

        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(links).recordBookingCompleted("b-1", DONE);
    }

    @Test
    @DisplayName("No messaging module (silent notifier) → nothing happens")
    void silentNotifier() {
        BookingNotifier.silent().bookingCreated(booking(null));
        BookingNotifier.silent().bookingCompleted("b-1", DONE);
        verifyNoInteractions(provider);
    }
}
