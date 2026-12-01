package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Instant;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;

/**
 * Claims a reminder before it is sent: only the run that inserts the claim sends it (at most once).
 * The unique {@code _id} makes a second insert fail with a duplicate key, which means "already sent".
 */
@Component
public class ReminderClaims {

    private final MongoTemplate mongoTemplate;

    public ReminderClaims(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    /** True when this call claimed the reminder (send it now); false when it was already claimed. */
    public boolean claim(NotificationType type, String bookingId, String recipientId, Instant now) {
        ReminderClaim claim = new ReminderClaim();
        claim.setId(ReminderClaim.idOf(type, bookingId, recipientId));
        claim.setType(type);
        claim.setBookingId(bookingId);
        claim.setRecipientId(recipientId);
        claim.setClaimedAt(now);
        try {
            mongoTemplate.insert(claim);
            return true;
        } catch (DuplicateKeyException alreadySent) {
            return false;
        }
    }
}
