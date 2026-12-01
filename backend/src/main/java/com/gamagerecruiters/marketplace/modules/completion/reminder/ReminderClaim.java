package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

/**
 * One reminder (type + booking + recipient). The ID is {@code TYPE:bookingId:recipientId}; MongoDB's unique
 * {@code _id} lets only one scheduler run hold it at a time, also with two backend instances. The same ID is the
 * WP06 {@code deliveryKey}, so a retry after an unclear outcome can never create a second notification.
 * <p>
 * A claim is PENDING until WP06 reports the outcome. {@code availableAt} is when it may be attempted again: the end
 * of the current attempt's lease (if that run stops mid-delivery) or the retry backoff after a failure.
 * {@code attempts} identifies the attempt, so a run whose lease expired cannot overwrite a newer attempt.
 */
@Document(collection = "completion_reminder_claims")
public class ReminderClaim {

    @Id
    private String id;
    private NotificationType type;
    private String bookingId;
    private String recipientId;
    private ReminderClaimStatus status;
    private int attempts;
    private Instant availableAt;
    private Instant claimedAt;
    private Instant finishedAt;
    private String lastOutcome;

    static String idOf(NotificationType type, String bookingId, String recipientId) {
        return type.name() + ":" + bookingId + ":" + recipientId;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public NotificationType getType() {
        return type;
    }

    public void setType(NotificationType type) {
        this.type = type;
    }

    public String getBookingId() {
        return bookingId;
    }

    public void setBookingId(String bookingId) {
        this.bookingId = bookingId;
    }

    public String getRecipientId() {
        return recipientId;
    }

    public void setRecipientId(String recipientId) {
        this.recipientId = recipientId;
    }

    public ReminderClaimStatus getStatus() {
        return status;
    }

    public void setStatus(ReminderClaimStatus status) {
        this.status = status;
    }

    public int getAttempts() {
        return attempts;
    }

    public void setAttempts(int attempts) {
        this.attempts = attempts;
    }

    public Instant getAvailableAt() {
        return availableAt;
    }

    public void setAvailableAt(Instant availableAt) {
        this.availableAt = availableAt;
    }

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public void setClaimedAt(Instant claimedAt) {
        this.claimedAt = claimedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(Instant finishedAt) {
        this.finishedAt = finishedAt;
    }

    public String getLastOutcome() {
        return lastOutcome;
    }

    public void setLastOutcome(String lastOutcome) {
        this.lastOutcome = lastOutcome;
    }
}
