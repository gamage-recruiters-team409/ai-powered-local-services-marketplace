package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

/** After commit the notifier starts the saved WP06 hand-over; any failure there is left for the retry job. */
@ExtendWith(MockitoExtension.class)
class BookingNotifierConversationLinkTest {

    @Mock
    private NotificationService notificationService;

    @Mock
    private ObjectProvider<BookingConversationSyncJob> provider;

    @Mock
    private BookingConversationSyncJob sync;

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

    private static Booking booking() {
        Booking b = new Booking();
        b.setId("b-1");
        return b;
    }

    @Test
    @DisplayName("Booking created → syncNow(booking id)")
    void createdSyncs() {
        when(provider.getIfAvailable()).thenReturn(sync);

        notifier.bookingCreated(booking());

        verify(sync).syncNow("b-1");
    }

    @Test
    @DisplayName("Booking completed → syncNow(booking id)")
    void completedSyncs() {
        when(provider.getIfAvailable()).thenReturn(sync);

        notifier.bookingCompleted("b-1");

        verify(sync).syncNow("b-1");
    }

    @Test
    @DisplayName("The sync job cannot even be resolved → only logged (inside the boundary); the booking action is unaffected")
    void resolutionFailureSwallowed() {
        when(provider.getIfAvailable()).thenThrow(new BeanCreationException("messaging down"));

        notifier.bookingCreated(booking());
    }

    @Test
    @DisplayName("syncNow throws → only logged")
    void syncFailureSwallowed() {
        when(provider.getIfAvailable()).thenReturn(sync);
        doThrow(new IllegalStateException("db")).when(sync).syncNow("b-1");

        notifier.bookingCompleted("b-1");
    }

    @Test
    @DisplayName("Inside a transaction nothing runs until the commit")
    void waitsForCommit() {
        TransactionSynchronizationManager.initSynchronization();

        notifier.bookingCompleted("b-1");
        verifyNoInteractions(provider);

        when(provider.getIfAvailable()).thenReturn(sync);
        for (TransactionSynchronization s : TransactionSynchronizationManager.getSynchronizations()) {
            s.afterCommit();
        }
        verify(sync).syncNow("b-1");
    }

    @Test
    @DisplayName("Silent notifier (no messaging) → nothing happens")
    void silentNotifier() {
        BookingNotifier.silent().bookingCreated(booking());
        BookingNotifier.silent().bookingCompleted("b-1");
        verifyNoInteractions(provider);
    }
}
