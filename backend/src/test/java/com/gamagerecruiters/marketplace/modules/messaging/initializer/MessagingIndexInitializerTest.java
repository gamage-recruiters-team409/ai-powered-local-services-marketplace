package com.gamagerecruiters.marketplace.modules.messaging.initializer;

import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import org.mockito.Mock;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.mongodb.client.ListIndexesIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;

@ExtendWith(MockitoExtension.class)
class MessagingIndexInitializerTest {

    @Mock private MongoTemplate mongoTemplate;
    @Mock private MongoCollection<Document> conversations;
    @Mock private MongoCollection<Document> messages;
    @Mock private MongoCollection<Document> attachmentCleanup;
    private MessagingIndexInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new MessagingIndexInitializer(mongoTemplate);
    }

    @SuppressWarnings("unchecked")
    private static ListIndexesIterable<Document> indexes(Document... documents) {
        ListIndexesIterable<Document> result = mock(ListIndexesIterable.class);
        when(result.into(any())).thenAnswer(invocation -> {
            Collection<Document> target = invocation.getArgument(0);
            target.addAll(List.of(documents));
            return target;
        });
        return result;
    }

    @Test
    void createsCollectionsAndIndexesOnFreshDatabase() {
        when(mongoTemplate.collectionExists("conversations")).thenReturn(false);
        when(mongoTemplate.collectionExists("messages")).thenReturn(false);
        when(mongoTemplate.collectionExists("messaging_attachment_cleanup")).thenReturn(false);
        when(mongoTemplate.getCollection("conversations")).thenReturn(conversations);
        when(mongoTemplate.getCollection("messages")).thenReturn(messages);
        when(mongoTemplate.getCollection("messaging_attachment_cleanup")).thenReturn(attachmentCleanup);
        ListIndexesIterable<Document> conversationBefore = indexes();
        ListIndexesIterable<Document> conversationAfter = indexes(new Document("key",
                new Document("chatKey", 1)).append("name", "chatKey_1").append("unique", true));
        Document messageIndex = new Document("key",
                new Document("conversationId", 1).append("createdAt", 1))
                .append("name", "conversationId_1_createdAt_1");
        Document markerIndex = new Document("key",
                new Document("conversationId", 1).append("type", 1).append("body", 1))
                .append("name", "bookingCreatedMarker_1").append("unique", true);
        ListIndexesIterable<Document> messageBefore = indexes();
        ListIndexesIterable<Document> messageAfterConversation = indexes(messageIndex);
        ListIndexesIterable<Document> markerBefore = indexes(messageIndex);
        ListIndexesIterable<Document> markerAfter = indexes(messageIndex, markerIndex);
        ListIndexesIterable<Document> cleanupBefore = indexes();
        ListIndexesIterable<Document> cleanupAfter = indexes(new Document("key",
                new Document("publicId", 1)).append("name", "publicId_1"));
        when(conversations.listIndexes()).thenReturn(conversationBefore, conversationAfter);
        when(messages.listIndexes()).thenReturn(messageBefore, messageAfterConversation, markerBefore, markerAfter);
        when(attachmentCleanup.listIndexes()).thenReturn(cleanupBefore, cleanupAfter);

        assertThatCode(initializer::initializeIndexes).doesNotThrowAnyException();
        verify(conversations).createIndex(any(Bson.class), any(IndexOptions.class));
        verify(messages, org.mockito.Mockito.times(2)).createIndex(any(Bson.class), any(IndexOptions.class));
        verify(attachmentCleanup).createIndex(any(Bson.class), any(IndexOptions.class));
    }

    @Test
    void doesNotDropExistingIndexes() {
        Document chat = new Document("key", new Document("chatKey", 1))
                .append("name", "chatKey_1").append("unique", true);
        Document message = new Document("key", new Document("conversationId", 1).append("createdAt", 1))
                .append("name", "conversationId_1_createdAt_1");
        Document cleanup = new Document("key", new Document("publicId", 1))
                .append("name", "publicId_1");
        Document marker = new Document("key",
                new Document("conversationId", 1).append("type", 1).append("body", 1))
                .append("name", "bookingCreatedMarker_1").append("unique", true);
        when(mongoTemplate.collectionExists(anyString())).thenReturn(true);
        when(mongoTemplate.getCollection("conversations")).thenReturn(conversations);
        when(mongoTemplate.getCollection("messages")).thenReturn(messages);
        when(mongoTemplate.getCollection("messaging_attachment_cleanup")).thenReturn(attachmentCleanup);
        ListIndexesIterable<Document> conversationIndexes = indexes(chat);
        ListIndexesIterable<Document> messageIndexes = indexes(message);
        ListIndexesIterable<Document> messageIndexesWithMarker = indexes(message, marker);
        ListIndexesIterable<Document> cleanupIndexes = indexes(cleanup);
        when(conversations.listIndexes()).thenReturn(conversationIndexes);
        when(messages.listIndexes()).thenReturn(messageIndexes, messageIndexesWithMarker);
        when(attachmentCleanup.listIndexes()).thenReturn(cleanupIndexes);

        assertThatCode(initializer::initializeIndexes).doesNotThrowAnyException();
        verify(conversations, never()).dropIndex(anyString());
        verify(messages, never()).dropIndex(anyString());
        verify(attachmentCleanup, never()).dropIndex(anyString());
    }
}
