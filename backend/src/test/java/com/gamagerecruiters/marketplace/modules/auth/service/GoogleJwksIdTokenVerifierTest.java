package com.gamagerecruiters.marketplace.modules.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.service.GoogleIdTokenVerifier.GoogleIdentity;
import com.gamagerecruiters.marketplace.modules.auth.service.GoogleJwksIdTokenVerifier.JwksResponse;

import io.jsonwebtoken.Jwts;

class GoogleJwksIdTokenVerifierTest {

    private static final String CLIENT_ID = "client-123.apps.googleusercontent.com";
    private static final String KID = "kid-1";
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    private static KeyPair keyPair;
    private static KeyPair otherKeyPair;

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> instant;
        private final ZoneId zone;

        private MutableClock(Instant instant) {
            this(new AtomicReference<>(instant), ZoneOffset.UTC);
        }

        private MutableClock(AtomicReference<Instant> instant, ZoneId zone) {
            this.instant = instant;
            this.zone = zone;
        }

        @Override
        public ZoneId getZone() {
            return zone;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return new MutableClock(instant, zone);
        }

        @Override
        public Instant instant() {
            return instant.get();
        }

        private void advanceSeconds(long seconds) {
            instant.updateAndGet(now -> now.plusSeconds(seconds));
        }
    }

    @BeforeAll
    static void generateKeys() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        keyPair = gen.generateKeyPair();
        otherKeyPair = gen.generateKeyPair();
    }

    private static Map<String, Object> toJwk(String kid, RSAPublicKey pub) {
        return Map.of(
                "kty", "RSA",
                "kid", kid,
                "n", Base64.getUrlEncoder().withoutPadding().encodeToString(pub.getModulus().toByteArray()),
                "e", Base64.getUrlEncoder().withoutPadding().encodeToString(pub.getPublicExponent().toByteArray())
        );
    }

    private static GoogleJwksIdTokenVerifier verifierWithKey(Clock clock, AtomicInteger fetchCount) {
        return new GoogleJwksIdTokenVerifier(
                () -> {
                    fetchCount.incrementAndGet();
                    return new JwksResponse(List.of(toJwk(KID, (RSAPublicKey) keyPair.getPublic())), 3600L);
                },
                clock
        );
    }

    private static String signToken(
            KeyPair kp,
            String kid,
            String iss,
            String aud,
            Instant exp,
            String sub,
            String email,
            Boolean emailVerified
    ) {
        var builder = Jwts.builder()
                .header().keyId(kid).and()
                .issuer(iss)
                .subject(sub)
                .audience().add(aud).and()
                .expiration(Date.from(exp))
                .claim("email", email)
                .claim("name", "Jane Doe");
        if (emailVerified != null) {
            builder.claim("email_verified", emailVerified);
        }
        return builder.signWith(kp.getPrivate(), Jwts.SIG.RS256).compact();
    }

    @Test
    @DisplayName("Valid RS256 Google ID token is accepted")
    void validTokenAccepted() {
        AtomicInteger fetches = new AtomicInteger();
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), fetches);

        String token = signToken(
                keyPair, KID, "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "User@Example.com", true
        );

        GoogleIdentity identity = verifier.verify(token, CLIENT_ID);
        assertEquals("sub-1", identity.sub());
        assertEquals("user@example.com", identity.email());
        assertTrue(identity.emailVerified());
        assertEquals("Jane Doe", identity.name());
        assertEquals(1, fetches.get());
    }

    @Test
    @DisplayName("Wrong audience is rejected with 401 GOOGLE_TOKEN_INVALID")
    void wrongAudienceRejected() {
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), new AtomicInteger());
        String token = signToken(
                keyPair, KID, "https://accounts.google.com", "other-client",
                NOW.plusSeconds(300), "sub-1", "user@example.com", true
        );

        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GOOGLE_TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    @DisplayName("Wrong issuer is rejected with 401 GOOGLE_TOKEN_INVALID")
    void wrongIssuerRejected() {
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), new AtomicInteger());
        String token = signToken(
                keyPair, KID, "https://evil.example.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "user@example.com", true
        );

        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GOOGLE_TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    @DisplayName("Expired token beyond clock skew is rejected with 401 GOOGLE_TOKEN_INVALID")
    void expiredTokenRejected() {
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), new AtomicInteger());
        String token = signToken(
                keyPair, KID, "accounts.google.com", CLIENT_ID,
                NOW.minusSeconds(120), "sub-1", "user@example.com", true
        );

        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GOOGLE_TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    @DisplayName("email_verified=false is rejected with 401 GOOGLE_TOKEN_INVALID")
    void unverifiedEmailRejected() {
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), new AtomicInteger());
        String token = signToken(
                keyPair, KID, "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "user@example.com", false
        );

        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GOOGLE_TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    @DisplayName("Bad signature is rejected with 401 GOOGLE_TOKEN_INVALID")
    void badSignatureRejected() {
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), new AtomicInteger());
        String token = signToken(
                otherKeyPair, KID, "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "user@example.com", true
        );

        ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(HttpStatus.UNAUTHORIZED, ex.getStatus());
        assertEquals("GOOGLE_TOKEN_INVALID", ex.getErrorCode());
    }

    @Test
    @DisplayName("Unknown kid refreshes at most once per minute")
    void unknownKidRespectsCooldown() {
        AtomicInteger fetches = new AtomicInteger();
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), fetches);

        String valid = signToken(
                keyPair, KID, "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "user@example.com", true
        );
        verifier.verify(valid, CLIENT_ID);
        assertEquals(1, fetches.get());

        String unknownKid = signToken(
                keyPair, "unknown-kid", "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "user@example.com", true
        );
        assertThrows(ApiException.class, () -> verifier.verify(unknownKid, CLIENT_ID));
        assertThrows(ApiException.class, () -> verifier.verify(unknownKid, CLIENT_ID));
        assertEquals(1, fetches.get());
    }

    @Test
    @DisplayName("Failed JWKS refresh is not retried until the cooldown expires")
    void failedJwksRefreshRespectsCooldown() {
        AtomicInteger fetches = new AtomicInteger();
        MutableClock clock = new MutableClock(NOW);
        GoogleJwksIdTokenVerifier verifier = new GoogleJwksIdTokenVerifier(
                () -> {
                    fetches.incrementAndGet();
                    throw new IllegalStateException("JWKS unavailable");
                },
                clock
        );
        String token = signToken(
                keyPair, KID, "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-1", "user@example.com", true
        );

        assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(1, fetches.get());

        clock.advanceSeconds(59);
        assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(1, fetches.get());

        clock.advanceSeconds(1);
        assertThrows(ApiException.class, () -> verifier.verify(token, CLIENT_ID));
        assertEquals(2, fetches.get());
    }

    @Test
    @DisplayName("Extracts hd claim into hostedDomain when present and null when absent")
    void extractsHostedDomainWhenPresentAndNullWhenAbsent() {
        GoogleJwksIdTokenVerifier verifier = verifierWithKey(Clock.fixed(NOW, ZoneOffset.UTC), new AtomicInteger());

        String tokenWithoutHd = signToken(
                keyPair, KID, "https://accounts.google.com", CLIENT_ID,
                NOW.plusSeconds(300), "sub-no-hd", "user@gmail.com", true
        );
        org.junit.jupiter.api.Assertions.assertNull(verifier.verify(tokenWithoutHd, CLIENT_ID).hostedDomain());

        String tokenWithHd = io.jsonwebtoken.Jwts.builder()
                .header().keyId(KID).and()
                .issuer("https://accounts.google.com")
                .audience().add(CLIENT_ID).and()
                .subject("sub-with-hd")
                .claim("email", "user@acme.com")
                .claim("email_verified", true)
                .claim("hd", "acme.com")
                .expiration(java.util.Date.from(NOW.plusSeconds(300)))
                .signWith(keyPair.getPrivate(), io.jsonwebtoken.Jwts.SIG.RS256)
                .compact();
        assertEquals("acme.com", verifier.verify(tokenWithHd, CLIENT_ID).hostedDomain());
    }
}
