package com.gamagerecruiters.marketplace.modules.moderation.ai;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A test {@link Clock} whose instant can be advanced, to drive the model adapter's circuit-breaker timing. */
final class MutableClock extends Clock {

    private Instant instant;
    private final ZoneId zone;

    private MutableClock(Instant start, ZoneId zone) {
        this.instant = start;
        this.zone = zone;
    }

    static MutableClock start() {
        return new MutableClock(Instant.parse("2026-12-01T00:00:00Z"), ZoneOffset.UTC);
    }

    void advance(Duration by) {
        instant = instant.plus(by);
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
        return instant;
    }
}
