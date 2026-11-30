package com.gamagerecruiters.marketplace.modules.booking.dto;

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
        List<ReasonOption> reasons
) {
    /** One dropdown entry; {@code noteRequired} is true only for OTHER. */
    public record ReasonOption(String code, String label, boolean noteRequired) {
    }
}
