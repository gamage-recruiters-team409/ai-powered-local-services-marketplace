package com.gamagerecruiters.marketplace.modules.booking.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;

/**
 * Internal to the booking module. Other modules must use {@code BookingFacade}.
 */
public interface BookingRepository extends MongoRepository<Booking, String> {

    boolean existsByCustomerIdAndStatusIn(String customerId, Collection<BookingStatus> statuses);

    /**
     * Provider bookings in the given statuses whose time overlaps [from, to):
     * slotStart &lt; to AND slotEnd &gt; from. Uses the providerId_1_slotStart_1 index.
     */
    List<Booking> findByProviderIdAndStatusInAndSlotStartLessThanAndSlotEndGreaterThan(
            String providerId, Collection<BookingStatus> statuses, Instant to, Instant from);

    /** The same overlap query for several providers in one round-trip (search enrichment). */
    @Query("{ 'providerId': { $in: ?0 }, 'status': { $in: ?1 }, 'slotStart': { $lt: ?2 }, 'slotEnd': { $gt: ?3 } }")
    List<Booking> findOpenBookingsForProvidersInRange(
            Collection<String> providerIds, Collection<BookingStatus> statuses, Instant to, Instant from);

    /**
     * WP05-DEF-004 (C-03): bookings of these providers that have a PENDING, not yet expired reschedule request whose
     * proposed time overlaps [from, to): proposedSlotStart &lt; to AND proposedSlotEnd &gt; from AND expiresAt &gt; now.
     * The proposed time is held for the provider until the request is approved, rejected, withdrawn or expires.
     */
    @Query("{ 'providerId': { $in: ?0 }, 'status': { $in: ?1 }, 'rescheduleRequests': { $elemMatch: {"
            + " 'status': 'PENDING', 'expiresAt': { $gt: ?4 },"
            + " 'proposedSlotStart': { $lt: ?2 }, 'proposedSlotEnd': { $gt: ?3 } } } }")
    List<Booking> findWithPendingRescheduleInRange(
            Collection<String> providerIds, Collection<BookingStatus> statuses, Instant to, Instant from, Instant now);

    /** Requests whose provider response deadline has passed (expiry job). */
    List<Booking> findTop100ByStatusAndResponseDeadlineBeforeOrderByResponseDeadlineAsc(
            BookingStatus status, Instant before);

    /** Accepted bookings whose payment due time has passed (expiry job). */
    List<Booking> findTop100ByStatusAndPaymentDueAtBeforeOrderByPaymentDueAtAsc(BookingStatus status, Instant before);

    /** The visits of a recurring booking, earliest first; uses seriesId_1. */
    List<Booking> findBySeriesIdOrderBySlotStartAsc(String seriesId);

    /** Customer's requests in one status (cancellation limit); uses customerId_1_status_1. */
    long countByCustomerIdAndStatus(String customerId, BookingStatus status);

    /** Customer's bookings (My Bookings); uses customerId_1_status_1. */
    Page<Booking> findByCustomerId(String customerId, Pageable pageable);

    Page<Booking> findByCustomerIdAndStatusIn(String customerId, Collection<BookingStatus> statuses, Pageable pageable);

    /** Provider's bookings; uses providerId_1_slotStart_1. */
    Page<Booking> findByProviderId(String providerId, Pageable pageable);

    Page<Booking> findByProviderIdAndStatusIn(String providerId, Collection<BookingStatus> statuses, Pageable pageable);

    /** Bookings with a PENDING reschedule request whose answer time has passed (oldest first via paging). */
    @Query("{ 'rescheduleRequests': { '$elemMatch': { 'status': 'PENDING', 'expiresAt': { '$lt': ?0 } } } }")
    List<Booking> findWithExpiredRescheduleRequests(Instant now, Pageable pageable);

    /** Calendar export / feed: a provider's bookings ending after {@code after}, earliest first (max 500). */
    List<Booking> findTop500ByProviderIdAndStatusInAndSlotEndGreaterThanOrderBySlotStartAsc(
            String providerId, Collection<BookingStatus> statuses, Instant after);

    /** Calendar export / feed: a customer's bookings ending after {@code after}, earliest first (max 500). */
    List<Booking> findTop500ByCustomerIdAndStatusInAndSlotEndGreaterThanOrderBySlotStartAsc(
            String customerId, Collection<BookingStatus> statuses, Instant after);

    /** WP06 retention check: a booking between these two users still waits to be linked to their chat. */
    boolean existsByCustomerIdAndProviderIdAndConversationLinkPendingTrue(String customerId, String providerId);
}
