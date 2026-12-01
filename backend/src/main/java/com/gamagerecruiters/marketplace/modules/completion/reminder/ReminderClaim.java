package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

/**
 * "This reminder was sent" record. The ID is {@code TYPE:bookingId:recipientId}, so MongoDB's unique {@code _id}
 * guarantees one reminder per booking, type and recipient, also when two backend instances run the job together.
 */
@Document(collection = "completion_reminder_claims")
public class ReminderClaim {

    @Id
    private String id;
    private NotificationType type;
    private String bookingId;
    private String recipientId;
    private Instant claimedAt;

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

    public Instant getClaimedAt() {
        return claimedAt;
    }

    public void setClaimedAt(Instant claimedAt) {
        this.claimedAt = claimedAt;
    }
}
