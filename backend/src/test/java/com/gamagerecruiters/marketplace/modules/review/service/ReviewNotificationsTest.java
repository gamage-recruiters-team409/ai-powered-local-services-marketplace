package com.gamagerecruiters.marketplace.modules.review.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ProviderReply;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.CreateReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.dto.ProviderReplyRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewContentAssessment;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewContentChecker;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;

/** WP08 review notifications (WP10 NotificationService): who gets which type, and only agreed data keys. */
@ExtendWith(MockitoExtension.class)
class ReviewNotificationsTest {

    private static final String BOOKING = "booking-1";
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private ReviewRepository reviewRepository;

    @Mock
    private BookingFacade bookingFacade;

    @Mock
    private CompletionLookup completionLookup;

    @Mock
    private ReviewRatingQuery ratingQuery;

    @Mock
    private ReviewAtomicUpdates reviewUpdates;

    @Mock
    private ReviewContentChecker contentChecker;

    @Mock
    private ReviewRatingStatsService ratingStats;

    @Mock
    private ReviewPeople people;

    private final List<NotificationEvent> sent = new ArrayList<>();
    private ReviewNotifier notifier;
    private ReviewServiceImpl service;

    @BeforeEach
    void setUp() {
        notifier = new ReviewNotifier(sent::add);
        service = new ReviewServiceImpl(reviewRepository, bookingFacade, completionLookup, ratingQuery,
                reviewUpdates, contentChecker, ratingStats, people, notifier, Clock.fixed(NOW, ZoneOffset.UTC));
        // One assess() per review operation (TL F1); the rule-based flags come from the check() stubs of each test
        lenient().when(contentChecker.assess(any()))
                .thenAnswer(inv -> new ReviewContentAssessment(contentChecker.check(inv.getArgument(0)), null));
    }

    private static BookingParticipants completedBooking() {
        BookingParticipants booking = mock(BookingParticipants.class);
        lenient().when(booking.bookingId()).thenReturn(BOOKING);
        lenient().when(booking.listingId()).thenReturn("listing-1");
        lenient().when(booking.customerId()).thenReturn(CUSTOMER);
        lenient().when(booking.providerId()).thenReturn(PROVIDER);
        lenient().when(booking.status()).thenReturn(BookingStatus.COMPLETED);
        return booking;
    }

    private static Review review() {
        Review review = new Review();
        review.setId("rev-1");
        review.setBookingId(BOOKING);
        review.setProviderId(PROVIDER);
        review.setCustomerId(CUSTOMER);
        review.setRating(4);
        review.setComment("Careful work, but call 0771234567");
        review.setStatus(ReviewStatus.PUBLISHED);
        review.setCreatedAt(NOW.minus(Duration.ofHours(1)));
        return review;
    }

    private void stubCreate() {
        doReturn(completedBooking()).when(bookingFacade).getBookingParticipants(BOOKING);
        when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW.minus(Duration.ofDays(1))));
        when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
        when(reviewRepository.save(any(Review.class))).thenAnswer(inv -> {
            Review saved = inv.getArgument(0);
            saved.setId("rev-1");
            return saved;
        });
    }

    @Test
    @DisplayName("A review published on posting -> the provider gets REVIEW_RECEIVED")
    void publishedReviewNotifiesProvider() {
        stubCreate();

        service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, "Great job"));

        assertEquals(1, sent.size());
        assertEquals(NotificationType.REVIEW_RECEIVED, sent.get(0).type());
        assertEquals(PROVIDER, sent.get(0).recipientUserId());
        assertEquals(BOOKING, sent.get(0).bookingId());
        assertTrue(sent.get(0).data().isEmpty());
    }

    @Test
    @DisplayName("A review held by the checks -> no notification yet (sent as REVIEW_PUBLISHED when a moderator publishes it)")
    void heldReviewSendsNothing() {
        stubCreate();
        when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));

        service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, "Call me on 0771234567"));

        assertTrue(sent.isEmpty());
    }

    @Test
    @DisplayName("Provider replies -> the review author gets REVIEW_REPLY_POSTED")
    void replyNotifiesAuthor() {
        when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review()));
        Review replied = review();
        ProviderReply reply = new ProviderReply();
        reply.setText("Thank you!");
        reply.setRepliedAt(NOW);
        replied.setProviderReply(reply);
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                .thenReturn(Optional.of(replied));
        when(reviewUpdates.claimReplyNotification("rev-1", NOW)).thenReturn(Optional.of(replied));

        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thank you!"));

        assertEquals(1, sent.size());
        assertEquals(NotificationType.REVIEW_REPLY_POSTED, sent.get(0).type());
        assertEquals(CUSTOMER, sent.get(0).recipientUserId());
    }

    @Test
    @DisplayName("DEF-001: editing a reply the customer already saw is not announced again")
    void editedPublicReplyNotAnnouncedAgain() {
        Review review = review();
        ProviderReply first = new ProviderReply();
        first.setText("Thank you!");
        first.setRepliedAt(NOW.minus(Duration.ofMinutes(30)));
        review.setProviderReply(first);
        when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                .thenAnswer(inv -> {
                    Review replied = review();
                    replied.setProviderReply(inv.getArgument(2));
                    return Optional.of(replied);
                });

        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thank you, see you again!"));

        assertTrue(sent.isEmpty());
    }

    @Test
    @DisplayName("DEF-001: a held reply edited into a clean one is announced once (the customer never saw the first)")
    void editedHeldReplyAnnouncedOnce() {
        Review review = review();
        ProviderReply held = new ProviderReply();
        held.setText("Call me on 0771234567");
        held.setRepliedAt(NOW.minus(Duration.ofMinutes(30)));
        held.setAwaitingModeration(true);
        review.setProviderReply(held);
        when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                .thenAnswer(inv -> {
                    Review replied = review();
                    replied.setProviderReply(inv.getArgument(2));
                    return Optional.of(replied);
                });

        when(reviewUpdates.claimReplyNotification("rev-1", NOW)).thenReturn(Optional.of(review()));

        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thank you!"));

        assertEquals(1, sent.size());
        assertEquals(NotificationType.REVIEW_REPLY_POSTED, sent.get(0).type());
    }

    @Test
    @DisplayName("TL F1: public -> held -> public by edits: the customer is notified only once (record kept, no new claim)")
    void publicHeldPublicNotAnnouncedAgain() {
        Instant notifiedAt = NOW.minus(Duration.ofHours(2));
        // 1) the reply is public and the customer was already notified
        Review stored = review();
        ProviderReply first = new ProviderReply();
        first.setText("Thank you!");
        first.setRepliedAt(notifiedAt);
        first.setCustomerNotifiedAt(notifiedAt);
        stored.setProviderReply(first);
        when(reviewRepository.findById("rev-1")).thenAnswer(inv -> Optional.of(copyOf(stored)));
        when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));
        org.mockito.ArgumentCaptor<Instant> expected = org.mockito.ArgumentCaptor.forClass(Instant.class);
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), expected.capture(),
                eq(NOW))).thenAnswer(inv -> {
                    stored.setProviderReply(inv.getArgument(2));
                    return Optional.of(copyOf(stored));
                });

        // 2) edited into flagged content -> held; 3) edited into clean content -> public again
        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Call me on 0771234567"));
        assertTrue(stored.getProviderReply().isAwaitingModeration());
        assertEquals(notifiedAt, stored.getProviderReply().getCustomerNotifiedAt());
        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thank you, see you again!"));

        assertTrue(sent.isEmpty());
        assertEquals(notifiedAt, stored.getProviderReply().getCustomerNotifiedAt());
        // Both writes were guarded by the notification record they read
        assertEquals(List.of(notifiedAt, notifiedAt), expected.getAllValues());
        org.mockito.Mockito.verify(reviewUpdates, org.mockito.Mockito.never()).claimReplyNotification(any(), any());
    }

    @Test
    @DisplayName("TL F1: when another request already recorded the notification (claim lost), nothing is sent")
    void lostClaimSendsNothing() {
        when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review()));
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                .thenAnswer(inv -> {
                    Review replied = review();
                    replied.setProviderReply(inv.getArgument(2));
                    return Optional.of(replied);
                });
        when(reviewUpdates.claimReplyNotification("rev-1", NOW)).thenReturn(Optional.empty());

        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thank you!"));

        assertTrue(sent.isEmpty());
    }

    @Test
    @DisplayName("TL F1 gap: an edit of a new reply whose first request has not claimed yet sends the one notification")
    void editBeforeFirstClaimStillNotifiesOnce() {
        Review stored = review();
        ProviderReply first = new ProviderReply();
        first.setText("Thank you!");
        first.setRepliedAt(NOW.minus(Duration.ofSeconds(1)));
        first.setNotificationTracked(true); // public, tracked, customerNotifiedAt not set yet
        stored.setProviderReply(first);
        when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(stored));
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                .thenAnswer(inv -> {
                    Review replied = review();
                    replied.setProviderReply(inv.getArgument(2));
                    return Optional.of(replied);
                });
        when(reviewUpdates.claimReplyNotification("rev-1", NOW)).thenReturn(Optional.of(review()));

        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thank you, see you again!"));

        assertEquals(1, sent.size());
        assertEquals(NotificationType.REVIEW_REPLY_POSTED, sent.get(0).type());
    }

    private static Review copyOf(Review source) {
        Review copy = review();
        copy.setProviderReply(source.getProviderReply());
        return copy;
    }

    @Test
    @DisplayName("A reply held by the automatic checks is not announced to the customer (only after approval)")
    void heldReplyNotAnnounced() {
        when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review()));
        when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));
        when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                .thenAnswer(inv -> {
                    Review replied = review();
                    replied.setProviderReply(inv.getArgument(2));
                    return Optional.of(replied);
                });

        service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Call me on 0771234567"));

        assertTrue(sent.isEmpty());
    }

    @Test
    @DisplayName("Moderation results go to the author and the provider; REVIEW_REMOVED carries reason=POLICY_VIOLATION; never the text")
    void moderationNotifications() {
        notifier.published(review());
        notifier.removed(review());
        notifier.restored(review());

        assertEquals(6, sent.size());
        assertEquals(List.of(NotificationType.REVIEW_PUBLISHED, NotificationType.REVIEW_PUBLISHED,
                        NotificationType.REVIEW_REMOVED, NotificationType.REVIEW_REMOVED,
                        NotificationType.REVIEW_RESTORED, NotificationType.REVIEW_RESTORED),
                sent.stream().map(NotificationEvent::type).toList());
        assertEquals(List.of(CUSTOMER, PROVIDER, CUSTOMER, PROVIDER, CUSTOMER, PROVIDER),
                sent.stream().map(NotificationEvent::recipientUserId).toList());
        assertEquals(Map.of("reason", "POLICY_VIOLATION"), sent.get(2).data());
        assertTrue(sent.get(0).data().isEmpty());
        assertTrue(sent.stream().allMatch(e -> !e.data().containsValue(review().getComment())));
    }

    @Test
    @DisplayName("A failing NotificationService never fails the review action")
    void failingNotificationDoesNotFailAction() {
        ReviewNotifier failing = new ReviewNotifier(event -> {
            throw new IllegalStateException("notification store down");
        });
        ReviewServiceImpl withFailing = new ReviewServiceImpl(reviewRepository, bookingFacade, completionLookup,
                ratingQuery, reviewUpdates, contentChecker, ratingStats, people, failing, Clock.fixed(NOW, ZoneOffset.UTC));
        stubCreate();

        assertEquals(ReviewStatus.PUBLISHED,
                withFailing.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, "Great job")).status());
    }
}
