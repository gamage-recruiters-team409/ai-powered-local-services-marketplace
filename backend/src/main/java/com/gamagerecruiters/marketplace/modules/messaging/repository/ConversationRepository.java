package com.gamagerecruiters.marketplace.modules.messaging.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;

public interface ConversationRepository extends MongoRepository<Conversation, String> {

    Optional<Conversation> findByChatKey(String chatKey);

    Optional<Conversation> findByBookingId(String bookingId);

    /**
     * Callers must pass a Pageable sorted by updatedAt DESC and id DESC for deterministic pages.
     */
    Page<Conversation> findByCustomerIdOrProviderId(
            String customerId, String providerId, Pageable pageable);

    @Query("{ 'expiresAt': { '$lte': ?0 }, 'cleanupState': { '$ne': 'CLAIMED' }, '$or': [ { 'nextCleanupCheckAt': null }, { 'nextCleanupCheckAt': { '$lte': ?0 } } ] }")
    List<Conversation> findByExpiresAtLessThanEqualOrderByExpiresAtAsc(Instant now, Pageable pageable);
}
