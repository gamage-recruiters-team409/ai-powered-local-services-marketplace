package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.math.BigDecimal;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * What the cancel pop-up (S06 customer / S16 provider) shows before the user confirms.
 *
 * @param canCancel              whether this user can cancel the booking now
 * @param unavailableCode        why not, when {@code canCancel} is false (same code the cancel call returns)
 * @param withdraw               true when this is a request withdrawal (customer, PENDING_PROVIDER)
 * @param countsTowardsLimit     whether this cancellation counts in the 30-day cancellation count
 * @param cancellationsInWindow  the user's counted cancellations in the last {@code windowDays} days, before this one
 * @param warningThreshold       count at which a warning is sent
 * @param reviewThreshold        count at which the user is flagged for Admin review (customers are also limited)
 * @param reasons                the dropdown for this party
 * @param paid                   paid bookings only (CONFIRMED / IN_PROGRESS): what the money result would be if
 *                               the user cancelled now (I-01: show the refund before confirming); null otherwise
 */
public record CancellationPreviewResponse(
        String bookingId,
        String ref,
        BookingStatus status,
        BookingParty party,
        boolean canCancel,
        String unavailableCode,
        boolean withdraw,
        boolean countsTowardsLimit,
        long cancellationsInWindow,
        int windowDays,
        int warningThreshold,
        int reviewThreshold,
        List<ReasonOption> reasons,
        PaidCancellation paid
) {

    /** Without the paid-cancellation money part (unpaid bookings). */
    public CancellationPreviewResponse(String bookingId, String ref, BookingStatus status, BookingParty party,
                                       boolean canCancel, String unavailableCode, boolean withdraw,
                                       boolean countsTowardsLimit, long cancellationsInWindow, int windowDays,
                                       int warningThreshold, int reviewThreshold, List<ReasonOption> reasons) {
        this(bookingId, ref, status, party, canCancel, unavailableCode, withdraw, countsTowardsLimit,
                cancellationsInWindow, windowDays, warningThreshold, reviewThreshold, reasons, null);
    }

    /**
     * Money result of cancelling this paid booking now (BR-006 / penalty). The server works it out again when the
     * cancellation is confirmed; that saved value is the one WP07 settles.
     *
     * @param basisAmount     the booking price the percentages apply to
     * @param refundPercent   refund to the customer in percent (provider cancellations: 100)
     * @param refundAmount    refund to the customer
     * @param penaltyPercent  provider penalty in percent (customer cancellations: 0)
     * @param penaltyAmount   provider penalty, deducted by WP07 from the provider's earnings
     * @param afterStart      the service time has already started
     * @param termsId         identifies exactly these money terms for this booking; sent back as
     *                        {@code paidTermsId} when confirming, so a change (e.g. the 24 h / 6 h boundary passed or
     *                        the penalty setting changed) is refused and shown again instead of applied silently
     */
    public record PaidCancellation(BigDecimal basisAmount, String currency, int refundPercent,
                                   BigDecimal refundAmount, int penaltyPercent, BigDecimal penaltyAmount,
                                   boolean afterStart, String termsId) {
    }

    /** One dropdown entry; {@code noteRequired} is true only for OTHER. */
    public record ReasonOption(String code, String label, boolean noteRequired) {
    }
}
