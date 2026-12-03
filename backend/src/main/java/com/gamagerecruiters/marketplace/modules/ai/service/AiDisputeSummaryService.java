package com.gamagerecruiters.marketplace.modules.ai.service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.ai.dto.AiDisputeSummaryResponse;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiExecutionCoordinator;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.dispute.dto.DisputeAiSummaryData;
import com.gamagerecruiters.marketplace.modules.dispute.service.DisputeService;

@Service
public class AiDisputeSummaryService {

    private static final Logger log = LoggerFactory.getLogger(AiDisputeSummaryService.class);
    public static final String PROMPT_VERSION = "dispute-summary-v2";
    private static final int MAX_FREE_TEXT_FIELD_LENGTH = 1500;
    private static final int MAX_OUTPUT_LENGTH = 3000;
    private static final String TRUNCATED_MARKER = " [truncated]";

    private static final DateTimeFormatter DATE_FORMATTER = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH)
            .withZone(ZoneOffset.UTC);

    private static final Map<String, String> EXPLICIT_LABELS = Map.ofEntries(
            Map.entry("POOR_QUALITY", "Poor quality"),
            Map.entry("AWAITING_RESPONSE", "Awaiting response"),
            Map.entry("SERVICE_NOT_DELIVERED", "Service not delivered"),
            Map.entry("NO_SHOW", "No show"),
            Map.entry("PRICING_OR_PAYMENT", "Pricing or payment"),
            Map.entry("PROPERTY_DAMAGE", "Property damage"),
            Map.entry("CONDUCT", "Conduct"),
            Map.entry("OTHER", "Other"),
            Map.entry("CUSTOMER_BEHAVIOUR", "Customer behaviour"),
            Map.entry("NON_PAYMENT", "Non-payment"),
            Map.entry("CUSTOMER", "the customer"),
            Map.entry("PROVIDER", "the provider"),
            Map.entry("ADMIN", "an admin"),
            Map.entry("SYSTEM", "the system"),
            Map.entry("UNDER_REVIEW", "Under review"),
            Map.entry("RESOLVED", "Resolved"),
            Map.entry("APPEALED", "Appealed"),
            Map.entry("RESOLVED_FINAL", "Resolved final"),
            Map.entry("CLOSED", "Closed"),
            Map.entry("OPEN", "Open"),
            Map.entry("REFUND_FULL", "Refund full"),
            Map.entry("REFUND_PARTIAL", "Refund partial"),
            Map.entry("RELEASE_TO_PROVIDER", "Release to provider")
    );

    private final AiGateway aiGateway;
    private final AiExecutionCoordinator aiExecutionCoordinator;
    private final DisputeService disputeService;
    private final AiUsageLimiter aiUsageLimiter;
    private final AiResultCache aiResultCache;
    private final AiCooldown aiCooldown;
    private final int maxInputCharacters;
    private final int maxContextCharacters;
    private final Duration executionTimeout;

    public AiDisputeSummaryService(
            AiGateway aiGateway,
            AiExecutionCoordinator aiExecutionCoordinator,
            DisputeService disputeService,
            AiUsageLimiter aiUsageLimiter,
            AiResultCache aiResultCache,
            AiCooldown aiCooldown,
            @Value("${app.ai.max-input-characters:4000}") int maxInputCharacters,
            @Value("${app.ai.max-context-characters:8000}") int maxContextCharacters,
            @Value("${app.ai.request-timeout-ms:15000}") long requestTimeoutMs
    ) {
        this.aiGateway = aiGateway;
        this.aiExecutionCoordinator = aiExecutionCoordinator;
        this.disputeService = disputeService;
        this.aiUsageLimiter = aiUsageLimiter;
        this.aiResultCache = aiResultCache;
        this.aiCooldown = aiCooldown;
        this.maxInputCharacters = Math.max(100, maxInputCharacters);
        this.maxContextCharacters = Math.max(500, maxContextCharacters);
        this.executionTimeout = Duration.ofMillis(Math.max(1000L, requestTimeoutMs) + 5000L);
    }

    public AiDisputeSummaryResponse summarizeDispute(String disputeId, String actorId, Role actorRole) {
        return summarizeDispute(disputeId, actorId, actorRole, false);
    }

    public AiDisputeSummaryResponse summarizeDispute(String disputeId, String actorId, Role actorRole, boolean regenerate) {
        long startedAt = System.currentTimeMillis();

        // 1. Fetch redacted dispute data; exceptions (403/404) propagate untouched.
        DisputeAiSummaryData data = disputeService.getDisputeForAiSummary(disputeId, actorId, actorRole);

        // 2. Build deterministic prompt and context
        String input = AiPromptTemplates.DISPUTE_SUMMARY_INPUT;
        if (input.length() > maxInputCharacters) {
            input = input.substring(0, maxInputCharacters);
        }

        String context = buildContext(data);

        // 3. Compute deterministic hash for caching (including prompt version)
        String promptAndContextHash = AiResultCache.computeHash(PROMPT_VERSION + ":" + input, context);

        // 4. Cache lookup (skip when regenerate=true)
        if (!regenerate) {
            Optional<AiResultCache.CachedResult> cachedEntry =
                    aiResultCache.getEntry(AiFeature.DISPUTE_SUMMARY, promptAndContextHash);
            if (cachedEntry.isPresent()) {
                log.info("AI dispute summary outcome=CACHE_HIT featureId={} durationMs={}",
                        AiFeature.DISPUTE_SUMMARY.getFeatureId(), System.currentTimeMillis() - startedAt);
                Integer remaining = aiUsageLimiter.getRemainingToday(actorId, AiFeature.DISPUTE_SUMMARY);
                return new AiDisputeSummaryResponse(
                        disputeId,
                        cachedEntry.get().content(),
                        cachedEntry.get().createdAt(),
                        true,
                        remaining
                );
            }
        }

        // 5. Check in-memory global cool-down
        aiCooldown.checkCooldown();

        // 6. Reserve daily quota (fails fast if limit reached)
        AiUsageLimiter.AiUsageReservation reservation = aiUsageLimiter.reserve(actorId, AiFeature.DISPUTE_SUMMARY);

        // 7. Invoke AI Gateway
        try {
            AiGenerationRequest request = new AiGenerationRequest(
                    AiFeature.DISPUTE_SUMMARY,
                    input,
                    context,
                    AiTone.PROFESSIONAL,
                    AiLength.MEDIUM
            );

            AiGenerationResult result = aiExecutionCoordinator.execute(
                    executionTimeout,
                    () -> aiGateway.generate(request)
            );
            String content = result != null ? result.content() : null;
            String finalContent = content != null ? content.trim() : null;
            if (finalContent == null
                    || finalContent.isBlank()
                    || finalContent.length() > MAX_OUTPUT_LENGTH
                    || !AiDisputeSummaryValidator.isValid(finalContent)) {
                log.warn("AI dispute summary outcome=FAILED:INVALID_OUTPUT featureId={} durationMs={}",
                        AiFeature.DISPUTE_SUMMARY.getFeatureId(), System.currentTimeMillis() - startedAt);
                throw new AiGatewayException(AiGatewayErrorCode.PROVIDER_ERROR, "Invalid AI output");
            }

            // Store in cache (exact validated string)
            aiResultCache.put(AiFeature.DISPUTE_SUMMARY, promptAndContextHash, finalContent);
            Instant generatedAt = aiResultCache.getEntry(AiFeature.DISPUTE_SUMMARY, promptAndContextHash)
                    .map(AiResultCache.CachedResult::createdAt)
                    .orElse(Instant.now());

            log.info("AI dispute summary outcome=SUCCESS featureId={} durationMs={}",
                    AiFeature.DISPUTE_SUMMARY.getFeatureId(), System.currentTimeMillis() - startedAt);

            Integer remaining = aiUsageLimiter.getRemainingToday(actorId, AiFeature.DISPUTE_SUMMARY);
            return new AiDisputeSummaryResponse(disputeId, finalContent, generatedAt, false, remaining);

        } catch (RuntimeException ex) {
            // Failed call must not consume quota
            aiUsageLimiter.release(reservation);

            if (ex instanceof AiGatewayException gatewayEx) {
                if (gatewayEx.getErrorCode() == AiGatewayErrorCode.RATE_LIMITED) {
                    aiCooldown.triggerCooldown();
                }
                log.warn("AI dispute summary outcome=FAILED:{} featureId={} durationMs={}",
                        gatewayEx.getErrorCode(), AiFeature.DISPUTE_SUMMARY.getFeatureId(),
                        System.currentTimeMillis() - startedAt);
            } else {
                log.warn("AI dispute summary outcome=FAILED:PROVIDER_ERROR featureId={} durationMs={}",
                        AiFeature.DISPUTE_SUMMARY.getFeatureId(), System.currentTimeMillis() - startedAt);
            }
            throw ex;
        }
    }

    String buildContext(DisputeAiSummaryData data) {
        StringBuilder sb = new StringBuilder();
        sb.append("Dispute ID: ").append(data.id()).append("\n");
        sb.append("Status: ").append(humanize(data.status())).append("\n");
        sb.append("Category: ").append(humanize(data.category())).append("\n");
        sb.append("Raised by: ").append(humanize(data.raisedBy())).append("\n");

        sb.append("Raiser description: ")
                .append(capText(data.raiserDescription()))
                .append("\n");

        String responseText = (data.otherPartyResponse() != null && !data.otherPartyResponse().isBlank())
                ? capText(data.otherPartyResponse())
                : "The other party has not responded";
        sb.append("Other party response: ").append(responseText).append("\n");

        sb.append("Evidence submitted: ");
        if (data.evidence() == null || data.evidence().isEmpty()) {
            sb.append("None submitted\n");
        } else {
            List<String> evidenceLines = new ArrayList<>();
            for (DisputeAiSummaryData.EvidenceItem item : data.evidence()) {
                evidenceLines.add(item.fileName() + " (" + item.type() + ")");
            }
            sb.append(String.join(", ", evidenceLines)).append("\n");
        }

        if (data.decision() != null) {
            sb.append("Original decision: Action=").append(humanize(data.decision().action()))
                    .append(", CustomerRefundPercent=").append(data.decision().customerRefundPercent())
                    .append("%, ProviderPenaltyApplied=").append(data.decision().providerPenaltyApplied())
                    .append("\n");
        }

        if (data.appeal() != null && data.appeal().outcome() != null
                && data.appeal().outcome() != com.gamagerecruiters.marketplace.modules.dispute.dto.AppealStatus.NOT_AVAILABLE) {
            sb.append("Appeal: Outcome=").append(humanize(data.appeal().outcome()));
            if (data.appeal().finalDecision() != null) {
                sb.append(", FinalAction=").append(humanize(data.appeal().finalDecision().action()))
                        .append(", FinalCustomerRefundPercent=").append(data.appeal().finalDecision().customerRefundPercent())
                        .append("%, FinalProviderPenaltyApplied=").append(data.appeal().finalDecision().providerPenaltyApplied());
            }
            if (data.appeal().finalStatus() != null) {
                sb.append(", FinalStatus=").append(humanize(data.appeal().finalStatus()));
            }
            sb.append("\n");
        }

        // Timeline history (if context exceeds max, drop oldest history items first)
        List<DisputeAiSummaryData.HistoryItem> history = data.statusHistory() != null
                ? new ArrayList<>(data.statusHistory())
                : Collections.emptyList();

        String historySection = formatHistory(history);
        String baseContext = sb.toString();

        if ((baseContext.length() + historySection.length()) <= maxContextCharacters) {
            return baseContext + historySection;
        }

        // Drop oldest history items until it fits
        while (!history.isEmpty() && (baseContext.length() + formatHistory(history).length()) > maxContextCharacters) {
            history.remove(0); // Drop oldest
        }

        String finalHistory = formatHistory(history);
        String full = baseContext + finalHistory;
        if (full.length() > maxContextCharacters) {
            int cutoff = Math.max(0, maxContextCharacters - TRUNCATED_MARKER.length());
            return full.substring(0, cutoff) + TRUNCATED_MARKER;
        }
        return full;
    }

    private static String formatHistory(List<DisputeAiSummaryData.HistoryItem> history) {
        if (history.isEmpty()) {
            return "Status timeline: None\n";
        }
        StringBuilder sb = new StringBuilder("Status timeline:\n");
        for (DisputeAiSummaryData.HistoryItem item : history) {
            String formattedDate = item.at() != null ? DATE_FORMATTER.format(item.at()) : "Unknown date";
            sb.append("- ").append(humanize(item.status()))
                    .append(" at ").append(formattedDate)
                    .append(" by ").append(humanize(item.role()))
                    .append("\n");
        }
        return sb.toString();
    }

    static String humanize(Object enumObj) {
        if (enumObj == null) {
            return "";
        }
        String name = enumObj.toString().trim();
        if (name.isEmpty()) {
            return "";
        }
        if (EXPLICIT_LABELS.containsKey(name)) {
            return EXPLICIT_LABELS.get(name);
        }
        String replaced = name.replace('_', ' ').trim().toLowerCase(Locale.ENGLISH);
        if (replaced.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(replaced.charAt(0)) + replaced.substring(1);
    }

    private static String capText(String text) {
        if (text == null) {
            return "";
        }
        if (text.length() <= MAX_FREE_TEXT_FIELD_LENGTH) {
            return text;
        }
        int keep = Math.max(0, MAX_FREE_TEXT_FIELD_LENGTH - TRUNCATED_MARKER.length());
        return text.substring(0, keep) + TRUNCATED_MARKER;
    }
}
