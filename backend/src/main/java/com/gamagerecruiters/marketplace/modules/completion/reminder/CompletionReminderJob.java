package com.gamagerecruiters.marketplace.modules.completion.reminder;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Runs the WP08 reminders every 15 minutes (configurable). Off in the "test" profile, and can be switched off with
 * app.completion.reminders.enabled=false. Scheduling itself is enabled application-wide (@EnableScheduling).
 */
@Component
@Profile("!test")
@ConditionalOnProperty(name = "app.completion.reminders.enabled", havingValue = "true", matchIfMissing = true)
public class CompletionReminderJob {

    private final CompletionReminderService reminders;
    private final Clock clock;

    @Autowired
    public CompletionReminderJob(CompletionReminderService reminders) {
        this(reminders, Clock.systemUTC());
    }

    CompletionReminderJob(CompletionReminderService reminders, Clock clock) {
        this.reminders = reminders;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${app.completion.reminders.interval-ms:900000}",
            initialDelayString = "${app.completion.reminders.initial-delay-ms:120000}")
    public void run() {
        reminders.runOnce(clock.instant());
    }
}
