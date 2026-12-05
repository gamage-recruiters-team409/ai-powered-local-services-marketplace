package com.gamagerecruiters.marketplace.modules.payment.initializer;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.bson.Document;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;

@Component
@Profile("!test")
public class RecurringSeriesPaymentIndexInitializer {

    private static final String COLLECTION =
            "recurring_series_payments";

    private final MongoTemplate mongoTemplate;

    public RecurringSeriesPaymentIndexInitializer(
            MongoTemplate mongoTemplate) {

        this.mongoTemplate = Objects.requireNonNull(mongoTemplate);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {

        if (!mongoTemplate.collectionExists(COLLECTION)) {
            try {
                mongoTemplate.createCollection(COLLECTION);
            } catch (RuntimeException exception) {
                if (!mongoTemplate.collectionExists(COLLECTION)) {
                    throw exception;
                }
            }
        }

        MongoCollection<Document> collection =
                mongoTemplate.getCollection(COLLECTION);

        ensureIndex(
                collection,
                "gatewayRef_1",
                new Document("gatewayRef", 1),
                true,
                new Document("gatewayRef",
                        new Document("$type", "string")));

        ensureIndex(
                collection,
                "gatewayPaymentIntentId_1",
                new Document("gatewayPaymentIntentId", 1),
                true,
                new Document("gatewayPaymentIntentId",
                        new Document("$type", "string")));

        ensureIndex(
                collection,
                "status_1__id_1",
                new Document("status", 1).append("_id", 1),
                false,
                null);
    }

    private void ensureIndex(
            MongoCollection<Document> collection,
            String name,
            Document key,
            boolean unique,
            Document partialFilter) {

        List<Document> indexes =
                collection.listIndexes().into(new ArrayList<>());

        Document existing = findByName(indexes, name);

        if (existing == null) {

            for (Document index : indexes) {
                if (sameKey(key, index.get("key", Document.class))) {
                    throw incompatible(name);
                }
            }

            IndexOptions options = new IndexOptions()
                    .name(name)
                    .unique(unique);

            if (partialFilter != null) {
                options.partialFilterExpression(partialFilter);
            }

            collection.createIndex(key, options);

            existing = findByName(
                    collection.listIndexes().into(new ArrayList<>()),
                    name);
        }

        if (existing == null
                || !sameKey(key, existing.get("key", Document.class))
                || unique != Boolean.TRUE.equals(existing.get("unique"))
                || !Objects.equals(
                        partialFilter,
                        existing.get("partialFilterExpression"))
                || Boolean.TRUE.equals(existing.get("sparse"))
                || Boolean.TRUE.equals(existing.get("hidden"))
                || existing.get("expireAfterSeconds") != null
                || existing.get("collation") != null) {

            throw incompatible(name);
        }
    }

    private static boolean sameKey(
            Document expected,
            Document actual) {

        return actual != null
                && new ArrayList<>(expected.entrySet())
                        .equals(new ArrayList<>(actual.entrySet()));
    }

    private static Document findByName(
            List<Document> indexes,
            String name) {

        return indexes.stream()
                .filter(index -> name.equals(index.getString("name")))
                .findFirst()
                .orElse(null);
    }

    private static IllegalStateException incompatible(String name) {

        return new IllegalStateException(
                "Incompatible recurring payment index: " + name
                + ". Explicit migration required; "
                + "automatic index deletion is disabled.");
    }
}
