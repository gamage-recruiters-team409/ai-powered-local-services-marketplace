package com.gamagerecruiters.marketplace.modules.ai.dto;

/**
 * Optional request body for AI-assisted dispute summary generation (AI-005).
 */
public record AiDisputeSummaryRequest(boolean regenerate) {
}
