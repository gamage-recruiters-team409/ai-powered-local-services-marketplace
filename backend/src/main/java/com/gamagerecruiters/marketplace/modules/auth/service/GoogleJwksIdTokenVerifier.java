package com.gamagerecruiters.marketplace.modules.auth.service;

import java.math.BigInteger;
import java.net.URI;
import java.security.Key;
import java.security.KeyFactory;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.JwsHeader;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.Locator;

/**
 * Verifies Google ID tokens locally using RS256 signatures and Google's JWKS endpoint.
 */
@Component
public class GoogleJwksIdTokenVerifier implements GoogleIdTokenVerifier {

    private static final Logger log = LoggerFactory.getLogger(GoogleJwksIdTokenVerifier.class);

    static final String GOOGLE_JWKS_URL = "https://www.googleapis.com/oauth2/v3/certs";
    private static final Set<String> VALID_ISSUERS = Set.of("https://accounts.google.com", "accounts.google.com");
    private static final String REQUIRED_ALG = "RS256";
    private static final long CLOCK_SKEW_SECONDS = 60L;
    private static final long DEFAULT_CACHE_TTL_SECONDS = 3600L;
    private static final long UNKNOWN_KID_COOLDOWN_SECONDS = 60L;
    private static final int CONNECT_TIMEOUT_SECONDS = 3;
    private static final int READ_TIMEOUT_SECONDS = 5;
    private static final Pattern MAX_AGE_PATTERN = Pattern.compile("max-age=(\\d+)", Pattern.CASE_INSENSITIVE);

    private static final String GENERIC_INVALID_TOKEN_MSG = "Invalid Google authentication token";

    interface JwksClient {
        JwksResponse fetch();
    }

    record JwksResponse(List<Map<String, Object>> keys, long maxAgeSeconds) {
    }

    private record CachedJwks(Map<String, RSAPublicKey> keys, Instant expiresAt) {
    }

    private final JwksClient jwksClient;
    private final Clock clock;
    private final Object refreshLock = new Object();

    private volatile CachedJwks cachedJwks;
    private volatile Instant lastRefreshAttemptAt;
    private volatile Instant lastFailedRefreshAt;

    @Autowired
    public GoogleJwksIdTokenVerifier() {
        this(createDefaultJwksClient(), Clock.systemUTC());
    }

    GoogleJwksIdTokenVerifier(JwksClient jwksClient, Clock clock) {
        this.jwksClient = jwksClient;
        this.clock = clock;
    }

    private static JwksClient createDefaultJwksClient() {
        URI uri = URI.create(GOOGLE_JWKS_URL);
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalStateException("Google JWKS URL must use HTTPS");
        }
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(CONNECT_TIMEOUT_SECONDS));
        factory.setReadTimeout(Duration.ofSeconds(READ_TIMEOUT_SECONDS));
        RestClient restClient = RestClient.builder().requestFactory(factory).build();

        return () -> {
            ResponseEntity<Map> entity = restClient.get()
                    .uri(uri)
                    .retrieve()
                    .toEntity(Map.class);
            Map<?, ?> body = entity.getBody();
            if (body == null || !(body.get("keys") instanceof List<?> rawKeys)) {
                throw new IllegalStateException("Invalid JWKS response");
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> keys = (List<Map<String, Object>>) rawKeys;
            long maxAge = parseMaxAgeSeconds(entity.getHeaders().getFirst(HttpHeaders.CACHE_CONTROL));
            return new JwksResponse(keys, maxAge);
        };
    }

    static long parseMaxAgeSeconds(String cacheControl) {
        if (cacheControl == null || cacheControl.isBlank()) {
            return DEFAULT_CACHE_TTL_SECONDS;
        }
        Matcher matcher = MAX_AGE_PATTERN.matcher(cacheControl);
        if (matcher.find()) {
            try {
                long parsed = Long.parseLong(matcher.group(1));
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                // Fall back to default TTL
            }
        }
        return DEFAULT_CACHE_TTL_SECONDS;
    }

    @Override
    public GoogleIdentity verify(String idToken, String expectedClientId) {
        if (idToken == null || idToken.isBlank() || expectedClientId == null || expectedClientId.isBlank()) {
            throw invalidToken();
        }

        try {
            Claims claims = Jwts.parser()
                    .clockSkewSeconds(CLOCK_SKEW_SECONDS)
                    .clock(() -> Date.from(clock.instant()))
                    .keyLocator(new Locator<Key>() {
                        @Override
                        public Key locate(Header header) {
                            if (!(header instanceof JwsHeader jwsHeader)) {
                                throw invalidToken();
                            }
                            if (!REQUIRED_ALG.equals(jwsHeader.getAlgorithm())) {
                                throw invalidToken();
                            }
                            String kid = jwsHeader.getKeyId();
                            if (kid == null || kid.isBlank()) {
                                throw invalidToken();
                            }
                            return resolvePublicKey(kid);
                        }
                    })
                    .build()
                    .parseSignedClaims(idToken)
                    .getPayload();

            return validateAndExtractIdentity(claims, expectedClientId);
        } catch (ApiException ex) {
            throw ex;
        } catch (JwtException | IllegalArgumentException ex) {
            throw invalidToken();
        }
    }

    private GoogleIdentity validateAndExtractIdentity(Claims claims, String expectedClientId) {
        String issuer = claims.getIssuer();
        if (issuer == null || !VALID_ISSUERS.contains(issuer)) {
            throw invalidToken();
        }

        Set<String> audience = claims.getAudience();
        if (audience == null || !audience.contains(expectedClientId)) {
            throw invalidToken();
        }

        Date expiration = claims.getExpiration();
        if (expiration == null) {
            throw invalidToken();
        }

        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw invalidToken();
        }

        String rawEmail = claims.get("email", String.class);
        if (rawEmail == null || rawEmail.isBlank()) {
            throw invalidToken();
        }

        Object emailVerifiedObj = claims.get("email_verified");
        if (!(emailVerifiedObj instanceof Boolean emailVerified) || !emailVerified) {
            throw invalidToken();
        }

        String name = claims.get("name", String.class);
        String pictureUrl = claims.get("picture", String.class);
        String hd = claims.get("hd", String.class);

        return new GoogleIdentity(
                sub.trim(),
                rawEmail.trim().toLowerCase(Locale.ROOT),
                true,
                name != null ? name.trim() : null,
                pictureUrl != null && !pictureUrl.isBlank() ? pictureUrl.trim() : null,
                hd != null && !hd.isBlank() ? hd.trim() : null
        );
    }

    private RSAPublicKey resolvePublicKey(String kid) {
        Instant now = clock.instant();
        CachedJwks current = this.cachedJwks;

        if (current != null && now.isBefore(current.expiresAt())) {
            RSAPublicKey key = current.keys().get(kid);
            if (key != null) {
                return key;
            }
        }

        synchronized (refreshLock) {
            now = clock.instant();
            current = this.cachedJwks;
            boolean expired = current == null || !now.isBefore(current.expiresAt());

            if (expired && lastFailedRefreshAt != null
                    && now.isBefore(lastFailedRefreshAt.plusSeconds(UNKNOWN_KID_COOLDOWN_SECONDS))) {
                throw invalidToken();
            }

            if (!expired) {
                RSAPublicKey key = current.keys().get(kid);
                if (key != null) {
                    return key;
                }
                if (lastRefreshAttemptAt != null
                        && now.isBefore(lastRefreshAttemptAt.plusSeconds(UNKNOWN_KID_COOLDOWN_SECONDS))) {
                    throw invalidToken();
                }
            }

            lastRefreshAttemptAt = now;
            JwksResponse response;
            Map<String, RSAPublicKey> parsedKeys;
            try {
                response = jwksClient.fetch();
                parsedKeys = parseRsaKeys(response.keys());
            } catch (ApiException ex) {
                lastFailedRefreshAt = now;
                throw ex;
            } catch (Exception ex) {
                lastFailedRefreshAt = now;
                log.warn("Failed to refresh Google JWKS keys: {}", ex.getClass().getSimpleName());
                throw invalidToken();
            }

            lastFailedRefreshAt = null;
            long ttlSeconds = response.maxAgeSeconds() > 0 ? response.maxAgeSeconds() : DEFAULT_CACHE_TTL_SECONDS;
            this.cachedJwks = new CachedJwks(parsedKeys, now.plusSeconds(ttlSeconds));
            RSAPublicKey resolved = parsedKeys.get(kid);
            if (resolved == null) {
                throw invalidToken();
            }
            return resolved;
        }
    }

    private static Map<String, RSAPublicKey> parseRsaKeys(List<Map<String, Object>> jwkList) {
        if (jwkList == null) {
            return Collections.emptyMap();
        }
        Map<String, RSAPublicKey> result = new HashMap<>();
        for (Map<String, Object> jwk : jwkList) {
            if (jwk == null) {
                continue;
            }
            if (!"RSA".equals(jwk.get("kty"))) {
                continue;
            }
            Object kidObj = jwk.get("kid");
            Object nObj = jwk.get("n");
            Object eObj = jwk.get("e");
            if (!(kidObj instanceof String kid) || !(nObj instanceof String n) || !(eObj instanceof String e)) {
                continue;
            }
            try {
                byte[] nBytes = Base64.getUrlDecoder().decode(n);
                byte[] eBytes = Base64.getUrlDecoder().decode(e);
                RSAPublicKeySpec spec = new RSAPublicKeySpec(new BigInteger(1, nBytes), new BigInteger(1, eBytes));
                RSAPublicKey publicKey = (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(spec);
                result.put(kid, publicKey);
            } catch (Exception ignored) {
                // Skip malformed key entry
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static ApiException invalidToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "GOOGLE_TOKEN_INVALID", GENERIC_INVALID_TOKEN_MSG);
    }
}
