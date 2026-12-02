package com.gamagerecruiters.marketplace.modules.completion.photo;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Resolves completion photo uploads that did not finish (PR #89 F3): every 10 minutes (configurable), up to 50 per
 * run. Off in the "test" profile, and can be switched off with app.completion.photo-cleanup.enabled=false.
 * Scheduling itself is enabled application-wide (@EnableScheduling).
 */
@Component
@Profile("!test")
@ConditionalOnProperty(name = "app.completion.photo-cleanup.enabled", havingValue = "true", matchIfMissing = true)
public class CompletionPhotoCleanupJob {

    static final int BATCH_SIZE = 50;

    private final CompletionPhotoService photoService;
    private final Clock clock;

    @Autowired
    public CompletionPhotoCleanupJob(CompletionPhotoService photoService) {
        this(photoService, Clock.systemUTC());
    }

    CompletionPhotoCleanupJob(CompletionPhotoService photoService, Clock clock) {
        this.photoService = photoService;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${app.completion.photo-cleanup.interval-ms:600000}",
            initialDelayString = "${app.completion.photo-cleanup.initial-delay-ms:180000}")
    public void run() {
        photoService.cleanUp(clock.instant(), BATCH_SIZE);
    }
}
