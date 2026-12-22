package com.gamagerecruiters.marketplace.modules.auth.initializer;

import java.util.concurrent.TimeUnit;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.index.PartialIndexFilter;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.auth.domain.AuthToken;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.mongodb.client.MongoCollection;

@Component
@Profile("!test")
public class MongoIndexInitializer {

    private static final Logger log = LoggerFactory.getLogger(MongoIndexInitializer.class);

    private final MongoTemplate mongoTemplate;

    public MongoIndexInitializer(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {
        log.info("Initializing and validating MongoDB indexes for auth collections...");

        initUsersEmailIndex();
        initUsersPhonePartialIndex();
        initUsersGoogleIdPartialIndex();
        initAuthTokensTokenHashIndex();
        initAuthTokensTtlIndex();

        log.info("All required MongoDB indexes for auth module verified successfully.");
    }

    private void initUsersEmailIndex() {
        try {
            @SuppressWarnings("removal")
            String result = mongoTemplate.indexOps(User.class).ensureIndex(
                    new Index().on("email", Sort.Direction.ASC).unique().named("email_1")
            );
            log.info("Index verified: users.email (unique) -> {}", result);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Startup failed: Unable to create required unique index 'email_1' on users collection. " +
                    "Ensure no duplicate emails exist in the database.", e
            );
        }
    }

    private void initUsersPhonePartialIndex() {
        initPartialUniqueStringIndex(
                "phone",
                "phone_1",
                "docs/db-migrations/2026-11-users-phone-partial-index.md",
                "docs/db-migrations/users-phone-partial-index.js"
        );
    }

    private void initUsersGoogleIdPartialIndex() {
        initPartialUniqueStringIndex(
                "googleId",
                "googleId_1",
                "docs/db-migrations/2026-12-users-google-id-partial-index.md",
                "docs/db-migrations/users-google-id-index.js"
        );
    }

    private void initPartialUniqueStringIndex(
            String fieldName,
            String indexName,
            String migrationDoc,
            String migrationScript
    ) {
        try {
            MongoCollection<Document> usersCollection = mongoTemplate.getCollection("users");
            Document expectedFilter = new Document(fieldName, new Document("$type", "string"));

            // Inspect existing indexes — never drop, only validate
            for (Document indexDoc : usersCollection.listIndexes()) {
                String existingName = indexDoc.getString("name");
                Document key = indexDoc.get("key", Document.class);

                if (key != null && key.containsKey(fieldName)) {
                    boolean validKey = key.size() == 1 && isDirectionAscending(key.get(fieldName));
                    boolean validUnique = isUniqueTrue(indexDoc);
                    Document partialFilter = indexDoc.get("partialFilterExpression", Document.class);
                    boolean validFilter = expectedFilter.equals(partialFilter);

                    if (validKey && validUnique && validFilter) {
                        log.info("Index verified: users.{} (partial unique, string type) -> existing '{}' matches expected specification.",
                                fieldName, existingName);
                        return;
                    }

                    // Index exists but does not strictly match required specification
                    throw new IllegalStateException(
                            "Incompatible index '" + existingName + "' detected on users." + fieldName + ". " +
                            "Expected key {" + fieldName + ": 1}, unique: true, and partialFilterExpression: {" + fieldName + ": {$type: 'string'}}, " +
                            "but found [key=" + key.toJson() + ", unique=" + indexDoc.get("unique") +
                            ", partialFilterExpression=" + (partialFilter != null ? partialFilter.toJson() : "null") + "]. " +
                            "Automatic drop is disabled for safety. Manual migration required: " +
                            "see " + migrationDoc + " " +
                            "and run " + migrationScript + " via mongosh."
                    );
                }
            }

            // No index found — create the partial unique index
            @SuppressWarnings("removal")
            String result = mongoTemplate.indexOps(User.class).ensureIndex(
                    new Index()
                            .on(fieldName, Sort.Direction.ASC)
                            .unique()
                            .partial(PartialIndexFilter.of(expectedFilter))
                            .named(indexName)
            );
            log.info("Index created: users.{} (partial unique, string type) -> {}", fieldName, result);
        } catch (IllegalStateException e) {
            throw e; // Re-throw our own validation errors
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Startup failed: Unable to create required partial unique index '" + indexName + "' on users collection. " +
                    "Ensure no duplicate " + fieldName + " values exist among string-typed records.", e
            );
        }
    }

    private boolean isDirectionAscending(Object dir) {
        if (dir instanceof Number n) {
            return n.intValue() == 1;
        }
        return false;
    }

    private boolean isUniqueTrue(Document indexDoc) {
        Object val = indexDoc.get("unique");
        if (val instanceof Boolean b) {
            return b;
        }
        if (val instanceof Number n) {
            return n.intValue() == 1;
        }
        return false;
    }

    private void initAuthTokensTokenHashIndex() {
        try {
            @SuppressWarnings("removal")
            String result = mongoTemplate.indexOps(AuthToken.class).ensureIndex(
                    new Index().on("tokenHash", Sort.Direction.ASC).unique().named("tokenHash_1")
            );
            log.info("Index verified: auth_tokens.tokenHash (unique) -> {}", result);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Startup failed: Unable to create required unique index 'tokenHash_1' on auth_tokens collection.", e
            );
        }
    }

    private void initAuthTokensTtlIndex() {
        try {
            @SuppressWarnings("removal")
            String result = mongoTemplate.indexOps(AuthToken.class).ensureIndex(
                    new Index().on("expiresAt", Sort.Direction.ASC).expire(0, TimeUnit.SECONDS).named("expiresAt_1")
            );
            log.info("Index verified: auth_tokens.expiresAt (TTL) -> {}", result);
        } catch (Exception e) {
            throw new IllegalStateException(
                    "Startup failed: Unable to create required TTL index 'expiresAt_1' on auth_tokens collection.", e
            );
        }
    }
}
