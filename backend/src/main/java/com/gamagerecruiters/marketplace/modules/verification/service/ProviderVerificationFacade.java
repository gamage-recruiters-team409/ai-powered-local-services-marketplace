
package com.gamagerecruiters.marketplace.modules.verification.service;

/**
 * Read-only facade for other modules to check provider verification eligibility.
 *
 * The providerId parameter represents the provider's USER ID,
 * not the ProviderProfile document ID.
 */
public interface ProviderVerificationFacade {

    /**
     * Returns true only if the specified provider is approved.
     *
     * @param providerId the provider's user ID
     */
    boolean isApprovedProvider(String providerId);

    /**
     * Returns the total number of provider verification records
     * currently having APPROVED status.
     *
     * This does not filter by voluntary profile activity
     * (ACTIVE or PAUSED).
     *
     * @return number of approved provider verifications
     */
    long countApprovedProviders();
}
