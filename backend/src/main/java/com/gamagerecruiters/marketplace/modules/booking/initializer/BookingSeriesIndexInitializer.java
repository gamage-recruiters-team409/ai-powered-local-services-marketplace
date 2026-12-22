package com.gamagerecruiters.marketplace.modules.booking.initializer;

import java.util.List;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

/**
 * Indexes for recurring bookings: booking_series {@code ref} (unique), {@code customerId}, {@code providerId};
 * and bookings {@code seriesId} (the visits of one series). Same create-and-verify rules as
 * {@link BookingIndexInitializer}.
 */
@Component
@Profile("!test")
public class BookingSeriesIndexInitializer {

    static final String COLLECTION = "booking_series";

    private final BookingIndexInitializer indexes;

    public BookingSeriesIndexInitializer(MongoTemplate mongoTemplate) {
        this.indexes = new BookingIndexInitializer(mongoTemplate);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initializeIndexes() {
        indexes.ensureCollectionExists(COLLECTION);
        indexes.ensureIndex(COLLECTION, List.of("ref"), "ref_1", true);
        indexes.ensureIndex(COLLECTION, List.of("customerId"), "customerId_1", false);
        indexes.ensureIndex(COLLECTION, List.of("providerId"), "providerId_1", false);
        indexes.ensureIndex(BookingIndexInitializer.BOOKINGS, List.of("seriesId"), "seriesId_1", false);
    }
}
