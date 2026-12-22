package com.gamagerecruiters.marketplace.modules.ai.exception;

public class AiLimitReachedException extends RuntimeException {

    private final long retryAfterSeconds;

    public AiLimitReachedException(String message, long retryAfterSeconds) {
        super(message);
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
