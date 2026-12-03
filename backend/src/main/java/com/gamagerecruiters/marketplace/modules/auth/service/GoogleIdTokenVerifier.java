package com.gamagerecruiters.marketplace.modules.auth.service;

import java.util.Locale;

/**
 * Port for verifying Google ID tokens and extracting trusted identity claims.
 */
public interface GoogleIdTokenVerifier {

    record GoogleIdentity(
            String sub,
            String email,
            boolean emailVerified,
            String name,
            String pictureUrl,
            String hostedDomain
    ) {
        public boolean emailAuthoritative() {
            if (!emailVerified || email == null) {
                return false;
            }
            int atIdx = email.lastIndexOf('@');
            if (atIdx < 0 || atIdx == email.length() - 1) {
                return false;
            }
            String domain = email.substring(atIdx + 1).toLowerCase(Locale.ROOT);
            if ("gmail.com".equals(domain)) {
                return true;
            }
            return hostedDomain != null
                    && !hostedDomain.isBlank()
                    && hostedDomain.trim().toLowerCase(Locale.ROOT).equals(domain);
        }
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
