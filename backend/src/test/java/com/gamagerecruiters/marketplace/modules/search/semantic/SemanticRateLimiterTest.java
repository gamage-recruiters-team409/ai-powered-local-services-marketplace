package com.gamagerecruiters.marketplace.modules.search.semantic;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitService;

class SemanticRateLimiterTest {

    @Test
    void checksPerIpAndGlobalBudgets() {
        RateLimitService rateLimitService = mock(RateLimitService.class);
        SemanticRateLimiter limiter = new SemanticRateLimiter(
                rateLimitService, true, 10, 1, 120, 60);

        limiter.check("203.0.113.5");

        verify(rateLimitService).check(
                SemanticRateLimiter.BUCKET_IP, "203.0.113.5", 10, Duration.ofMinutes(1));
        verify(rateLimitService).check(
                SemanticRateLimiter.BUCKET_GLOBAL, SemanticRateLimiter.GLOBAL_KEY, 120, Duration.ofMinutes(60));
    }

    @Test
    void usesUnknownKeyWhenAddressIsMissing() {
        RateLimitService rateLimitService = mock(RateLimitService.class);
        SemanticRateLimiter limiter = new SemanticRateLimiter(
                rateLimitService, true, 10, 1, 120, 60);

        limiter.check("  ");

        verify(rateLimitService).check(
                SemanticRateLimiter.BUCKET_IP, "unknown", 10, Duration.ofMinutes(1));
    }

    @Test
    void skipsChecksWhenDisabled() {
        RateLimitService rateLimitService = mock(RateLimitService.class);
        SemanticRateLimiter limiter = new SemanticRateLimiter(
                rateLimitService, false, 10, 1, 120, 60);

        limiter.check("203.0.113.5");

        verifyNoInteractions(rateLimitService);
    }
}
