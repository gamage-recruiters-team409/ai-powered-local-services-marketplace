package com.gamagerecruiters.marketplace.modules.ai.service;

import java.util.concurrent.atomic.AtomicLong;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;

/**
 * Stop-gap in-memory global cool-down: after an AiGatewayException with RATE_LIMITED,
 * blocks new AI calls for app.ai.rate-limit-cooldown-seconds (default 60; 0 disables)
 * and fails fast with AI_LIMIT_REACHED and a Retry-After value.
 *
 * This component is self-contained and can be removed if the gateway adds equivalent handling.
 */
@Component
public class AiCooldown {

    private final long cooldownSeconds;
    private final AtomicLong cooldownUntilMs = new AtomicLong(0);

    public AiCooldown(@Value("${app.ai.rate-limit-cooldown-seconds:60}") long cooldownSeconds) {
        this.cooldownSeconds = Math.max(0, cooldownSeconds);
    }

    /**
     * Checks if the cool-down period is active.
     * Throws AiLimitReachedException if cool-down is active, failing fast before gateway invocation.
     */
    public void checkCooldown() {
        if (cooldownSeconds <= 0) {
            return;
        }
        long until = cooldownUntilMs.get();
        long now = System.currentTimeMillis();
        if (until > now) {
            long remainingSeconds = Math.max(1, (until - now + 999) / 1000);
            throw new AiLimitReachedException("AI service is temporarily rate limited. Cooldown active.", remainingSeconds);
        }
    }

    /**
     * Triggers the global cool-down period upon receiving RATE_LIMITED from the AI provider gateway.
     */
    public void triggerCooldown() {
        if (cooldownSeconds > 0) {
            cooldownUntilMs.set(System.currentTimeMillis() + (cooldownSeconds * 1000L));
        }
    }

    public boolean isActive() {
        return cooldownSeconds > 0 && cooldownUntilMs.get() > System.currentTimeMillis();
    }

    public long getCooldownSeconds() {
        return cooldownSeconds;
    }
}
