package com.gamagerecruiters.marketplace.modules.search.semantic;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitService;

@Component
public class SemanticRateLimiter {

    static final String BUCKET_IP = "semantic-search-ip";
    static final String BUCKET_GLOBAL = "semantic-search-global";
    static final String GLOBAL_KEY = "global";

    private final RateLimitService rateLimitService;
    private final boolean enabled;
    private final int ipMaxRequests;
    private final int ipWindowMinutes;
    private final int globalMaxRequests;
    private final int globalWindowMinutes;

    public SemanticRateLimiter(
            RateLimitService rateLimitService,
            @Value("${app.ai.semantic.rate-limit.enabled:true}") boolean enabled,
            @Value("${app.ai.semantic.rate-limit.max-requests:10}") int ipMaxRequests,
            @Value("${app.ai.semantic.rate-limit.window-minutes:1}") int ipWindowMinutes,
            @Value("${app.ai.semantic.budget.max-requests:120}") int globalMaxRequests,
            @Value("${app.ai.semantic.budget.window-minutes:60}") int globalWindowMinutes
    ) {
        this.rateLimitService = rateLimitService;
        this.enabled = enabled;
        this.ipMaxRequests = ipMaxRequests;
        this.ipWindowMinutes = ipWindowMinutes;
        this.globalMaxRequests = globalMaxRequests;
        this.globalWindowMinutes = globalWindowMinutes;
    }

    public void check(String clientIp) {
        if (!enabled) {
            return;
        }
        String key = clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim();
        rateLimitService.check(BUCKET_IP, key, ipMaxRequests, Duration.ofMinutes(ipWindowMinutes));
        rateLimitService.check(
                BUCKET_GLOBAL, GLOBAL_KEY, globalMaxRequests, Duration.ofMinutes(globalWindowMinutes));
    }
}
