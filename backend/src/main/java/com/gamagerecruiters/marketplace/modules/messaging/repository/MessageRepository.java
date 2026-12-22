package com.gamagerecruiters.marketplace.modules.messaging.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;

public interface MessageRepository extends MongoRepository<Message, String> {

    Page<Message> findByConversationId(String conversationId, Pageable pageable);

    Page<Message> findByConversationIdAndCreatedAtAfter(
            String conversationId, Instant since, Pageable pageable);

    /**
     * The cursor id is Object so production ObjectIds remain BSON ObjectIds in the query while
     * legacy and test String identifiers continue to compare as Strings.
     */
    @Query("{ 'conversationId': ?0, '$or': [ { 'createdAt': { '$gt': ?1 } }, "
            + "{ 'createdAt': ?1, '_id': { '$gt': ?2 } } ] }")
    Page<Message> findAfterCursor(String conversationId, Instant since, Object afterId,
                                  Pageable pageable);

    Optional<Message> findTopByConversationIdOrderByCreatedAtDescIdDesc(String conversationId);

    boolean existsByConversationIdAndFlaggedTrue(String conversationId);

    boolean existsByConversationIdAndStatus(String conversationId, MessageStatus status);

    boolean existsByConversationIdAndTypeAndBody(String conversationId, MessageType type, String body);

    List<Message> findByConversationId(String conversationId);

    void deleteByConversationId(String conversationId);
}
