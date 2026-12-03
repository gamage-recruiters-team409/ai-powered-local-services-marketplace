package com.gamagerecruiters.marketplace.modules.completion.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Completion details of a booking (WP08).
 * The booking status itself is owned by WP05; this document stores the
 * completion evidence and timestamps for one booking.
 * disputeLinkAttempts / disputeLinkNextAttemptAt: retry state of the dispute-link reconciler
 * (only used while an issue has no dispute ID; missing on older documents = never tried).
 * photoSlots / photoIds: completion photo uploads (S02). A slot is reserved atomically before a photo is sent to
 * storage (at most 10 per booking); an upload becomes attachable (photoIds) only while the service is not yet marked
 * completed. photoRevoked: upload IDs revoked by cleanup or a failed upload – they can never reserve or attach again
 * (PR #89 F3-R3). All are changed on this document only, so they are serialized with mark-completed.
 */
@Document(collection = "service_completions")
public class ServiceCompletion {

    @Id
    private String id;
    private String bookingId;
    private String customerId;
    private String providerId;
    private Instant startedAt;
    private String completionNote;
    private List<String> photoUrls = new ArrayList<>();
    private List<String> photoSlots = new ArrayList<>();
    private List<String> photoIds = new ArrayList<>();
    private List<String> photoRevoked = new ArrayList<>();
    private Instant markedCompletedAt;
    private Instant confirmedAt;
    private CompletionConfirmationType confirmationType;
    private Instant issueRaisedAt;
    private String disputeId;
    private int disputeLinkAttempts;
    private Instant disputeLinkNextAttemptAt;
    /** WP08 reminders: set once the reminder for this booking is finished (sent, skipped or no longer needed). */
    private Instant confirmReminderDoneAt;
    private Instant providerCompleteReminderDoneAt;
    private Instant reviewInvitationDoneAt;
    private Instant createdAt;
    private Instant updatedAt;

    public ServiceCompletion() {
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getBookingId() {
        return bookingId;
    }

    public void setBookingId(String bookingId) {
        this.bookingId = bookingId;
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

    public Instant getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public String getCompletionNote() {
        return completionNote;
    }

    public void setCompletionNote(String completionNote) {
        this.completionNote = completionNote;
    }

    public List<String> getPhotoUrls() {
        return photoUrls;
    }

    public void setPhotoUrls(List<String> photoUrls) {
        this.photoUrls = photoUrls;
    }

    public List<String> getPhotoSlots() {
        return photoSlots;
    }

    public void setPhotoSlots(List<String> photoSlots) {
        this.photoSlots = photoSlots;
    }

    public List<String> getPhotoIds() {
        return photoIds;
    }

    public void setPhotoIds(List<String> photoIds) {
        this.photoIds = photoIds;
    }

    public List<String> getPhotoRevoked() {
        return photoRevoked;
    }

    public void setPhotoRevoked(List<String> photoRevoked) {
        this.photoRevoked = photoRevoked;
    }

    public Instant getMarkedCompletedAt() {
        return markedCompletedAt;
    }

    public void setMarkedCompletedAt(Instant markedCompletedAt) {
        this.markedCompletedAt = markedCompletedAt;
    }

    public Instant getConfirmedAt() {
        return confirmedAt;
    }

    public void setConfirmedAt(Instant confirmedAt) {
        this.confirmedAt = confirmedAt;
    }

    public CompletionConfirmationType getConfirmationType() {
        return confirmationType;
    }

    public void setConfirmationType(CompletionConfirmationType confirmationType) {
        this.confirmationType = confirmationType;
    }

    public Instant getIssueRaisedAt() {
        return issueRaisedAt;
    }

    public void setIssueRaisedAt(Instant issueRaisedAt) {
        this.issueRaisedAt = issueRaisedAt;
    }

    public String getDisputeId() {
        return disputeId;
    }

    public void setDisputeId(String disputeId) {
        this.disputeId = disputeId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public int getDisputeLinkAttempts() {
        return disputeLinkAttempts;
    }

    public void setDisputeLinkAttempts(int disputeLinkAttempts) {
        this.disputeLinkAttempts = disputeLinkAttempts;
    }

    public Instant getDisputeLinkNextAttemptAt() {
        return disputeLinkNextAttemptAt;
    }

    public void setDisputeLinkNextAttemptAt(Instant disputeLinkNextAttemptAt) {
        this.disputeLinkNextAttemptAt = disputeLinkNextAttemptAt;
    }

    public Instant getConfirmReminderDoneAt() {
        return confirmReminderDoneAt;
    }

    public void setConfirmReminderDoneAt(Instant confirmReminderDoneAt) {
        this.confirmReminderDoneAt = confirmReminderDoneAt;
    }

    public Instant getProviderCompleteReminderDoneAt() {
        return providerCompleteReminderDoneAt;
    }

    public void setProviderCompleteReminderDoneAt(Instant providerCompleteReminderDoneAt) {
        this.providerCompleteReminderDoneAt = providerCompleteReminderDoneAt;
    }

    public Instant getReviewInvitationDoneAt() {
        return reviewInvitationDoneAt;
    }

    public void setReviewInvitationDoneAt(Instant reviewInvitationDoneAt) {
        this.reviewInvitationDoneAt = reviewInvitationDoneAt;
    }
}
