package com.gamagerecruiters.marketplace.modules.completion.initializer;

import java.util.ArrayList;
import java.util.List;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;

/**
 * Indexes of {@code completion_photo_uploads} (PR #89 F3/F4, R2). Created when missing and read back; an existing
 * index with the same name but a different definition stops startup. Indexes are never dropped.
 * <ul>
 *   <li>{@value #UPLOAD_KEY_INDEX}: one upload per client upload key (retries return the same photo); partial, so
 *       uploads without a key or discarded ones (key removed) are not limited.</li>
 *   <li>{@value #CLEANUP_INDEX}: the cleanup job's query (PENDING uploads that are due).</li>
 *   <li>{@value #BOOKING_INDEX}: uploads of one booking.</li>
 * </ul>
 */
@Component
@Profile("!test")
public class CompletionPhotoIndexInitializer {

    static final String COLLECTION = "completion_photo_uploads";
    static final String UPLOAD_KEY_INDEX = "bookingId_1_providerId_1_uploadKey_1_unique_partial";
    static final String CLEANUP_INDEX = "status_1_cleanupAfter_1";
    static final String BOOKING_INDEX = "bookingId_1";

    static final Document UPLOAD_KEY_KEYS = new Document("bookingId", 1).append("providerId", 1).append("uploadKey", 1);
    static final Document UPLOAD_KEY_FILTER = new Document("uploadKey", new Document("$type", "string"));
    static final Document CLEANUP_KEYS = new Document("status", 1).append("cleanupAfter", 1);
    static final Document BOOKING_KEYS = new Document("bookingId", 1);

    private static final Logger log = LoggerFactory.getLogger(CompletionPhotoIndexInitializer.class);

    private final MongoTemplate mongoTemplate;

    public CompletionPhotoIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {
        try {
            ensureCollection();
            ensure(UPLOAD_KEY_INDEX, UPLOAD_KEY_KEYS, true, UPLOAD_KEY_FILTER);
            ensure(CLEANUP_INDEX, CLEANUP_KEYS, false, null);
            ensure(BOOKING_INDEX, BOOKING_KEYS, false, null);
            log.info("Indexes verified on {}: {}, {}, {}", COLLECTION, UPLOAD_KEY_INDEX, CLEANUP_INDEX, BOOKING_INDEX);
        } catch (IllegalStateException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException("Startup failed: unable to create or verify the indexes of " + COLLECTION, ex);
        }
    }

    private void ensure(String name, Document keys, boolean unique, Document partialFilter) {
        MongoCollection<Document> collection = mongoTemplate.getCollection(COLLECTION);
        Document existing = byName(collection, name);
        if (existing == null) {
            IndexOptions options = new IndexOptions().name(name).unique(unique);
            if (partialFilter != null) {
                options.partialFilterExpression(partialFilter);
            }
            collection.createIndex(keys, options);
            existing = byName(collection, name);
        }
        boolean sameKeys = existing != null && keys.equals(existing.get("key", Document.class));
        boolean sameUnique = existing != null && unique == Boolean.TRUE.equals(existing.get("unique"));
        boolean sameFilter = existing != null && (partialFilter == null
                ? !existing.containsKey("partialFilterExpression")
                : partialFilter.equals(existing.get("partialFilterExpression", Document.class)));
        if (!sameKeys || !sameUnique || !sameFilter) {
            throw new IllegalStateException("Incompatible index '" + name + "' on " + COLLECTION + ": found "
                    + (existing == null ? "nothing" : existing.toJson())
                    + ". Automatic drop is disabled; replace the index manually.");
        }
    }

    private void ensureCollection() {
        if (mongoTemplate.collectionExists(COLLECTION)) {
            return;
        }
        try {
            mongoTemplate.createCollection(COLLECTION);
        } catch (Exception ex) {
            if (!mongoTemplate.collectionExists(COLLECTION)) {
                throw new IllegalStateException("Startup failed: unable to create collection " + COLLECTION, ex);
            }
        }
    }

    private static Document byName(MongoCollection<Document> collection, String name) {
        List<Document> indexes = collection.listIndexes().into(new ArrayList<>());
        return indexes.stream().filter(index -> name.equals(index.getString("name"))).findFirst().orElse(null);
    }
}
