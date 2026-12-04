package com.gamagerecruiters.marketplace.modules.payment.service;

import org.bson.Document;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Objects;

@Component
@Profile("!test")
@ConditionalOnProperty(prefix = "app.payment.stripe.checkout-expiry", name = "enabled", havingValue = "true", matchIfMissing = false)
public class RecurringCheckoutExpiryJob {
    private static final Logger log = LoggerFactory.getLogger(RecurringCheckoutExpiryJob.class);
    private final MongoTemplate mongo;
    private final StripePaymentReconciliationService reconciliation;
    private final int batchSize;
    private String cursor;

    public RecurringCheckoutExpiryJob(MongoTemplate mongo,
            StripePaymentReconciliationService reconciliation,
            @Value("${app.payment.stripe.checkout-expiry.batch-size:25}") int batchSize,
            @Value("${app.payment.booking-confirmation.enabled:false}") boolean confirmationEnabled) {
        this.mongo = Objects.requireNonNull(mongo);
        this.reconciliation = Objects.requireNonNull(reconciliation);
        if (!confirmationEnabled) throw new IllegalStateException("Checkout expiry requires booking reconciliation");
        if (batchSize < 1 || batchSize > 100) throw new IllegalArgumentException("Invalid checkout expiry batch size");
        this.batchSize = batchSize;
    }

    @Scheduled(fixedDelayString = "${app.payment.stripe.checkout-expiry.fixed-delay:PT1M}",
            initialDelayString = "${app.payment.stripe.checkout-expiry.initial-delay:PT1M}")
    public synchronized void run() {
        Criteria criteria = Criteria.where("status").is("INITIATED")
                .and("gatewayRef").regex("^cs_")
                .and("gatewayPaymentIntentId").is(null)
                .and("paidAt").is(null)
                .and("checkoutReservationToken").is(null)
                .and("checkoutReservedAt").is(null)
                .and("checkoutSubmissionStarted").is(null);
        Criteria ids = Criteria.where("_id").regex("^wp07-series-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
        if (cursor != null) ids.gt(cursor);
        Query query = new Query(new Criteria().andOperator(criteria, ids))
                .with(Sort.by("_id")).limit(batchSize);
        query.fields().include("_id");
        var candidates = Objects.requireNonNull(mongo.find(query, Document.class, "recurring_series_payments"));
        if (candidates.size() > batchSize) throw new IllegalStateException("Oversized recurring expiry batch");
        for (Document candidate : candidates) {
            Object raw = candidate == null ? null : candidate.get("_id");
            if (!(raw instanceof String id)) continue;
            cursor = id;
            if (!id.matches("wp07-series-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) continue;
            try {
                var result = Objects.requireNonNull(reconciliation.expireCheckout(id));
                log.debug("Recurring checkout expiry result: paymentId={}, result={}", id, result);
            } catch (RuntimeException ex) {
                log.debug("Recurring checkout expiry unresolved: paymentId={}", id, ex);
            }
        }
        if (candidates.size() < batchSize) cursor = null;
    }
}
