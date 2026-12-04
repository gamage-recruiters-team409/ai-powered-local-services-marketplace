package com.gamagerecruiters.marketplace.modules.payment.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;

import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlement;
import com.gamagerecruiters.marketplace.modules.payment.domain.BookingCancellationSettlementStatus;

/**
 * Persistence and bounded recovery queries for cancellation settlements.
 */
public interface BookingCancellationSettlementRepository
        extends MongoRepository<BookingCancellationSettlement, String> {

    List<BookingCancellationSettlement> findByStatusInOrderByUpdatedAtAscBookingIdAsc(
            Collection<BookingCancellationSettlementStatus> statuses,
            Pageable pageable);
}