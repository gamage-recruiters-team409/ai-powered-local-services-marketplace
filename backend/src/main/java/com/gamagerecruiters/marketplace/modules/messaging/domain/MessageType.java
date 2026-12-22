package com.gamagerecruiters.marketplace.modules.messaging.domain;

/**
 * Distinguishes normal user messages from server-generated lifecycle markers
 * (e.g. "Booking created" inserted when a pre-booking inquiry links to a booking).
 * Persisted messages without this field default to {@link #USER}.
 */
public enum MessageType {
    USER,
    SYSTEM
}
