package com.gamagerecruiters.marketplace.modules.admin.initializer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.mongodb.core.MongoTemplate;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;

class AdminAuditLogIndexInitializerTest {

    @Test
    @DisplayName("initializeIndexes creates unique compound index on (correlationId, action) for idempotent upserts")
    @SuppressWarnings("unchecked")
    void createsUniqueCompoundIndexOnCorrelationIdAndAction() {
        MongoTemplate mongoTemplate = mock(MongoTemplate.class);
        MongoCollection<Document> collection = mock(MongoCollection.class);
        when(mongoTemplate.getCollection(AdminAuditLogIndexInitializer.COLLECTION)).thenReturn(collection);

        AdminAuditLogIndexInitializer initializer = new AdminAuditLogIndexInitializer(mongoTemplate);
        initializer.initializeIndexes();

        ArgumentCaptor<Bson> keysCaptor = ArgumentCaptor.forClass(Bson.class);
        ArgumentCaptor<IndexOptions> optionsCaptor = ArgumentCaptor.forClass(IndexOptions.class);
        verify(collection, times(5)).createIndex(keysCaptor.capture(), optionsCaptor.capture());

        IndexOptions uniqueOpt = optionsCaptor.getAllValues().stream()
                .filter(o -> "ux_admin_audit_correlation_action".equals(o.getName()))
                .findFirst()
                .orElseThrow();
        assertThat(uniqueOpt.isUnique()).isTrue();
        assertThat(uniqueOpt.getPartialFilterExpression()).isNotNull();
    }
}
