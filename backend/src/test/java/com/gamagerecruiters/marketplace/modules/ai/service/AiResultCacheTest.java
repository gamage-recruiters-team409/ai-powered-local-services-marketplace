package com.gamagerecruiters.marketplace.modules.ai.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.modules.ai.domain.AiCacheRecord;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiCacheRepository;

class AiResultCacheTest {

    @Test
    void expiredEntryRemovalIsConditionalOnObservedCreatedAt() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        AiCacheRepository cacheRepository = mock(AiCacheRepository.class);
        AiResultCache cache = new AiResultCache(mongoTemplate, cacheRepository, 24, 720);

        Instant observedCreatedAt = Instant.now().minus(48, ChronoUnit.HOURS);
        String key = AiResultCache.buildCacheKey(AiFeature.DISPUTE_SUMMARY, "abc");
        AiCacheRecord expired = new AiCacheRecord(
                key,
                "old summary",
                observedCreatedAt,
                observedCreatedAt.plus(24, ChronoUnit.HOURS)
        );
        when(cacheRepository.findByKey(key)).thenReturn(Optional.of(expired));

        assertTrue(cache.get(AiFeature.DISPUTE_SUMMARY, "abc").isEmpty());

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).remove(queryCaptor.capture(), eq(AiResultCache.COLLECTION_NAME));
        assertEquals(key, queryCaptor.getValue().getQueryObject().get("key"));
        assertEquals(observedCreatedAt, queryCaptor.getValue().getQueryObject().get("createdAt"));
    }

    @Test
    void putSetsCreatedAtAndExpiresAtAndGetEntryReturnsContentAndCreatedAt() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        AiCacheRepository cacheRepository = mock(AiCacheRepository.class);
        AiResultCache cache = new AiResultCache(mongoTemplate, cacheRepository, 24, 720);

        cache.put(AiFeature.DISPUTE_SUMMARY, "xyz", "fresh summary");

        ArgumentCaptor<Update> updateCaptor = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate).upsert(any(Query.class), updateCaptor.capture(), eq(AiCacheRecord.class), eq(AiResultCache.COLLECTION_NAME));
        org.bson.Document setDoc = updateCaptor.getValue().getUpdateObject().get("$set", org.bson.Document.class);
        assertEquals("fresh summary", setDoc.getString("content"));
        assertNotNull(setDoc.get("createdAt"));
        assertNotNull(setDoc.get("expiresAt"));

        String key = AiResultCache.buildCacheKey(AiFeature.DISPUTE_SUMMARY, "xyz");
        Instant now = Instant.now();
        AiCacheRecord fresh = new AiCacheRecord(key, "fresh summary", now, now.plus(24, ChronoUnit.HOURS));
        when(cacheRepository.findByKey(key)).thenReturn(Optional.of(fresh));

        Optional<AiResultCache.CachedResult> entry = cache.getEntry(AiFeature.DISPUTE_SUMMARY, "xyz");
        assertTrue(entry.isPresent());
        assertEquals("fresh summary", entry.get().content());
        assertEquals(now, entry.get().createdAt());
    }
}
