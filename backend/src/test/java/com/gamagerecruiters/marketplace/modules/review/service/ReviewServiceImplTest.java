package com.gamagerecruiters.marketplace.modules.review.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationAction;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationEntry;
import com.gamagerecruiters.marketplace.modules.review.domain.ModerationFlag;
import com.gamagerecruiters.marketplace.modules.review.domain.ProviderReply;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.domain.ReviewStatus;
import com.gamagerecruiters.marketplace.modules.review.dto.CreateReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewAiScore;
import com.gamagerecruiters.marketplace.modules.review.dto.ProviderReplyRequest;
import com.gamagerecruiters.marketplace.modules.review.mapper.ReviewMapper;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewableBookingResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewPageResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.ReviewResponse;
import com.gamagerecruiters.marketplace.modules.review.dto.UpdateReviewRequest;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewContentAssessment;
import com.gamagerecruiters.marketplace.modules.review.moderation.ReviewContentChecker;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;

@ExtendWith(MockitoExtension.class)
class ReviewServiceImplTest {

    private static final String BOOKING = "booking-1";
    private static final String CUSTOMER = "cust-1";
    private static final String PROVIDER = "prov-1";
    private static final Instant NOW = Instant.parse("2026-11-11T10:00:00Z");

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

    // Default mock answers: check() -> no flags, namesOf() -> no names, recompute() -> nothing
    @Mock
    private ReviewContentChecker contentChecker;

    @Mock
    private ReviewRatingStatsService ratingStats;

    @Mock
    private ReviewPeople people;

    private ReviewServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ReviewServiceImpl(reviewRepository, bookingFacade, completionLookup, ratingQuery,
                reviewUpdates, contentChecker, ratingStats, people, Clock.fixed(NOW, ZoneOffset.UTC));
        // One assess() per review operation (TL F1); the rule-based flags come from the check() stubs of each test
        lenient().when(contentChecker.assess(any()))
                .thenAnswer(inv -> new ReviewContentAssessment(contentChecker.check(inv.getArgument(0)), null));
    }

    /**
     * Booking data as returned by BookingFacade. Built as a mock instead of calling the record
     * constructor, so these tests compile both before and after WP05 PR #16 adds slotStart/slotEnd.
     * Use it with doReturn(...).when(...): it stubs its own mock, which must finish before the
     * BookingFacade stub starts.
     */
    private static BookingParticipants booking(BookingStatus status) {
        BookingParticipants booking = mock(BookingParticipants.class);
        lenient().when(booking.bookingId()).thenReturn(BOOKING);
        lenient().when(booking.listingId()).thenReturn("listing-1");
        lenient().when(booking.customerId()).thenReturn(CUSTOMER);
        lenient().when(booking.providerId()).thenReturn(PROVIDER);
        lenient().when(booking.status()).thenReturn(status);
        return booking;
    }

    /** Stands in for the atomic MongoDB edit: returns the review as it would be stored after the edit. */
    private static Optional<Review> editedReview(Instant createdAt, int rating, String comment) {
        Review edited = review(createdAt);
        edited.setRating(rating);
        edited.setComment(comment);
        edited.setEdited(true);
        edited.setEditedAt(NOW);
        edited.setUpdatedAt(NOW);
        return Optional.of(edited);
    }

    private static Review review(Instant createdAt) {
        Review review = new Review();
        review.setId("rev-1");
        review.setBookingId(BOOKING);
        review.setListingId("listing-1");
        review.setProviderId(PROVIDER);
        review.setCustomerId(CUSTOMER);
        review.setRating(4);
        review.setComment("Good");
        review.setStatus(ReviewStatus.PUBLISHED);
        review.setCreatedAt(createdAt);
        review.setUpdatedAt(createdAt);
        return review;
    }

    private static void assertConflict(ApiException ex, String code) {
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals(code, ex.getErrorCode());
    }

    @Nested
    @DisplayName("createReview")
    class CreateReview {

        @Test
        @DisplayName("Customer reviews a COMPLETED booking within 7 days: PUBLISHED, ids copied from the booking")
        void createsPublishedReview() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW.minus(Duration.ofDays(2))));
            when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
            when(reviewRepository.save(any(Review.class))).thenAnswer(inv -> inv.getArgument(0));

            ReviewResponse response = service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, "  Great job  "));

            assertEquals(ReviewStatus.PUBLISHED, response.status());
            assertEquals(5, response.rating());
            assertEquals("Great job", response.comment());
            assertEquals(PROVIDER, response.providerId());
            assertEquals("listing-1", response.listingId());
            assertFalse(response.edited());
            verify(ratingStats).recompute(PROVIDER, "listing-1");
        }

        @Test
        @DisplayName("Flagged by the automated checks: held as AWAITING_MODERATION with the flags and a history entry")
        void heldWhenFlagged() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW.minus(Duration.ofDays(1))));
            when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
            when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));
            ArgumentCaptor<Review> saved = ArgumentCaptor.forClass(Review.class);
            when(reviewRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

            ReviewResponse response = service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 4, "Call me on 0771234567"));

            assertEquals(ReviewStatus.AWAITING_MODERATION, response.status());
            assertEquals(List.of(ModerationFlag.CONTACT_DETAILS), saved.getValue().getModerationFlags());
            ModerationEntry entry = saved.getValue().getModerationHistory().get(0);
            assertEquals(ModerationAction.AUTO_FLAGGED, entry.getAction());
            assertEquals(ModerationEntry.SYSTEM, entry.getActorId());
            verify(ratingStats).recompute(PROVIDER, "listing-1");
        }

        @Test
        @DisplayName("The advisory AI-004 score of the text is stored for moderators (S14/S15)")
        void storesAiScore() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW.minus(Duration.ofDays(1))));
            when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
            // doReturn: when(...) would run the default assess() answer, which calls check() (TL F1 test setup)
            doReturn(new ReviewContentAssessment(List.of(), new ReviewAiScore(0.78, "FRAUD")))
                    .when(contentChecker).assess("Total scam");
            ArgumentCaptor<Review> saved = ArgumentCaptor.forClass(Review.class);
            when(reviewRepository.save(saved.capture())).thenAnswer(inv -> inv.getArgument(0));

            service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 1, "Total scam"));

            assertEquals(0.78, saved.getValue().getAiRiskScore());
            assertEquals("FRAUD", saved.getValue().getAiRiskCategory());
            // One assessment for the whole operation: the hold decision and the stored score come from the same call
            verify(contentChecker, times(1)).assess("Total scam");
        }

        @Test
        @DisplayName("Another customer gets 403 ACCESS_DENIED")
        void rejectsOtherCustomer() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);

            assertThrows(AccessDeniedException.class,
                    () -> service.createReview("cust-2", new CreateReviewRequest(BOOKING, 5, null)));
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("Booking not COMPLETED gets 409 BOOKING_NOT_COMPLETED")
        void rejectsNotCompleted() {
            doReturn(booking(BookingStatus.COMPLETION_PENDING)).when(bookingFacade).getBookingParticipants(BOOKING);

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, null)));

            assertConflict(ex, "BOOKING_NOT_COMPLETED");
        }

        @Test
        @DisplayName("More than 7 days after completion gets 409 REVIEW_WINDOW_CLOSED")
        void rejectsAfterWindow() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING))
                    .thenReturn(Optional.of(NOW.minus(Duration.ofDays(7)).minusSeconds(1)));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, null)));

            assertConflict(ex, "REVIEW_WINDOW_CLOSED");
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("Missing completion record or timestamp gets 409 REVIEW_WINDOW_UNAVAILABLE (no unlimited review)")
        void rejectsWhenCompletionTimeMissing() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.empty());

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, null)));

            assertConflict(ex, "REVIEW_WINDOW_UNAVAILABLE");
            verify(reviewRepository, never()).existsByBookingId(any());
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("Exactly 7 days after completion is still allowed")
        void allowsOnLastMoment() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW.minus(Duration.ofDays(7))));
            when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
            when(reviewRepository.save(any(Review.class))).thenAnswer(inv -> inv.getArgument(0));

            assertEquals(4, service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 4, null)).rating());
        }

        @Test
        @DisplayName("Second review for the same booking gets 409 REVIEW_ALREADY_EXISTS")
        void rejectsDuplicate() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW));
            when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(true);

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, null)));

            assertConflict(ex, "REVIEW_ALREADY_EXISTS");
        }

        @Test
        @DisplayName("Concurrent duplicate (unique index) gets 409 REVIEW_ALREADY_EXISTS")
        void concurrentDuplicateHitsUniqueIndex() {
            doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
            when(completionLookup.findConfirmedAt(BOOKING)).thenReturn(Optional.of(NOW));
            when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
            when(reviewRepository.save(any(Review.class))).thenThrow(new DuplicateKeyException("dup"));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.createReview(CUSTOMER, new CreateReviewRequest(BOOKING, 5, null)));

            assertConflict(ex, "REVIEW_ALREADY_EXISTS");
        }
    }

    @Nested
    @DisplayName("updateReview")
    class UpdateReview {

        @Test
        @DisplayName("Owner edits within 48 hours: atomic update with the 48-hour limit, marked edited")
        void editsWithinWindow() {
            Instant createdAt = NOW.minus(Duration.ofHours(47));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(createdAt)));
            when(reviewUpdates.applyCustomerEdit("rev-1", CUSTOMER, 3, "Okay", NOW.minus(Duration.ofHours(48)), NOW,
                    ReviewStatus.PUBLISHED, List.of(), null, null))
                    .thenReturn(editedReview(createdAt, 3, "Okay"));

            ReviewResponse response = service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, "  Okay "));

            assertEquals(3, response.rating());
            assertEquals("Okay", response.comment());
            assertTrue(response.edited());
            assertEquals(NOW, response.editedAt());
            verify(reviewRepository, never()).save(any());
            verify(ratingStats).recompute(PROVIDER, "listing-1");
        }

        @Test
        @DisplayName("Edited text is checked again: flagged -> AWAITING_MODERATION written in the same atomic update")
        void editIsCheckedAgain() {
            Instant createdAt = NOW.minus(Duration.ofHours(2));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(createdAt)));
            when(contentChecker.check("See www.example.com")).thenReturn(List.of(ModerationFlag.LINK));
            ArgumentCaptor<ModerationEntry> entry = ArgumentCaptor.forClass(ModerationEntry.class);
            Review held = editedReview(createdAt, 4, "See www.example.com").orElseThrow();
            held.setStatus(ReviewStatus.AWAITING_MODERATION);
            when(reviewUpdates.applyCustomerEdit(eq("rev-1"), eq(CUSTOMER), eq(4), eq("See www.example.com"), any(), eq(NOW),
                    eq(ReviewStatus.AWAITING_MODERATION), eq(List.of(ModerationFlag.LINK)), entry.capture(), any()))
                    .thenReturn(Optional.of(held));

            ReviewResponse response = service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(4, "See www.example.com"));

            assertEquals(ReviewStatus.AWAITING_MODERATION, response.status());
            assertEquals(ModerationAction.AUTO_FLAGGED, entry.getValue().getAction());
            assertEquals(ReviewStatus.PUBLISHED, entry.getValue().getFromStatus());
            // TL F1: the edited text is assessed once for the whole operation
            verify(contentChecker, times(1)).assess("See www.example.com");
        }

        @Test
        @DisplayName("TL F2: the AI-004 score of the edited text is written in the same atomic update as the text")
        void aiScoreWrittenWithTheEdit() {
            Instant createdAt = NOW.minus(Duration.ofHours(2));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(createdAt)));
            ReviewAiScore score = new ReviewAiScore(0.42, "SPAM");
            doReturn(new ReviewContentAssessment(List.of(), score)).when(contentChecker).assess("Fine");
            when(reviewUpdates.applyCustomerEdit(eq("rev-1"), eq(CUSTOMER), eq(3), eq("Fine"), any(), eq(NOW),
                    eq(ReviewStatus.PUBLISHED), eq(List.of()), eq(null), eq(score)))
                    .thenReturn(editedReview(createdAt, 3, "Fine"));

            service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, "Fine"));

            verify(reviewUpdates).applyCustomerEdit(eq("rev-1"), eq(CUSTOMER), eq(3), eq("Fine"), any(), eq(NOW),
                    eq(ReviewStatus.PUBLISHED), eq(List.of()), eq(null), eq(score));
            verifyNoMoreInteractions(reviewUpdates);
        }

        @Test
        @DisplayName("Exactly 48 hours after posting is still allowed")
        void allowsOnLastMoment() {
            Instant createdAt = NOW.minus(Duration.ofHours(48));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(createdAt)));
            when(reviewUpdates.applyCustomerEdit("rev-1", CUSTOMER, 2, null, createdAt, NOW, ReviewStatus.PUBLISHED, List.of(), null, null))
                    .thenReturn(editedReview(createdAt, 2, null));

            assertEquals(2, service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(2, null)).rating());
        }

        @Test
        @DisplayName("One second after 48 hours gets 409 REVIEW_EDIT_WINDOW_CLOSED")
        void rejectsAfterWindow() {
            when(reviewRepository.findById("rev-1"))
                    .thenReturn(Optional.of(review(NOW.minus(Duration.ofHours(48)).minusSeconds(1))));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, null)));

            assertConflict(ex, "REVIEW_EDIT_WINDOW_CLOSED");
            verify(reviewUpdates, never()).applyCustomerEdit(any(), any(), anyInt(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("Missing createdAt gets 409 REVIEW_EDIT_WINDOW_UNAVAILABLE (no unlimited editing)")
        void rejectsWhenCreatedAtMissing() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(null)));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, null)));

            assertConflict(ex, "REVIEW_EDIT_WINDOW_UNAVAILABLE");
            verify(reviewUpdates, never()).applyCustomerEdit(any(), any(), anyInt(), any(), any(), any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("Provider replied at the same moment (atomic update matched nothing) gets 409 REVIEW_NOT_EDITABLE")
        void raceLostToProviderReply() {
            Review beforeReply = review(NOW.minus(Duration.ofHours(1)));
            Review afterReply = review(NOW.minus(Duration.ofHours(1)));
            afterReply.setProviderReply(new ProviderReply());
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(beforeReply), Optional.of(afterReply));
            when(reviewUpdates.applyCustomerEdit(eq("rev-1"), eq(CUSTOMER), eq(3), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(Optional.empty());

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, null)));

            assertConflict(ex, "REVIEW_NOT_EDITABLE");
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("Other change at the same moment gets 409 REVIEW_UPDATE_CONFLICT, nothing overwritten")
        void raceLostToOtherChange() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(NOW.minus(Duration.ofHours(1)))));
            when(reviewUpdates.applyCustomerEdit(eq("rev-1"), eq(CUSTOMER), eq(3), any(), any(), any(), any(), any(), any(), any()))
                    .thenReturn(Optional.empty());

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, null)));

            assertConflict(ex, "REVIEW_UPDATE_CONFLICT");
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("After the provider replied gets 409 REVIEW_NOT_EDITABLE")
        void rejectsAfterReply() {
            Review review = review(NOW.minus(Duration.ofHours(1)));
            review.setProviderReply(new ProviderReply());
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, null)));

            assertConflict(ex, "REVIEW_NOT_EDITABLE");
        }

        @Test
        @DisplayName("Removed review gets 409 REVIEW_NOT_EDITABLE")
        void rejectsRemoved() {
            Review review = review(NOW.minus(Duration.ofHours(1)));
            review.setStatus(ReviewStatus.REMOVED);
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "rev-1", new UpdateReviewRequest(3, null)));

            assertConflict(ex, "REVIEW_NOT_EDITABLE");
        }

        @Test
        @DisplayName("Someone else's review gets 403 ACCESS_DENIED")
        void rejectsOtherCustomer() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(NOW)));

            assertThrows(AccessDeniedException.class,
                    () -> service.updateReview("cust-2", "rev-1", new UpdateReviewRequest(3, null)));
        }

        @Test
        @DisplayName("Unknown review gets 404 REVIEW_NOT_FOUND")
        void unknownReview() {
            when(reviewRepository.findById("missing")).thenReturn(Optional.empty());

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.updateReview(CUSTOMER, "missing", new UpdateReviewRequest(3, null)));

            assertEquals(HttpStatus.NOT_FOUND, ex.getStatus());
            assertEquals("REVIEW_NOT_FOUND", ex.getErrorCode());
        }
    }

    @Nested
    @DisplayName("replyToReview")
    class ReplyToReview {

        @Test
        @DisplayName("Provider adds a reply, then edits it (still one reply), written by the atomic update only")
        void addsAndEditsReply() {
            Review review = review(NOW.minus(Duration.ofDays(1)));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                    .thenAnswer(inv -> {
                        Review stored = review(NOW.minus(Duration.ofDays(1)));
                        stored.setProviderReply(inv.getArgument(2));
                        return Optional.of(stored);
                    });

            ReviewResponse first = service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest(" Thank you! "));
            ReviewResponse edited = service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thanks again"));

            assertEquals("Thank you!", first.providerReply().text());
            assertEquals("Thanks again", edited.providerReply().text());
            assertEquals(NOW, edited.providerReply().repliedAt());
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("A reply with contact details waits for a moderator; the provider still sees it, marked")
        void replyWithContactDetailsIsHeld() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(NOW.minus(Duration.ofDays(1)))));
            when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), any(), eq(NOW)))
                    .thenAnswer(inv -> {
                        Review stored = review(NOW.minus(Duration.ofDays(1)));
                        stored.setProviderReply(inv.getArgument(2));
                        return Optional.of(stored);
                    });

            ReviewResponse response = service.replyToReview(PROVIDER, "rev-1",
                    new ProviderReplyRequest("Call me on 0771234567"));

            assertTrue(written.getValue().isAwaitingModeration());
            assertEquals(List.of(ModerationFlag.CONTACT_DETAILS), written.getValue().getFlags());
            assertTrue(response.providerReply().awaitingModeration());
            // Customers and public pages do not get it until a moderator approves it
            assertNull(ReviewMapper.toResponse(stored(written.getValue())).providerReply());
        }

        private Review stored(ProviderReply reply) {
            Review review = review(NOW);
            review.setProviderReply(reply);
            return review;
        }

        private ProviderReply existingReply(String text, Instant repliedAt) {
            ProviderReply reply = new ProviderReply();
            reply.setText(text);
            reply.setRepliedAt(repliedAt);
            return reply;
        }

        @Test
        @DisplayName("DEF-001: editing a reply keeps the first reply time, sets editedAt and shows it to the provider")
        void editKeepsFirstReplyTimeAndSetsEditedAt() {
            Instant firstReply = NOW.minus(Duration.ofDays(2));
            Review review = review(NOW.minus(Duration.ofDays(3)));
            review.setProviderReply(existingReply("Thank you!", firstReply));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), any(), eq(NOW)))
                    .thenAnswer(inv -> Optional.of(stored(inv.getArgument(2))));

            ReviewResponse response = service.replyToReview(PROVIDER, "rev-1",
                    new ProviderReplyRequest(" Thank you, see you again! "));

            assertEquals("Thank you, see you again!", written.getValue().getText());
            assertEquals(firstReply, written.getValue().getRepliedAt());
            assertEquals(NOW, written.getValue().getEditedAt());
            assertEquals(firstReply, response.providerReply().repliedAt());
            assertEquals(NOW, response.providerReply().editedAt());
            // Customers and public pages also see that it was edited
            assertEquals(NOW, ReviewMapper.toResponse(stored(written.getValue())).providerReply().editedAt());
            verify(reviewRepository, never()).save(any());
        }

        @Test
        @DisplayName("TL F1: an edit keeps the customer-notified record and is written only while that record is unchanged")
        void editKeepsNotificationRecord() {
            Instant notifiedAt = NOW.minus(Duration.ofDays(2));
            Review review = review(NOW.minus(Duration.ofDays(3)));
            ProviderReply first = existingReply("Thank you!", notifiedAt);
            first.setCustomerNotifiedAt(notifiedAt);
            review.setProviderReply(first);
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
            when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), eq(notifiedAt), eq(NOW)))
                    .thenAnswer(inv -> Optional.of(stored(inv.getArgument(2))));

            service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Call me on 0771234567"));

            assertTrue(written.getValue().isAwaitingModeration());
            assertEquals(notifiedAt, written.getValue().getCustomerNotifiedAt());
        }

        @Test
        @DisplayName("TL F1: a public reply stored before the notification record existed counts as already notified")
        void legacyPublicReplyCountsAsNotified() {
            Instant firstReply = NOW.minus(Duration.ofDays(2));
            Review review = review(NOW.minus(Duration.ofDays(3)));
            review.setProviderReply(existingReply("Thank you!", firstReply));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), any(), eq(NOW)))
                    .thenAnswer(inv -> Optional.of(stored(inv.getArgument(2))));

            service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thanks again"));

            assertEquals(firstReply, written.getValue().getCustomerNotifiedAt());
            verify(reviewUpdates, never()).claimReplyNotification(any(), any());
        }

        @Test
        @DisplayName("TL F1 gap: a new public reply still waiting for its first claim is not treated as legacy")
        void trackedReplyWaitingForClaimIsNotLegacy() {
            Review review = review(NOW.minus(Duration.ofDays(3)));
            ProviderReply waiting = existingReply("Thank you!", NOW.minus(Duration.ofSeconds(1)));
            waiting.setNotificationTracked(true); // written by a request that has not claimed the notification yet
            review.setProviderReply(waiting);
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), any(), eq(NOW)))
                    .thenAnswer(inv -> Optional.of(stored(inv.getArgument(2))));

            service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thanks again"));

            assertNull(written.getValue().getCustomerNotifiedAt());
            assertTrue(written.getValue().isNotificationTracked());
            verify(reviewUpdates).claimReplyNotification("rev-1", NOW);
        }

        @Test
        @DisplayName("DEF-001: a first reply has no editedAt")
        void firstReplyIsNotMarkedEdited() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(NOW.minus(Duration.ofDays(1)))));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), any(), eq(NOW)))
                    .thenAnswer(inv -> Optional.of(stored(inv.getArgument(2))));

            ReviewResponse response = service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Thanks"));

            assertEquals(NOW, written.getValue().getRepliedAt());
            assertNull(written.getValue().getEditedAt());
            assertTrue(written.getValue().isNotificationTracked());
            assertNull(response.providerReply().editedAt());
        }

        @Test
        @DisplayName("DEF-001: an edited reply goes through the automatic checks again and waits for a moderator")
        void editedReplyWithContactDetailsIsHeld() {
            Review review = review(NOW.minus(Duration.ofDays(3)));
            review.setProviderReply(existingReply("Thank you!", NOW.minus(Duration.ofDays(2))));
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));
            when(contentChecker.check("Call me on 0771234567")).thenReturn(List.of(ModerationFlag.CONTACT_DETAILS));
            ArgumentCaptor<ProviderReply> written = ArgumentCaptor.forClass(ProviderReply.class);
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), written.capture(), any(), eq(NOW)))
                    .thenAnswer(inv -> Optional.of(stored(inv.getArgument(2))));

            service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Call me on 0771234567"));

            assertTrue(written.getValue().isAwaitingModeration());
            assertEquals(NOW, written.getValue().getEditedAt());
            assertNull(ReviewMapper.toResponse(stored(written.getValue())).providerReply());
        }

        @Test
        @DisplayName("DEF-001: a reply hidden by a moderator cannot be edited (409 REPLY_HIDDEN, nothing written)")
        void hiddenReplyCannotBeEdited() {
            Review review = review(NOW.minus(Duration.ofDays(3)));
            ProviderReply hidden = existingReply("Rude reply", NOW.minus(Duration.ofDays(2)));
            hidden.setHidden(true);
            review.setProviderReply(hidden);
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Sorry")));

            assertConflict(ex, "REPLY_HIDDEN");
            verify(reviewUpdates, never()).applyProviderReply(any(), any(), any(), any(), any());
        }

        @Test
        @DisplayName("Review changed at the same moment (atomic update matched nothing) gets 409 REVIEW_UPDATE_CONFLICT")
        void raceLost() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(NOW)));
            when(reviewUpdates.applyProviderReply(eq("rev-1"), eq(PROVIDER), any(ProviderReply.class), any(), eq(NOW)))
                    .thenReturn(Optional.empty());

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Hi")));

            assertConflict(ex, "REVIEW_UPDATE_CONFLICT");
        }

        @Test
        @DisplayName("Another provider gets 403 ACCESS_DENIED")
        void rejectsOtherProvider() {
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review(NOW)));

            assertThrows(AccessDeniedException.class,
                    () -> service.replyToReview("prov-2", "rev-1", new ProviderReplyRequest("Hi")));
        }

        @Test
        @DisplayName("Reply to a non-published review gets 409 REVIEW_NOT_PUBLISHED")
        void rejectsNotPublished() {
            Review review = review(NOW);
            review.setStatus(ReviewStatus.REMOVED);
            when(reviewRepository.findById("rev-1")).thenReturn(Optional.of(review));

            ApiException ex = assertThrows(ApiException.class,
                    () -> service.replyToReview(PROVIDER, "rev-1", new ProviderReplyRequest("Hi")));

            assertConflict(ex, "REVIEW_NOT_PUBLISHED");
        }
    }

    @Nested
    @DisplayName("lists and rating summary")
    class ListsAndSummary {

        @Test
        @DisplayName("Public list asks for PUBLISHED reviews, newest first, page size capped at 50")
        void publicListUsesPublishedNewestFirst() {
            Page<Review> page = new PageImpl<>(List.of(review(NOW)));
            ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
            when(reviewRepository.findByProviderIdAndStatus(eq(PROVIDER), eq(ReviewStatus.PUBLISHED), pageable.capture()))
                    .thenReturn(page);

            ReviewPageResponse response = service.getPublishedReviews(PROVIDER, 0, 500);

            assertEquals(1, response.content().size());
            assertEquals(50, pageable.getValue().getPageSize());
            assertEquals(Sort.Direction.DESC, pageable.getValue().getSort().getOrderFor("createdAt").getDirection());
        }

        @Test
        @DisplayName("Provider's own list (S11) asks for PUBLISHED reviews only and includes the customer's name")
        void providerListHasCustomerNames() {
            Review first = review(NOW);
            Review second = review(NOW);
            second.setId("rev-2");
            second.setCustomerId("cust-unknown");
            when(reviewRepository.findByProviderIdAndStatus(eq(PROVIDER), eq(ReviewStatus.PUBLISHED), any(Pageable.class)))
                    .thenReturn(new PageImpl<>(List.of(first, second)));
            when(people.namesOf(List.of(CUSTOMER, "cust-unknown"))).thenReturn(Map.of(CUSTOMER, "Amaya Perera"));

            ReviewPageResponse response = service.getProviderOwnReviews(PROVIDER, 0, 10);

            assertEquals("Amaya Perera", response.content().get(0).customerName());
            assertNull(response.content().get(1).customerName());
        }

        @Test
        @DisplayName("Rating summary: average rounded to 1 decimal, counts for every star value")
        void summaryFromCounts() {
            when(ratingQuery.countPublishedByRating(PROVIDER)).thenReturn(Map.of(5, 3L, 4, 1L, 2, 1L));

            RatingSummaryResponse summary = service.getRatingSummary(PROVIDER);

            assertEquals(5, summary.reviewCount());
            assertEquals(4.2, summary.averageRating()); // (15 + 4 + 2) / 5
            assertEquals(0L, summary.ratingCounts().get(1));
            assertEquals(3L, summary.ratingCounts().get(5));
        }

        @Test
        @DisplayName("Rating summary with no reviews is 0.0 / 0")
        void emptySummary() {
            when(ratingQuery.countPublishedByRating(PROVIDER)).thenReturn(Map.of());

            RatingSummaryResponse summary = service.getRatingSummary(PROVIDER);

            assertEquals(0, summary.reviewCount());
            assertEquals(0.0, summary.averageRating());
            assertNull(summary.ratingCounts().get(6));
        }

        @Test
        @DisplayName("Batch rating summaries delegate once to ReviewRatingQuery")
        void batchSummaries() {
            Map<String, RatingSummaryResponse> expected = Map.of(
                    PROVIDER, new RatingSummaryResponse(PROVIDER, 4.5, 2, Map.of(5, 2L)),
                    "prov-2", new RatingSummaryResponse("prov-2", 0.0, 0, Map.of()));
            when(ratingQuery.getRatingSummaries(List.of(PROVIDER, "prov-2"))).thenReturn(expected);

            Map<String, RatingSummaryResponse> actual = service.getRatingSummaries(List.of(PROVIDER, "prov-2"));

            assertEquals(expected, actual);
            verify(ratingQuery).getRatingSummaries(List.of(PROVIDER, "prov-2"));
        }
    }

    @Test
    @DisplayName("S09 To review: confirmed in the last 7 days, COMPLETED, own booking, not reviewed yet – newest first")
    void bookingsToReview() {
        Instant since = NOW.minus(ReviewServiceImpl.REVIEW_WINDOW);
        Instant confirmed = NOW.minus(Duration.ofDays(1));
        when(completionLookup.findConfirmedSince(CUSTOMER, since)).thenReturn(List.of(
                new CompletionLookup.ConfirmedCompletion(BOOKING, PROVIDER, confirmed),
                new CompletionLookup.ConfirmedCompletion("booking-reviewed", PROVIDER, confirmed),
                new CompletionLookup.ConfirmedCompletion("booking-disputed", PROVIDER, confirmed)));
        when(reviewRepository.existsByBookingId(BOOKING)).thenReturn(false);
        when(reviewRepository.existsByBookingId("booking-reviewed")).thenReturn(true);
        when(reviewRepository.existsByBookingId("booking-disputed")).thenReturn(false);
        doReturn(booking(BookingStatus.COMPLETED)).when(bookingFacade).getBookingParticipants(BOOKING);
        doReturn(booking(BookingStatus.DISPUTED)).when(bookingFacade).getBookingParticipants("booking-disputed");
        when(people.namesOf(any())).thenReturn(Map.of(PROVIDER, "Bright Home Cleaning"));

        List<ReviewableBookingResponse> result = service.getBookingsToReview(CUSTOMER);

        assertEquals(List.of(new ReviewableBookingResponse(BOOKING, "listing-1", PROVIDER, "Bright Home Cleaning",
                confirmed, confirmed.plus(ReviewServiceImpl.REVIEW_WINDOW))), result);
        verify(bookingFacade, never()).getBookingParticipants("booking-reviewed");
    }
}
