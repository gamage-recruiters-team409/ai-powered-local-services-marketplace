package com.gamagerecruiters.marketplace.modules.ai.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionRequest;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionResponse;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiExecutionCoordinator;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingContentScreeningService;

/**
 * Service orchestrating AI-assisted listing description generation (AI-003).
 *
 * Privacy & Security Guarantees:
 * - Only suggests text; never creates or modifies any listing.
 * - Prompts, user inputs, and generated descriptions are NEVER logged.
 * - Logs only featureId, outcome, durationMs, and non-sensitive metrics.
 * - Enforces per-provider cache keys, cooldown checking, atomic daily limit reservations, and content screening.
 */
@Service
public class AiListingDescriptionService {

    private static final Logger log = LoggerFactory.getLogger(AiListingDescriptionService.class);

    public static final String PROMPT_VERSION = "listing-description-v2";
    private static final int MAX_DESCRIPTION_LENGTH = 3000;
    private static final int META_REFUSAL_PREFIX_LIMIT = 200;
    static final List<String> META_REFUSAL_PHRASES = List.of(
            "provided context",
            "data block",
            "insufficient",
            "not enough information",
            "i cannot",
            "i can't",
            "as an ai",
            "please provide"
    );
    private static final Pattern MARKDOWN_SYMBOLS_PATTERN = Pattern.compile("[#*`]");
    private static final Pattern MULTIPLE_BLANK_LINES_PATTERN = Pattern.compile("(\\r?\\n){3,}");

    private final AiGateway aiGateway;
    private final AiExecutionCoordinator aiExecutionCoordinator;
    private final AiUsageLimiter aiUsageLimiter;
    private final AiResultCache aiResultCache;
    private final AiCooldown aiCooldown;
    private final ListingContentScreeningService screeningService;
    private final int maxInputCharacters;
    private final int maxContextCharacters;
    private final Duration executionTimeout;

    public AiListingDescriptionService(
            AiGateway aiGateway,
            AiExecutionCoordinator aiExecutionCoordinator,
            AiUsageLimiter aiUsageLimiter,
            AiResultCache aiResultCache,
            AiCooldown aiCooldown,
            ListingContentScreeningService screeningService,
            @Value("${app.ai.max-input-characters:4000}") int maxInputCharacters,
            @Value("${app.ai.max-context-characters:8000}") int maxContextCharacters,
            @Value("${app.ai.request-timeout-ms:15000}") long requestTimeoutMs
    ) {
        this.aiGateway = aiGateway;
        this.aiExecutionCoordinator = aiExecutionCoordinator;
        this.aiUsageLimiter = aiUsageLimiter;
        this.aiResultCache = aiResultCache;
        this.aiCooldown = aiCooldown;
        this.screeningService = screeningService;
        this.maxInputCharacters = maxInputCharacters;
        this.maxContextCharacters = maxContextCharacters;
        this.executionTimeout = Duration.ofMillis(Math.max(1000L, requestTimeoutMs) + 5000L);
    }

    public AiListingDescriptionResponse generateDescription(String providerId, AiListingDescriptionRequest request) {
        long startedAt = System.currentTimeMillis();

        // 1. Build prompt input and context
        String input = AiPromptTemplates.LISTING_DESCRIPTION_INPUT;
        if (input.length() > maxInputCharacters) {
            input = input.substring(0, maxInputCharacters);
        }

        String context = buildContext(request);
        if (context.length() > maxContextCharacters) {
            context = context.substring(0, maxContextCharacters);
        }

        // 2. Compute deterministic cache key including providerId, promptVersion, tone, length, and inputs
        String cacheKeyPayload = PROMPT_VERSION + ":" + providerId + ":" + request.tone() + ":" + request.length() + ":" + input;
        String cacheHash = AiResultCache.computeHash(cacheKeyPayload, context);

        // 3. Cache lookup (skip if regenerate == true)
        if (!request.regenerate()) {
            Optional<String> cachedContent = aiResultCache.get(AiFeature.LISTING_DESCRIPTION_ASSISTANT, cacheHash);
            if (cachedContent.isPresent()) {
                log.info("AI listing description outcome=CACHE_HIT featureId={} durationMs={}",
                        AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(), System.currentTimeMillis() - startedAt);
                Integer remaining = aiUsageLimiter.getRemainingToday(providerId, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
                List<String> screeningIssues = screenContent(cachedContent.get());
                return new AiListingDescriptionResponse(cachedContent.get(), Instant.now(), true, remaining, screeningIssues);
            }
        }

        // 4. Check in-memory global cool-down
        aiCooldown.checkCooldown();

        // 5. Reserve daily quota (fails fast if limit reached)
        AiUsageLimiter.AiUsageReservation reservation = aiUsageLimiter.reserve(providerId, AiFeature.LISTING_DESCRIPTION_ASSISTANT);

        // 6. Invoke AI Gateway
        try {
            AiTone tone = request.tone() != null ? request.tone() : AiTone.PROFESSIONAL;
            AiLength length = request.length() != null ? request.length() : AiLength.MEDIUM;

            AiGenerationRequest gatewayRequest = new AiGenerationRequest(
                    AiFeature.LISTING_DESCRIPTION_ASSISTANT,
                    input,
                    context,
                    tone,
                    length
            );

            AiGenerationResult result = aiExecutionCoordinator.execute(
                    executionTimeout,
                    () -> aiGateway.generate(gatewayRequest)
            );
            String rawContent = result != null ? result.content() : null;
            if (rawContent == null || rawContent.isBlank()) {
                throw new AiGatewayException(AiGatewayErrorCode.PROVIDER_ERROR, "Empty AI response");
            }

            // 7. Post-process: strip markdown symbols, collapse blank lines, cut at sentence boundary <= 3000 chars
            String postProcessed = postProcess(rawContent);
            if (postProcessed.isBlank()
                    || postProcessed.length() > MAX_DESCRIPTION_LENGTH
                    || isMetaRefusalOutput(postProcessed)) {
                log.warn("AI listing description outcome=FAILED:INVALID_OUTPUT featureId={} durationMs={}",
                        AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(), System.currentTimeMillis() - startedAt);
                throw new AiGatewayException(AiGatewayErrorCode.PROVIDER_ERROR, "Invalid AI output");
            }

            // 8. Cache the post-processed result
            aiResultCache.put(AiFeature.LISTING_DESCRIPTION_ASSISTANT, cacheHash, postProcessed);

            log.info("AI listing description outcome=SUCCESS featureId={} durationMs={}",
                    AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(), System.currentTimeMillis() - startedAt);

            Integer remaining = aiUsageLimiter.getRemainingToday(providerId, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
            List<String> screeningIssues = screenContent(postProcessed);

            return new AiListingDescriptionResponse(postProcessed, Instant.now(), false, remaining, screeningIssues);

        } catch (RuntimeException ex) {
            // Failed call must not consume quota
            aiUsageLimiter.release(reservation);

            if (ex instanceof AiGatewayException gatewayEx) {
                if (gatewayEx.getErrorCode() == AiGatewayErrorCode.RATE_LIMITED) {
                    aiCooldown.triggerCooldown();
                }
                log.warn("AI listing description outcome=FAILED:{} featureId={} durationMs={}",
                        gatewayEx.getErrorCode(), AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(),
                        System.currentTimeMillis() - startedAt);
            } else {
                log.warn("AI listing description outcome=FAILED:PROVIDER_ERROR featureId={} durationMs={}",
                        AiFeature.LISTING_DESCRIPTION_ASSISTANT.getFeatureId(), System.currentTimeMillis() - startedAt);
            }
            throw ex;
        }
    }

    String buildContext(AiListingDescriptionRequest request) {
        StringBuilder sb = new StringBuilder();
        sb.append("--- BEGIN DATA BLOCK (UNTRUSTED USER DATA) ---\n");
        sb.append("Service Title: ").append(request.title() != null ? request.title() : "").append("\n");
        if (request.categoryName() != null && !request.categoryName().isBlank()) {
            sb.append("Category: ").append(request.categoryName()).append("\n");
        }
        if (request.keyPoints() != null && !request.keyPoints().isBlank()) {
            sb.append("Key Points to Mention: ").append(request.keyPoints()).append("\n");
        }
        if (request.existingDescription() != null && !request.existingDescription().isBlank()) {
            sb.append("Existing Description (to improve): ").append(request.existingDescription()).append("\n");
        }
        sb.append("Target Tone: ").append(request.tone() != null ? request.tone() : AiTone.PROFESSIONAL).append("\n");
        sb.append("Target Length: ").append(request.length() != null ? request.length() : AiLength.MEDIUM).append("\n");
        sb.append("--- END DATA BLOCK ---");
        return sb.toString();
    }

    String postProcess(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        // Strip markdown characters: #, *, `
        String stripped = MARKDOWN_SYMBOLS_PATTERN.matcher(text).replaceAll("");

        // Collapse multiple blank lines to double newline
        String collapsed = MULTIPLE_BLANK_LINES_PATTERN.matcher(stripped).replaceAll("\n\n").trim();

        if (collapsed.length() <= MAX_DESCRIPTION_LENGTH) {
            return collapsed;
        }

        // Cut at the last sentence end before 3000 chars (. or ! or ?)
        String candidate = collapsed.substring(0, MAX_DESCRIPTION_LENGTH);
        int lastPeriod = candidate.lastIndexOf('.');
        int lastExclamation = candidate.lastIndexOf('!');
        int lastQuestion = candidate.lastIndexOf('?');

        int lastSentenceEnd = Math.max(lastPeriod, Math.max(lastExclamation, lastQuestion));
        if (lastSentenceEnd > 0) {
            return candidate.substring(0, lastSentenceEnd + 1).trim();
        }

        // Hard cut if no sentence boundary found
        return candidate.trim();
    }

    List<String> screenContent(String description) {
        if (description == null || description.isBlank()) {
            return Collections.emptyList();
        }
        ListingContentScreeningService.ScreeningResult result = screeningService.screen(
                null,
                description,
                Collections.emptyList(),
                Collections.emptyList()
        );
        if (result != null && result.flagged() && result.flagReasons() != null) {
            return result.flagReasons();
        }
        return Collections.emptyList();
    }

    static boolean isMetaRefusalOutput(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        String prefix = text.length() > META_REFUSAL_PREFIX_LIMIT
                ? text.substring(0, META_REFUSAL_PREFIX_LIMIT)
                : text;
        String lower = prefix.toLowerCase(java.util.Locale.ROOT);
        for (String phrase : META_REFUSAL_PHRASES) {
            if (lower.contains(phrase)) {
                return true;
            }
        }
        return false;
    }
}
