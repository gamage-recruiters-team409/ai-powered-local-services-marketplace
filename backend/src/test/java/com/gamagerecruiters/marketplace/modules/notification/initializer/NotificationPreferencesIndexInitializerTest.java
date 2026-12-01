package com.gamagerecruiters.marketplace.modules.notification.initializer;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Collection;
import java.util.List;

import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.mongodb.client.ListIndexesIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;

@ExtendWith(MockitoExtension.class)
class NotificationPreferencesIndexInitializerTest {

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private MongoCollection<Document> preferences;

    private NotificationPreferencesIndexInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new NotificationPreferencesIndexInitializer(mongoTemplate);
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
    void createsCollectionAndUniqueUserIdIndexOnFreshDatabase() {
        Document userIdIndex = new Document("key", new Document("userId", 1))
                .append("name", NotificationPreferencesIndexInitializer.USER_ID_INDEX)
                .append("unique", true);
        ListIndexesIterable<Document> empty = indexes();
        ListIndexesIterable<Document> created = indexes(userIdIndex);
        when(mongoTemplate.collectionExists(NotificationPreferencesIndexInitializer.COLLECTION)).thenReturn(false);
        when(mongoTemplate.getCollection(NotificationPreferencesIndexInitializer.COLLECTION)).thenReturn(preferences);
        when(preferences.listIndexes()).thenReturn(empty, created);

        assertThatCode(initializer::initializeIndexes).doesNotThrowAnyException();

        verify(mongoTemplate).createCollection(NotificationPreferencesIndexInitializer.COLLECTION);
        verify(preferences).createIndex(any(Bson.class), any(IndexOptions.class));
    }

    @Test
    void throwsInsteadOfDroppingNonUniqueConflict() {
        Document nonUnique = new Document("key", new Document("userId", 1))
                .append("name", NotificationPreferencesIndexInitializer.USER_ID_INDEX)
                .append("unique", false);
        ListIndexesIterable<Document> conflict = indexes(nonUnique);
        when(mongoTemplate.collectionExists(NotificationPreferencesIndexInitializer.COLLECTION)).thenReturn(true);
        when(mongoTemplate.getCollection(NotificationPreferencesIndexInitializer.COLLECTION)).thenReturn(preferences);
        when(preferences.listIndexes()).thenReturn(conflict);

        assertThatThrownBy(initializer::initializeIndexes).isInstanceOf(IllegalStateException.class);
        verify(preferences, never()).dropIndex(anyString());
    }
}
