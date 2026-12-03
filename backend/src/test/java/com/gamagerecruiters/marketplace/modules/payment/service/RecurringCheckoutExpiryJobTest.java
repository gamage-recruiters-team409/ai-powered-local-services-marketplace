package com.gamagerecruiters.marketplace.modules.payment.service;

import org.bson.Document;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.mockito.ArgumentCaptor;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecurringCheckoutExpiryJobTest {
    private static final String A = "wp07-series-00000000-0000-0000-0000-000000000001";
    private static final String B = "wp07-series-00000000-0000-0000-0000-000000000002";
    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final StripePaymentReconciliationService service = mock(StripePaymentReconciliationService.class);

    @Test void advancesCursorAfterFailureAndResetsAfterEmptyBatch() {
        when(mongo.find(any(Query.class), eq(Document.class), eq("recurring_series_payments")))
                .thenReturn(List.of(new Document("_id", A)), List.of(new Document("_id", B)), List.of(), List.of());
        when(service.expireCheckout(A)).thenThrow(new IllegalStateException("Not eligible"));
        var job = new RecurringCheckoutExpiryJob(mongo, service, 1, true);
        for (int i = 0; i < 4; i++) job.run();
        verify(service).expireCheckout(A);
        verify(service).expireCheckout(B);
        var queries = ArgumentCaptor.forClass(Query.class);
        verify(mongo, times(4)).find(queries.capture(), eq(Document.class), eq("recurring_series_payments"));
        assertEquals(1, queries.getAllValues().get(0).getLimit());
        assertTrue(queries.getAllValues().get(1).getQueryObject().toJson().contains(A));
        assertTrue(queries.getAllValues().get(2).getQueryObject().toJson().contains(B));
        assertFalse(queries.getAllValues().get(3).getQueryObject().toJson().contains("$gt"));
    }

    @Test void rejectsOversizedBatch() {
        when(mongo.find(any(Query.class), eq(Document.class), eq("recurring_series_payments")))
                .thenReturn(List.of(new Document("_id", A), new Document("_id", B)));
        assertThrows(IllegalStateException.class, new RecurringCheckoutExpiryJob(mongo, service, 1, true)::run);
        verifyNoInteractions(service);
    }

    @Test void rejectsUnsafeConfiguration() {
        assertThrows(IllegalStateException.class, () -> new RecurringCheckoutExpiryJob(mongo, service, 25, false));
        assertThrows(IllegalArgumentException.class, () -> new RecurringCheckoutExpiryJob(mongo, service, 101, true));
        assertThrows(IllegalArgumentException.class, () -> new RecurringCheckoutExpiryJob(mongo, service, 0, true));
    }
}
