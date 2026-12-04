package com.gamagerecruiters.marketplace.modules.ai.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.modules.ai.domain.AiUsageRecord;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiUsageRepository;
import com.mongodb.client.result.UpdateResult;

class AiUsageLimiterTest {

    @Test
    void releaseTargetsOriginalReservationDayAcrossMidnightAndRequiresCountGtZero() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        AiUsageRepository usageRepository = mock(AiUsageRepository.class);

        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-03T23:59:59Z"));
        Clock clock = new Clock() {
            @Override public ZoneId getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };

        AiUsageLimiter limiter = new AiUsageLimiter(mongoTemplate, usageRepository, 30, 5, clock);

        AiUsageRecord rec1 = new AiUsageRecord();
        rec1.setCount(1);
        AiUsageRecord rec2 = new AiUsageRecord();
        rec2.setCount(1);

        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class), any(FindAndModifyOptions.class),
                eq(AiUsageRecord.class), eq(AiUsageLimiter.COLLECTION_NAME)))
                .thenReturn(rec1)
                .thenReturn(rec2);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(AiUsageRecord.class), eq(AiUsageLimiter.COLLECTION_NAME)))
                .thenReturn(UpdateResult.acknowledged(1L, 1L, null))
                .thenReturn(UpdateResult.acknowledged(0L, 0L, null));

        AiUsageLimiter.AiUsageReservation resDayD = limiter.reserve("u-1", AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        assertEquals("2026-12-03", resDayD.day());
        assertEquals(4, resDayD.remainingAfterReserve());

        now.set(Instant.parse("2026-12-04T00:00:05Z"));
        AiUsageLimiter.AiUsageReservation resDayD1 = limiter.reserve("u-1", AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        assertEquals("2026-12-04", resDayD1.day());

        limiter.release(resDayD);
        // Double release is safe (count > 0 guard in query)
        limiter.release(resDayD);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, times(2)).updateFirst(queryCaptor.capture(), any(Update.class),
                eq(AiUsageRecord.class), eq(AiUsageLimiter.COLLECTION_NAME));

        assertEquals("2026-12-03", queryCaptor.getAllValues().get(0).getQueryObject().get("day"));
        assertEquals(new org.bson.Document("$gt", 0), queryCaptor.getAllValues().get(0).getQueryObject().get("count"));
    }
}
