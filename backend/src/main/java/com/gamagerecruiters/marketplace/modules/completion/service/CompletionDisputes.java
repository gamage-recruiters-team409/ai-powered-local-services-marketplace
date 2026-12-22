package com.gamagerecruiters.marketplace.modules.completion.service;

import java.util.Optional;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeCategory;

/**
 * Opens the WP09 dispute case after a raised issue or a no-show report (agreed with Injas):
 * the completion flow first moves the booking to DISPUTED (BookingFacade.markDisputed), then opens the case.
 * The {@link DisputeOpening} outcome also decides whether WP08 notifies the other party.
 */
public interface CompletionDisputes {

    /**
     * @return OPENED with the dispute ID, PENDING (WP09 503 DISPUTE_SYNC_PENDING), ALREADY_EXISTS (WP09 409
     *         DISPUTE_ALREADY_EXISTS) or NOT_OPENED (any other failure). The issue / no-show itself is already saved;
     *         the reason is logged. Never null.
     */
    DisputeOpening openDispute(String bookingId, String actorId, Role actorRole, DisputeCategory category, String description);

    /**
     * Read-only: finds the ID of the dispute case that already exists for the booking, as seen by one of its
     * parties. Used to repair a missing dispute link without opening a second case.
     *
     * @return the dispute ID, or empty when there is none or it cannot be read now
     */
    default Optional<String> findDisputeId(String bookingId, String partyId) {
        return Optional.empty();
    }

    /** No dispute cases (unit tests that do not cover the dispute link). */
    static CompletionDisputes none() {
        return (bookingId, actorId, actorRole, category, description) -> DisputeOpening.notOpened();
    }
}
