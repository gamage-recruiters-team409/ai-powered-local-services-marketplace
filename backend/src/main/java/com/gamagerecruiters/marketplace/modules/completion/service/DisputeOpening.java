package com.gamagerecruiters.marketplace.modules.completion.service;

/**
 * Result of opening the WP09 dispute case after a raised issue or a no-show report.
 *
 * <p>The outcome decides who notifies the other party (agreed with WP09, Injas):
 * <ul>
 *   <li>{@link Outcome#OPENED} – the case exists; WP09 sends DISPUTE_OPENED, WP08 sends nothing.</li>
 *   <li>{@link Outcome#PENDING} – WP09 answered 503 DISPUTE_SYNC_PENDING (it will finish the case itself);
 *       WP08 sends nothing.</li>
 *   <li>{@link Outcome#ALREADY_EXISTS} – WP09 answered 409 DISPUTE_ALREADY_EXISTS; the other party was already
 *       told about that case, so nobody sends anything.</li>
 *   <li>{@link Outcome#NOT_OPENED} – any other failure; no case, so WP08 sends ISSUE_RAISED / NO_SHOW_REPORTED.</li>
 * </ul>
 *
 * @param disputeId the case ID, only for {@link Outcome#OPENED}
 */
public record DisputeOpening(Outcome outcome, String disputeId) {

    public enum Outcome {
        OPENED,
        PENDING,
        ALREADY_EXISTS,
        NOT_OPENED
    }

    public static DisputeOpening opened(String disputeId) {
        return new DisputeOpening(Outcome.OPENED, disputeId);
    }

    public static DisputeOpening pending() {
        return new DisputeOpening(Outcome.PENDING, null);
    }

    public static DisputeOpening alreadyExists() {
        return new DisputeOpening(Outcome.ALREADY_EXISTS, null);
    }

    public static DisputeOpening notOpened() {
        return new DisputeOpening(Outcome.NOT_OPENED, null);
    }

    /** True only when no dispute case exists, so WP08 must notify the other party itself. */
    public boolean wp08MustNotify() {
        return outcome == Outcome.NOT_OPENED;
    }
}
