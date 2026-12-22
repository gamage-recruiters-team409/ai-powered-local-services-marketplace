package com.gamagerecruiters.marketplace.modules.moderation.dto;

/**
 * The effective AI-004 classification thresholds, surfaced to the moderation UI so every screen (queue, dashboard,
 * case detail) classifies and labels AI scores against the same configured policy (F8). These are resolved
 * server-side from {@code PlatformSettingsService} (falling back to config defaults) — the frontend must not hardcode
 * its own copies.
 *
 * @param flag     a score at or above this is "flagged"
 * @param highRisk a score at or above this is "high risk"
 */
public record ModerationThresholdsView(double flag, double highRisk) {
}
