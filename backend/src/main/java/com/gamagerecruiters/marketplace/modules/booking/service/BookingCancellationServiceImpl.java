package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingCancelReason;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancellationPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

/**
 * Cancellation before payment (C-01), with a dropdown reason (C-09):
 * <ul>
 *   <li>Customer withdraws a request (PENDING_PROVIDER) or cancels before paying (AWAITING_PAYMENT)
 *       → CANCELLED_BY_CUSTOMER; no refund needed.</li>
 *   <li>Provider cancels before payment (AWAITING_PAYMENT) → CANCELLED_BY_PROVIDER; no penalty, not counted.
 *       A pending request is declined instead (POST /decline).</li>
 *   <li>Paid bookings (CONFIRMED / IN_PROGRESS), by the customer or the provider: the refund / penalty
 *       ({@link PaidCancellationPolicy}, BR-006) is saved on the booking together with the status change, in
 *       settlement status PENDING; {@link CancellationSettlementJob} then hands it to WP07. A provider's paid
 *       cancellation counts for the repeated-cancellation rules.</li>
 * </ul>
 * When a counted cancellation reaches the warning threshold, the user who cancelled gets the WP06
 * CANCELLATION_WARNING notification (UC-06 A5).
 * The slot is released by the status itself (cancelled statuses hold no slot). The save uses the booking's
 * version, so a cancellation and a payment confirmation at the same moment cannot both succeed; WP07 handles an
 * open checkout of a cancelled booking (expire the session, refund a late capture).
 */
@Service
public class BookingCancellationServiceImpl implements BookingCancellationService {

    private static final Logger log = LoggerFactory.getLogger(BookingCancellationServiceImpl.class);

    private final BookingRepository bookingRepository;
    private final CancellationTracker cancellationTracker;
    private final CancellationPolicy policy;
    private final BookingNotifier notifier;
    private final PaidCancellationPolicy paidPolicy;
    private final Clock clock;

    @Autowired
    public BookingCancellationServiceImpl(BookingRepository bookingRepository, CancellationTracker cancellationTracker,
                                          CancellationPolicy policy, BookingNotifier notifier,
                                          PaidCancellationPolicy paidPolicy) {
        this(bookingRepository, cancellationTracker, policy, notifier, paidPolicy, Clock.systemUTC());
    }

    BookingCancellationServiceImpl(BookingRepository bookingRepository, CancellationTracker cancellationTracker,
                                   CancellationPolicy policy, BookingNotifier notifier,
                                   PaidCancellationPolicy paidPolicy, Clock clock) {
        this.bookingRepository = bookingRepository;
        this.cancellationTracker = cancellationTracker;
        this.policy = policy;
        this.notifier = notifier;
        this.paidPolicy = paidPolicy;
        this.clock = clock;
    }

    @Override
    public CancellationPreviewResponse preview(String bookingId) {
        String userId = currentUserId();
        Instant now = Instant.now(clock);
        Booking booking = loadForParticipant(bookingId, userId);
        BookingParty party = partyOf(booking, userId);
        ApiException refusal = refusal(booking, party);
        boolean counts = CancellationTracker.wouldCount(party, booking.getStatus());
        long count = cancellationTracker.count(userId, party, now);
        CancellationPreviewResponse.PaidCancellation paid = refusal == null && isPaid(booking)
                ? toView(paidPolicy.calculate(booking, party, now), booking, now) : null;

        List<CancellationPreviewResponse.ReasonOption> reasons = BookingCancelReason.forParty(party).stream()
                .map(r -> new CancellationPreviewResponse.ReasonOption(r.name(), r.getLabel(),
                        r == BookingCancelReason.OTHER))
                .toList();
        return new CancellationPreviewResponse(booking.getId(), booking.getRef(), booking.getStatus(), party,
                refusal == null, refusal == null ? null : refusal.getErrorCode(), isWithdrawal(booking, party),
                counts, count, policy.windowDays(), policy.warningThreshold(), policy.reviewThreshold(), reasons,
                paid);
    }

    @Override
    public CancelBookingResponse cancel(String bookingId, CancelBookingRequest request) {
        String userId = currentUserId();
        Instant now = Instant.now(clock);
        Booking booking = loadForParticipant(bookingId, userId);
        BookingParty party = partyOf(booking, userId);

        String note = validatedNote(request, party);
        ApiException refusal = refusal(booking, party);
        if (refusal != null) {
            throw refusal;
        }

        BookingStatus from = booking.getStatus();
        boolean withdrawal = isWithdrawal(booking, party);
        boolean counts = CancellationTracker.wouldCount(party, from);
        String label = note == null ? request.reason().getLabel() : "Other - " + note;
        String action = withdrawal ? "Withdrawn by customer: " : party == BookingParty.CUSTOMER
                ? "Cancelled by customer: " : "Cancelled by provider: ";
        BookingStatus target = party == BookingParty.CUSTOMER ? BookingStatus.CANCELLED_BY_CUSTOMER
                : BookingStatus.CANCELLED_BY_PROVIDER;

        // Paid booking: the money result is saved in the same document write as the status change (outbox for
        // the WP07 hand-over), so a cancellation can never exist without its settlement record or the other way.
        CancellationFinancialSnapshot settlement = isPaid(booking) ? paidPolicy.calculate(booking, party, now) : null;
        if (settlement != null) {
            requireConfirmedTerms(booking, settlement, request);
        }
        booking.changeStatus(target, userId, action + label, now);
        if (settlement != null) {
            booking.setCancellationSettlement(settlement);
            // Due for the first WP07 hand-over at once (CancellationSettlementJob).
            booking.setSettlementAttempts(0);
            booking.setSettlementNextAttemptAt(now);
        }
        Booking saved = save(booking);
        log.info("event=BOOKING_CANCELLED ref={} by={} from={} reason={} refund={} penalty={}", saved.getRef(), party,
                from, request.reason(), settlement == null ? null : settlement.refundAmount(),
                settlement == null ? null : settlement.penaltyAmount());

        if (withdrawal) {
            notifier.withdrawn(saved);
        } else {
            notifier.cancelled(saved, party);
        }

        long count = cancellationTracker.count(userId, party, now);
        if (counts && count == policy.warningThreshold()) {
            // UC-06 A5: once, when the count reaches the threshold (agreed with WP06: no count in the event).
            notifier.cancellationWarning(userId, saved);
            log.info("event=CANCELLATION_WARNING_SENT party={} count={} windowDays={}", party, count,
                    policy.windowDays());
        }
        return new CancelBookingResponse(saved.getId(), saved.getRef(), saved.getStatus(), now, counts, count,
                policy.windowDays(), settlement == null ? null : toView(settlement, saved, now));
    }

    /**
     * The money terms the user confirmed must still be the ones that apply now (e.g. the 24 h / 6 h refund boundary
     * may have passed, or the penalty setting changed, since the preview). Otherwise nothing is saved and the user
     * sees the new preview and confirms again. The client's id is only compared, never used for amounts.
     */
    private static void requireConfirmedTerms(Booking booking, CancellationFinancialSnapshot terms,
                                              CancelBookingRequest request) {
        String current = PaidCancellationPolicy.termsId(booking.getId(), terms);
        if (!current.equals(request.paidTermsId())) {
            log.info("event=CANCELLATION_TERMS_CHANGED ref={} refundPercent={} penaltyPercent={} confirmed={}",
                    booking.getRef(), terms.refundPercent(), terms.penaltyPercent(), request.paidTermsId() != null);
            throw new ResourceConflictException("CANCELLATION_TERMS_CHANGED",
                    "The refund or penalty for this cancellation has changed. Please check the new amounts and "
                            + "confirm again.");
        }
    }

    private static boolean isPaid(Booking booking) {
        return booking.getStatus() == BookingStatus.CONFIRMED || booking.getStatus() == BookingStatus.IN_PROGRESS;
    }

    private static CancellationPreviewResponse.PaidCancellation toView(CancellationFinancialSnapshot snapshot,
                                                                         Booking booking, Instant now) {
        return new CancellationPreviewResponse.PaidCancellation(snapshot.basisAmount(), snapshot.currency(),
                snapshot.refundPercent(), snapshot.refundAmount(), snapshot.penaltyPercent(),
                snapshot.penaltyAmount(), booking.getSlotStart() != null && !now.isBefore(booking.getSlotStart()),
                PaidCancellationPolicy.termsId(booking.getId(), snapshot));
    }

    /**
     * C-09 reason rules: the reason must belong to this party; a note is required for OTHER and not allowed
     * otherwise. Returns the trimmed note (null for a dropdown reason).
     */
    static String validatedNote(CancelBookingRequest request, BookingParty party) {
        if (!request.reason().allowedFor(party)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CANCEL_REASON",
                    "This reason is not available for a " + party.name().toLowerCase() + " cancellation");
        }
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
        if (request.reason() == BookingCancelReason.OTHER && note == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CANCEL_NOTE_REQUIRED",
                    "Please describe the reason when you choose Other");
        }
        if (request.reason() != BookingCancelReason.OTHER && note != null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "CANCEL_NOTE_NOT_ALLOWED",
                    "A note is only allowed when the reason is Other");
        }
        return note;
    }

    /** Why this party cannot cancel the booking now, or null when it can. */
    static ApiException refusal(Booking booking, BookingParty party) {
        BookingStatus status = booking.getStatus();
        if (party == BookingParty.CUSTOMER
                && (status == BookingStatus.PENDING_PROVIDER || status == BookingStatus.AWAITING_PAYMENT)) {
            return null;
        }
        if (party == BookingParty.PROVIDER && status == BookingStatus.AWAITING_PAYMENT) {
            return null;
        }
        if (party == BookingParty.PROVIDER && status == BookingStatus.PENDING_PROVIDER) {
            return new ResourceConflictException("DECLINE_INSTEAD",
                    "This is a pending request. Please decline it instead of cancelling.");
        }
        if (status == BookingStatus.CONFIRMED || status == BookingStatus.IN_PROGRESS) {
            return null; // paid cancellation (BR-006): refund / penalty saved for WP07
        }
        return new ResourceConflictException("BOOKING_NOT_CANCELLABLE", "This booking can no longer be cancelled");
    }

    private static boolean isWithdrawal(Booking booking, BookingParty party) {
        return party == BookingParty.CUSTOMER && booking.getStatus() == BookingStatus.PENDING_PROVIDER;
    }

    private static BookingParty partyOf(Booking booking, String userId) {
        return userId.equals(booking.getCustomerId()) ? BookingParty.CUSTOMER : BookingParty.PROVIDER;
    }

    private Booking loadForParticipant(String bookingId, String userId) {
        Booking booking = bookingRepository.findById(bookingId)
                .orElseThrow(() -> new ResourceNotFoundException("BOOKING_NOT_FOUND", "Booking not found"));
        if (!userId.equals(booking.getCustomerId()) && !userId.equals(booking.getProviderId())) {
            throw new AccessDeniedException("Access denied: you are not part of this booking");
        }
        return booking;
    }

    private Booking save(Booking booking) {
        try {
            return bookingRepository.save(booking);
        } catch (OptimisticLockingFailureException e) {
            throw new ResourceConflictException("BOOKING_UPDATE_CONFLICT",
                    "The booking was updated at the same time. Please reload and try again.");
        }
    }

    private static String currentUserId() {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required");
        }
        return userId;
    }
}
