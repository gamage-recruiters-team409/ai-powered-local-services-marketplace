package com.gamagerecruiters.marketplace.modules.booking.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.Version;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A recurring booking (C-10, UC-13): the parent of N normal bookings that carry its {@code seriesId}.
 * Every visit follows the normal booking lifecycle; the series status is worked out from the visits.
 */
@Document(collection = "booking_series")
public class BookingSeries {

    @Id
    private String id;
    private String ref;
    private String customerId;
    private String providerId;
    private String listingId;
    private SeriesFrequency frequency;
    private int visits;
    private Instant firstSlotStart;
    private Instant createdAt;

    @Version
    private Long version;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getRef() {
        return ref;
    }

    public void setRef(String ref) {
        this.ref = ref;
    }

    public String getCustomerId() {
        return customerId;
    }

    public void setCustomerId(String customerId) {
        this.customerId = customerId;
    }

    public String getProviderId() {
        return providerId;
    }

    public void setProviderId(String providerId) {
        this.providerId = providerId;
    }

    public String getListingId() {
        return listingId;
    }

    public void setListingId(String listingId) {
        this.listingId = listingId;
    }

    public SeriesFrequency getFrequency() {
        return frequency;
    }

    public void setFrequency(SeriesFrequency frequency) {
        this.frequency = frequency;
    }

    public int getVisits() {
        return visits;
    }

    public void setVisits(int visits) {
        this.visits = visits;
    }

    public Instant getFirstSlotStart() {
        return firstSlotStart;
    }

    public void setFirstSlotStart(Instant firstSlotStart) {
        this.firstSlotStart = firstSlotStart;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }
}
