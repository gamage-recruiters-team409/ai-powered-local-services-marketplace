package com.gamagerecruiters.marketplace.modules.completion.photo;

/**
 * Life of one completion photo upload.
 * <ul>
 *   <li>PENDING – a slot is reserved and the photo is being (or may have been) sent to storage. If the request does
 *       not finish, the cleanup job resolves it after {@code cleanupAfter}: READY when the upload was already
 *       attached to the completion; otherwise the slot is revoked first (so it can never be attached), the asset is
 *       deleted, and deleted once more after a grace period in case a slow storage call created it late.</li>
 *   <li>READY – stored and attachable to mark-completed.</li>
 *   <li>DISCARDED – never attached; the asset is deleted (or was never stored) and the slot is released.</li>
 * </ul>
 */
public enum CompletionPhotoUploadStatus {
    PENDING,
    READY,
    DISCARDED
}
