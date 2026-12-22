package com.gamagerecruiters.marketplace.modules.completion.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.domain.CompletionConfirmationType;
import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.dto.MarkCompletedRequest;
import com.gamagerecruiters.marketplace.modules.completion.dto.RaiseIssueRequest;
import com.gamagerecruiters.marketplace.modules.completion.dto.ReportNoShowRequest;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeCategory;
import com.gamagerecruiters.marketplace.modules.dispute.service.DisputeService;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;

/**
 * WP08 completion notifications (WP10 NotificationService) and the agreed dispute rule with WP09:
 * OPENED / PENDING / ALREADY_EXISTS -> WP08 sends nothing; NOT_OPENED -> WP08 sends ISSUE_RAISED / NO_SHOW_REPORTED.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CompletionNotificationsTest {

    private static final String BOOKING = "booking-1";
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";
    private static final Instant NOW = Instant.parse("2026-12-01T08:00:00Z");
    private static final Instant SLOT_START = NOW.minus(Duration.ofHours(3));

    @Mock
    private ServiceCompletionRepository repository;

    @Mock
    private BookingFacade bookingFacade;

    @Mock
    private CompletionAtomicUpdates atomicUpdates;

    private final List<NotificationEvent> sent = new ArrayList<>();
    private DisputeOpening nextOpening = DisputeOpening.opened("dsp-1");
    private ServiceCompletionServiceImpl service;

    @BeforeEach
    void setUp() {
        CompletionDisputes disputes = (bookingId, actorId, role, category, description) -> nextOpening;
        CompletionNotifier notifier = new CompletionNotifier(sent::add);
        service = new ServiceCompletionServiceImpl(repository, bookingFacade, atomicUpdates,
                CompletionTransactions.direct(), disputes, notifier, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static BookingParticipants booking(BookingStatus status) {
        return new BookingParticipants(BOOKING, null, "listing-1", CUSTOMER, PROVIDER, status, SLOT_START,
                SLOT_START.plus(Duration.ofHours(2)));
    }

    private static ServiceCompletion completion() {
        ServiceCompletion completion = new ServiceCompletion();
        completion.setId("comp-1");
        completion.setBookingId(BOOKING);
        completion.setCustomerId(CUSTOMER);
        completion.setProviderId(PROVIDER);
        completion.setStartedAt(NOW.minus(Duration.ofHours(2)));
        return completion;
    }

    private static ServiceCompletion marked(Instant at) {
        ServiceCompletion completion = completion();
        completion.setMarkedCompletedAt(at);
        return completion;
    }

    private NotificationEvent only() {
        assertEquals(1, sent.size(), "exactly one notification: " + sent);
        return sent.get(0);
    }

    private void stubRaiseIssue() {
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.COMPLETION_PENDING));
        when(repository.findByBookingId(BOOKING)).thenReturn(Optional.of(marked(NOW.minusSeconds(600))));
        ServiceCompletion raised = marked(NOW.minusSeconds(600));
        raised.setIssueRaisedAt(NOW);
        when(atomicUpdates.raiseIssue(BOOKING, NOW, NOW.minus(Duration.ofHours(48)))).thenReturn(Optional.of(raised));
        when(atomicUpdates.recordDisputeId(anyString(), anyString(), any())).thenReturn(Optional.of(raised));
    }

    private void stubNoShow() {
        BookingParticipants confirmed = new BookingParticipants(BOOKING, null, "listing-1", CUSTOMER, PROVIDER,
                BookingStatus.CONFIRMED, NOW.minus(Duration.ofHours(3)), NOW.minus(Duration.ofHours(1)));
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(confirmed);
        when(repository.existsByBookingId(BOOKING)).thenReturn(false);
        when(bookingFacade.markDisputed(eq(BOOKING), anyString(), anyString())).thenReturn(booking(BookingStatus.DISPUTED));
    }

    @Test
    @DisplayName("Mark completed -> the customer gets SERVICE_COMPLETED_AWAITING_CONFIRMATION with only agreed data keys")
    void markCompletedNotifiesCustomer() {
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.IN_PROGRESS));
        when(repository.findByBookingId(BOOKING)).thenReturn(Optional.of(completion()));
        when(atomicUpdates.markCompleted(eq(BOOKING), any(), any(), eq(NOW))).thenReturn(Optional.of(marked(NOW)));

        service.markCompleted(BOOKING, PROVIDER, new MarkCompletedRequest("Done", List.of()));

        NotificationEvent event = only();
        assertEquals(NotificationType.SERVICE_COMPLETED_AWAITING_CONFIRMATION, event.type());
        assertEquals(CUSTOMER, event.recipientUserId());
        assertEquals(BOOKING, event.bookingId());
        assertEquals("COMPLETION_PENDING", event.data().get("bookingStatus"));
        assertEquals(SLOT_START.toString(), event.data().get("slotStart"));
        assertTrue(List.of("bookingStatus", "slotStart").containsAll(event.data().keySet()));
    }

    @Test
    @DisplayName("Customer confirms -> the provider gets COMPLETION_CONFIRMED")
    void confirmNotifiesProvider() {
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.COMPLETION_PENDING));
        when(repository.findByBookingId(BOOKING)).thenReturn(Optional.of(marked(NOW.minusSeconds(600))));
        ServiceCompletion confirmed = marked(NOW.minusSeconds(600));
        confirmed.setConfirmedAt(NOW);
        when(atomicUpdates.confirm(BOOKING, CompletionConfirmationType.CUSTOMER, NOW, null)).thenReturn(Optional.of(confirmed));

        service.confirmCompletion(BOOKING, CUSTOMER);

        NotificationEvent event = only();
        assertEquals(NotificationType.COMPLETION_CONFIRMED, event.type());
        assertEquals(PROVIDER, event.recipientUserId());
        assertEquals("COMPLETED", event.data().get("bookingStatus"));
    }

    @Test
    @DisplayName("48-hour auto-confirm -> the provider gets COMPLETION_CONFIRMED")
    void autoConfirmNotifiesProvider() {
        ServiceCompletion due = marked(NOW.minus(Duration.ofHours(49)));
        when(repository.findByBookingId(BOOKING)).thenReturn(Optional.of(due));
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.COMPLETION_PENDING));
        when(atomicUpdates.confirm(eq(BOOKING), eq(CompletionConfirmationType.AUTO), eq(NOW), any()))
                .thenReturn(Optional.of(due));

        assertTrue(service.autoConfirm(BOOKING));

        NotificationEvent event = only();
        assertEquals(NotificationType.COMPLETION_CONFIRMED, event.type());
        assertEquals(PROVIDER, event.recipientUserId());
    }

    @ParameterizedTest
    @EnumSource(value = DisputeOpening.Outcome.class, names = {"OPENED", "PENDING", "ALREADY_EXISTS"})
    @DisplayName("Raise issue with a dispute case (opened / pending / already exists) -> WP08 sends nothing")
    void raiseIssueWithCaseSendsNothing(DisputeOpening.Outcome outcome) {
        nextOpening = new DisputeOpening(outcome, outcome == DisputeOpening.Outcome.OPENED ? "dsp-1" : null);
        stubRaiseIssue();

        service.raiseIssue(BOOKING, CUSTOMER, new RaiseIssueRequest("The balcony was not cleaned"));

        assertTrue(sent.isEmpty(), "no WP08 notification: " + sent);
    }

    @Test
    @DisplayName("Raise issue and no case could be opened -> the provider gets ISSUE_RAISED")
    void raiseIssueWithoutCaseNotifiesProvider() {
        nextOpening = DisputeOpening.notOpened();
        stubRaiseIssue();

        service.raiseIssue(BOOKING, CUSTOMER, new RaiseIssueRequest("The balcony was not cleaned"));

        NotificationEvent event = only();
        assertEquals(NotificationType.ISSUE_RAISED, event.type());
        assertEquals(PROVIDER, event.recipientUserId());
        assertEquals("DISPUTED", event.data().get("bookingStatus"));
    }

    @Test
    @DisplayName("No-show by the customer's report and no case -> the provider gets NO_SHOW_REPORTED")
    void customerNoShowReportNotifiesProvider() {
        nextOpening = DisputeOpening.notOpened();
        stubNoShow();

        service.reportNoShow(BOOKING, CUSTOMER, new ReportNoShowRequest(null));

        NotificationEvent event = only();
        assertEquals(NotificationType.NO_SHOW_REPORTED, event.type());
        assertEquals(PROVIDER, event.recipientUserId());
    }

    @Test
    @DisplayName("No-show by the provider's report and no case -> the customer gets NO_SHOW_REPORTED")
    void providerNoShowReportNotifiesCustomer() {
        nextOpening = DisputeOpening.notOpened();
        stubNoShow();

        service.reportNoShow(BOOKING, PROVIDER, new ReportNoShowRequest("Nobody at home"));

        assertEquals(CUSTOMER, only().recipientUserId());
    }

    @Test
    @DisplayName("No-show with an opened dispute case -> WP08 sends nothing (WP09 sends DISPUTE_OPENED)")
    void noShowWithCaseSendsNothing() {
        nextOpening = DisputeOpening.opened("dsp-2");
        stubNoShow();

        service.reportNoShow(BOOKING, CUSTOMER, new ReportNoShowRequest(null));

        assertTrue(sent.isEmpty());
    }

    @Test
    @DisplayName("A failing NotificationService never fails the completion action")
    void failingNotificationDoesNotFailAction() {
        CompletionNotifier failing = new CompletionNotifier(event -> {
            throw new IllegalStateException("notification store down");
        });
        ServiceCompletionServiceImpl withFailing = new ServiceCompletionServiceImpl(repository, bookingFacade,
                atomicUpdates, CompletionTransactions.direct(), CompletionDisputes.none(), failing,
                Clock.fixed(NOW, ZoneOffset.UTC));
        when(bookingFacade.getBookingParticipants(BOOKING)).thenReturn(booking(BookingStatus.IN_PROGRESS));
        when(repository.findByBookingId(BOOKING)).thenReturn(Optional.of(completion()));
        when(atomicUpdates.markCompleted(eq(BOOKING), any(), any(), eq(NOW))).thenReturn(Optional.of(marked(NOW)));

        assertEquals(BOOKING, withFailing.markCompleted(BOOKING, PROVIDER, new MarkCompletedRequest("Done", List.of())).bookingId());
    }

    @Test
    @DisplayName("WP09 adapter maps 503 DISPUTE_SYNC_PENDING -> PENDING and 409 DISPUTE_ALREADY_EXISTS -> ALREADY_EXISTS")
    void wp09ErrorMapping() {
        DisputeService syncPending = mock(DisputeService.class);
        when(syncPending.raiseDispute(any(), any(), any()))
                .thenThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "DISPUTE_SYNC_PENDING", "Try again"));
        DisputeService exists = mock(DisputeService.class);
        when(exists.raiseDispute(any(), any(), any()))
                .thenThrow(new ResourceConflictException("DISPUTE_ALREADY_EXISTS", "Already open"));

        assertEquals(DisputeOpening.pending(), new Wp09CompletionDisputes(syncPending)
                .openDispute(BOOKING, CUSTOMER, Role.CUSTOMER, DisputeCategory.OTHER, "Problem"));
        assertEquals(DisputeOpening.alreadyExists(), new Wp09CompletionDisputes(exists)
                .openDispute(BOOKING, CUSTOMER, Role.CUSTOMER, DisputeCategory.OTHER, "Problem"));
    }
}
