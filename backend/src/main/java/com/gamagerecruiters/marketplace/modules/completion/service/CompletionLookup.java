package com.gamagerecruiters.marketplace.modules.completion.service;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.completion.domain.ServiceCompletion;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;

/**
 * Read-only access to completion data for other modules (for example reviews),
 * so they do not use the completion repository directly.
 */
@Service
public class CompletionLookup {

    private final ServiceCompletionRepository completionRepository;

    public CompletionLookup(ServiceCompletionRepository completionRepository) {
        this.completionRepository = completionRepository;
    }

    /** A confirmed completion: the booking, its provider and when it was confirmed. */
    public record ConfirmedCompletion(String bookingId, String providerId, Instant confirmedAt) {
    }

    /**
     * The customer's completions confirmed at or after {@code since}, newest first (S09 "To review": bookings
     * still inside the review window).
     */
    public List<ConfirmedCompletion> findConfirmedSince(String customerId, Instant since) {
        return completionRepository.findByCustomerIdAndConfirmedAtGreaterThanEqual(customerId, since).stream()
                .filter(completion -> completion.getConfirmedAt() != null && completion.getBookingId() != null)
                .map(completion -> new ConfirmedCompletion(completion.getBookingId(), completion.getProviderId(),
                        completion.getConfirmedAt()))
                .sorted(Comparator.comparing(ConfirmedCompletion::confirmedAt).reversed())
                .toList();
    }

    /** When the service was confirmed (by the customer or the 48-hour auto-confirm), if it was. */
    public Optional<Instant> findConfirmedAt(String bookingId) {
        return completionRepository.findByBookingId(bookingId).map(ServiceCompletion::getConfirmedAt);
    }
}
