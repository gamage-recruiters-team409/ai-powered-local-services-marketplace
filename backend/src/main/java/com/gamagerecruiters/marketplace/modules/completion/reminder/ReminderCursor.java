package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Where a bounded reminder step stopped (TL review F2): the next run continues after this position, and starts
 * again from the beginning once the end was reached. So every candidate is reached within a few runs, even when
 * earlier candidates are not due yet or are waiting for a retry.
 */
@Document(collection = "completion_reminder_cursors")
public class ReminderCursor {

    /** The step name, e.g. {@code confirm}. */
    @Id
    private String id;
    /** Sort value of the last processed candidate (the step's time field). */
    private Instant lastValue;
    /** ID of the last processed candidate (tie-breaker). */
    private String lastId;
    private Instant updatedAt;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Instant getLastValue() {
        return lastValue;
    }

    public void setLastValue(Instant lastValue) {
        this.lastValue = lastValue;
    }

    public String getLastId() {
        return lastId;
    }

    public void setLastId(String lastId) {
        this.lastId = lastId;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
