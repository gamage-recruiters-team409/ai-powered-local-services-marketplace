package com.gamagerecruiters.marketplace.modules.moderation.port;

/**
 * Signals that the owning module <b>definitively did not mutate</b> any content for a HIDE decision — no take-down was
 * applied and none is in flight (e.g. the content type has no wired take-down action). This is an explicit, unambiguous
 * no-mutation result, in contrast to a bare {@link ContentModerationUnavailableException}, whose cause (a timeout, a
 * dropped connection, an opaque owning-module error) leaves it <em>unknown</em> whether the content was taken down.
 *
 * <p>The moderation service uses this distinction for the F3-R3 claim-retention safeguard: an ambiguous failure
 * <b>preserves</b> the pending HIDE claim for reconciliation (so a later REJECT can never overwrite an already-hidden
 * case), while this explicit no-mutation outcome lets the service safely <b>release</b> the claim back to a clean
 * PENDING for a fresh decision.</p>
 */
public class ContentTakedownNotAppliedException extends ContentModerationUnavailableException {

    public ContentTakedownNotAppliedException(String message) {
        super(message);
    }
}
