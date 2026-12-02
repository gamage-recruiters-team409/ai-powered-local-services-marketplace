package com.gamagerecruiters.marketplace.modules.auth.service;

/**
 * Port for verifying Google ID tokens and extracting trusted identity claims.
 */
public interface GoogleIdTokenVerifier {

    record GoogleIdentity(
            String sub,
            String email,
            boolean emailVerified,
            String name,
            String pictureUrl
    ) {
    }

    /**
     * Verifies a Google ID token against the configured OAuth2 client ID.
     *
     * @param idToken          raw Google ID token (JWT)
     * @param expectedClientId configured Google OAuth2 client ID
     * @return verified Google identity
     */
    GoogleIdentity verify(String idToken, String expectedClientId);
}
