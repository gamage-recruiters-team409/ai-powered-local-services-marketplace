package com.gamagerecruiters.marketplace.modules.notification.initializer;

import java.util.ArrayList;
import java.util.List;

import org.bson.Document;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;

@Component
@Profile("!test")
public class NotificationPreferencesIndexInitializer {

    static final String COLLECTION = "notification_preferences";
    static final String USER_ID_INDEX = "userId_1";

    private final MongoTemplate mongoTemplate;

    public NotificationPreferencesIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {
        ensureUniqueUserIdIndex();
    }

    void ensureUniqueUserIdIndex() {
        Document expected = new Document("userId", 1);
        try {
            ensureCollection();
            MongoCollection<Document> collection = mongoTemplate.getCollection(COLLECTION);
            List<Document> indexes = collection.listIndexes().into(new ArrayList<>());
            Document existing = byKey(indexes, expected);
            if (existing == null) {
                Document sameName = byName(indexes, USER_ID_INDEX);
                if (sameName != null) {
                    throw incompatible(USER_ID_INDEX, sameName);
                }
                collection.createIndex(Indexes.ascending("userId"),
                        new IndexOptions().name(USER_ID_INDEX).unique(true));
                existing = byKey(collection.listIndexes().into(new ArrayList<>()), expected);
            }
            if (existing == null
                    || !isUniqueTrue(existing)
                    || existing.containsKey("partialFilterExpression")
                    || isSparseTrue(existing)) {
                throw incompatible(USER_ID_INDEX, existing);
            }
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to create or verify notification_preferences index '"
                    + USER_ID_INDEX + "'.", ex);
        }
    }

    private void ensureCollection() {
        if (!mongoTemplate.collectionExists(COLLECTION)) {
            try {
                mongoTemplate.createCollection(COLLECTION);
            } catch (RuntimeException ex) {
                if (!mongoTemplate.collectionExists(COLLECTION)) {
                    throw ex;
                }
            }
        }
    }

    private Document byName(List<Document> indexes, String name) {
        return indexes.stream().filter(index -> name.equals(index.getString("name"))).findFirst().orElse(null);
    }

    private Document byKey(List<Document> indexes, Document key) {
        return indexes.stream().filter(index -> key.equals(index.get("key", Document.class))).findFirst().orElse(null);
    }

    private boolean isUniqueTrue(Document index) {
        Object value = index.get("unique");
        return value instanceof Boolean b ? b : value instanceof Number n && n.intValue() == 1;
    }

    private boolean isSparseTrue(Document index) {
        Object value = index.get("sparse");
        return value instanceof Boolean b ? b : value instanceof Number n && n.intValue() == 1;
    }

    private IllegalStateException incompatible(String name, Document found) {
        return new IllegalStateException("Incompatible notification_preferences index '" + name + "' detected: "
                + (found == null ? "missing" : found.toJson())
                + ". Automatic index deletion is disabled; manual database migration is required.");
    }
}
