package com.gamagerecruiters.marketplace.modules.ai.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionRequest;
import com.gamagerecruiters.marketplace.modules.ai.dto.AiListingDescriptionResponse;
import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiLength;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiTone;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingContentScreeningService;

@ExtendWith(MockitoExtension.class)
class AiListingDescriptionServiceTest {

    private static final String PROVIDER_ID = "prov-001";
    private static final String OTHER_PROVIDER_ID = "prov-002";

    @Mock
    private AiGateway aiGateway;

    @Mock
    private AiUsageLimiter aiUsageLimiter;

    @Mock
    private AiResultCache aiResultCache;

    @Mock
    private AiCooldown aiCooldown;

    @Mock
    private ListingContentScreeningService screeningService;

    private AiListingDescriptionService service;

    @BeforeEach
    void setUp() {
        service = new AiListingDescriptionService(
                aiGateway,
                com.gamagerecruiters.marketplace.modules.ai.gateway.AiExecutionCoordinator.withDefaultConcurrency(),
                aiUsageLimiter,
                aiResultCache,
                aiCooldown,
                screeningService,
                4000,
                8000,
                15000L
        );
    }

    private AiListingDescriptionRequest sampleRequest(boolean regenerate) {
        return new AiListingDescriptionRequest(
                "Professional AC Repair and Servicing",
                "Appliance Repair",
                "Fast diagnosis, genuine spare parts, Colombo and suburbs",
                "We fix air conditioners quickly and reliably.",
                AiTone.PROFESSIONAL,
                AiLength.MEDIUM,
                regenerate
        );
    }

    @Test
    @DisplayName("Success: calls gateway with LISTING_DESCRIPTION_ASSISTANT, strips markdown, reserves quota, and caches result")
    void shouldGenerateDescriptionSuccessfully() {
        AiListingDescriptionRequest request = sampleRequest(false);

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiUsageLimiter.getRemainingToday(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT)).thenReturn(4);

        String generatedRaw = "### Welcome to Our Service!\n\nWe provide **top quality** AC repair with `guaranteed` satisfaction.\nContact our team today.";
        AiGenerationResult gatewayResult = new AiGenerationResult(
                generatedRaw,
                AiFeature.LISTING_DESCRIPTION_ASSISTANT,
                "test-provider",
                "test-model"
        );
        when(aiGateway.generate(any(AiGenerationRequest.class))).thenReturn(gatewayResult);
        when(screeningService.screen(any(), any(), any(), any()))
                .thenReturn(new ListingContentScreeningService.ScreeningResult(false, List.of()));

        AiListingDescriptionResponse response = service.generateDescription(PROVIDER_ID, request);

        assertNotNull(response);
        assertFalse(response.cached());
        assertTrue(response.advisory());
        assertEquals(4, response.remainingToday());
        assertTrue(response.screeningIssues().isEmpty());

        // Check markdown symbols #, *, ` stripped
        assertFalse(response.description().contains("#"));
        assertFalse(response.description().contains("*"));
        assertFalse(response.description().contains("`"));
        assertTrue(response.description().contains("Welcome to Our Service!"));
        assertTrue(response.description().contains("top quality"));
        assertTrue(response.description().contains("guaranteed"));

        // Verify gateway request parameters
        ArgumentCaptor<AiGenerationRequest> captor = ArgumentCaptor.forClass(AiGenerationRequest.class);
        verify(aiGateway).generate(captor.capture());
        AiGenerationRequest req = captor.getValue();
        assertEquals(AiFeature.LISTING_DESCRIPTION_ASSISTANT, req.feature());
        assertEquals(AiTone.PROFESSIONAL, req.tone());
        assertEquals(AiLength.MEDIUM, req.length());
        assertTrue(req.context().contains("Service Title: Professional AC Repair and Servicing"));
        assertTrue(req.context().contains("Category: Appliance Repair"));

        // Verify quota reserved and cache saved
        verify(aiUsageLimiter).reserve(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiResultCache).put(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any(), eq(response.description()));
    }

    @Test
    @DisplayName("Cache hit: returns cached description without invoking gateway or reserving quota")
    void shouldReturnCachedDescriptionOnHit() {
        AiListingDescriptionRequest request = sampleRequest(false);
        String cachedText = "Cached description for AC repair.";

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.of(cachedText));
        when(aiUsageLimiter.getRemainingToday(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT)).thenReturn(5);
        when(screeningService.screen(any(), any(), any(), any()))
                .thenReturn(new ListingContentScreeningService.ScreeningResult(false, List.of()));

        AiListingDescriptionResponse response = service.generateDescription(PROVIDER_ID, request);

        assertNotNull(response);
        assertTrue(response.cached());
        assertEquals(cachedText, response.description());
        assertEquals(5, response.remainingToday());

        verify(aiGateway, never()).generate(any());
        verify(aiUsageLimiter, never()).reserve(any(), any());
    }

    @Test
    @DisplayName("Regenerate bypasses cache, invokes gateway, and consumes quota")
    void shouldBypassCacheOnRegenerate() {
        AiListingDescriptionRequest request = sampleRequest(true);

        when(aiUsageLimiter.getRemainingToday(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT)).thenReturn(3);
        when(aiGateway.generate(any())).thenReturn(new AiGenerationResult(
                "Freshly regenerated AC repair text.",
                AiFeature.LISTING_DESCRIPTION_ASSISTANT,
                "test-provider",
                "test-model"
        ));
        when(screeningService.screen(any(), any(), any(), any()))
                .thenReturn(new ListingContentScreeningService.ScreeningResult(false, List.of()));

        AiListingDescriptionResponse response = service.generateDescription(PROVIDER_ID, request);

        assertNotNull(response);
        assertFalse(response.cached());
        assertEquals("Freshly regenerated AC repair text.", response.description());

        // Cache get should NEVER be called when regenerate=true
        verify(aiResultCache, never()).get(any(), any());
        verify(aiUsageLimiter).reserve(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiGateway).generate(any());
    }

    @Test
    @DisplayName("Gateway failure releases quota and does not cache")
    void shouldReleaseQuotaOnGatewayFailure() {
        AiListingDescriptionRequest request = sampleRequest(false);

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiGateway.generate(any())).thenThrow(new AiGatewayException(AiGatewayErrorCode.UNAVAILABLE, "Provider down"));

        AiGatewayException ex = assertThrows(AiGatewayException.class,
                () -> service.generateDescription(PROVIDER_ID, request));

        assertEquals(AiGatewayErrorCode.UNAVAILABLE, ex.getErrorCode());
        verify(aiUsageLimiter).reserve(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiUsageLimiter).release(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiResultCache, never()).put(any(), any(), any());
    }

    @Test
    @DisplayName("TIMEOUT gateway error releases quota, does not cache, and propagates AI_UNAVAILABLE")
    void shouldReleaseQuotaAndAvoidCachingWhenGatewayTimesOut() {
        AiListingDescriptionRequest request = sampleRequest(false);

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiGateway.generate(any()))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.TIMEOUT, "AI generation timed out"));

        AiGatewayException ex = assertThrows(AiGatewayException.class,
                () -> service.generateDescription(PROVIDER_ID, request));

        assertEquals(AiGatewayErrorCode.TIMEOUT, ex.getErrorCode());
        verify(aiUsageLimiter).reserve(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiUsageLimiter).release(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiResultCache, never()).put(any(), any(), any());
    }

    @Test
    @DisplayName("RATE_LIMITED from gateway triggers cooldown and releases quota")
    void shouldTriggerCooldownOnRateLimit() {
        AiListingDescriptionRequest request = sampleRequest(false);

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiGateway.generate(any())).thenThrow(new AiGatewayException(AiGatewayErrorCode.RATE_LIMITED, "Rate limited"));

        assertThrows(AiGatewayException.class, () -> service.generateDescription(PROVIDER_ID, request));

        verify(aiCooldown).triggerCooldown();
        verify(aiUsageLimiter).release(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
    }

    @Test
    @DisplayName("Daily limit reached throws AiLimitReachedException before gateway call")
    void shouldFailWhenDailyLimitReached() {
        AiListingDescriptionRequest request = sampleRequest(false);

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        org.mockito.Mockito.doThrow(new AiLimitReachedException("Limit reached", 3600))
                .when(aiUsageLimiter).reserve(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);

        assertThrows(AiLimitReachedException.class, () -> service.generateDescription(PROVIDER_ID, request));

        verify(aiGateway, never()).generate(any());
    }

    @Test
    @DisplayName("Post-processing: cuts at sentence boundary before 3000 chars")
    void shouldCutAtSentenceBoundaryWhenExceeding3000Chars() {
        StringBuilder sb = new StringBuilder();
        // Create 2900 chars of sentence 1
        sb.append("A".repeat(2900)).append(". ");
        // Sentence 2 crosses 3000 chars boundary
        sb.append("This is an extra sentence that pushes the total length over three thousand characters.").append(". ");
        sb.append("Sentence 3 is completely beyond 3000 characters.");

        String processed = service.postProcess(sb.toString());

        assertTrue(processed.length() <= 3000);
        assertTrue(processed.endsWith("."));
        assertFalse(processed.contains("Sentence 3"));
    }

    @Test
    @DisplayName("Screening issues: flags phone numbers or external links without blocking response")
    void shouldReportScreeningIssuesWhenDetected() {
        AiListingDescriptionRequest request = sampleRequest(false);

        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiGateway.generate(any())).thenReturn(new AiGenerationResult(
                "Call us at 0771234567 or visit https://example.com for bookings.",
                AiFeature.LISTING_DESCRIPTION_ASSISTANT,
                "test-provider",
                "test-model"
        ));
        when(screeningService.screen(any(), any(), any(), any())).thenReturn(
                new ListingContentScreeningService.ScreeningResult(true, List.of(
                        "PHONE_NUMBER_DETECTED: Listing content appears to include a phone number",
                        "EXTERNAL_LINK_DETECTED: Listing content appears to include an external URL"
                ))
        );

        AiListingDescriptionResponse response = service.generateDescription(PROVIDER_ID, request);

        assertNotNull(response);
        assertEquals(2, response.screeningIssues().size());
        assertTrue(response.screeningIssues().get(0).contains("PHONE_NUMBER_DETECTED"));
        assertTrue(response.screeningIssues().get(1).contains("EXTERNAL_LINK_DETECTED"));
    }

    @Test
    @DisplayName("Cache key isolation: different provider IDs produce different cache hashes for identical input")
    void shouldIsolateCacheKeysPerProvider() {
        AiListingDescriptionRequest request = sampleRequest(false);
        String input = AiPromptTemplates.LISTING_DESCRIPTION_INPUT;
        String context = service.buildContext(request);

        String payload1 = AiListingDescriptionService.PROMPT_VERSION + ":" + PROVIDER_ID + ":" + request.tone() + ":" + request.length() + ":" + input;
        String hash1 = AiResultCache.computeHash(payload1, context);

        String payload2 = AiListingDescriptionService.PROMPT_VERSION + ":" + OTHER_PROVIDER_ID + ":" + request.tone() + ":" + request.length() + ":" + input;
        String hash2 = AiResultCache.computeHash(payload2, context);

        assertNotEquals(hash1, hash2);
    }

    @Test
    @DisplayName("Empty keyPoints still sends title/category and prompt contains no-meta-text and no-invented-facts rules")
    void emptyKeyPointsSendsTitleCategoryAndRules() {
        AiListingDescriptionRequest request = new AiListingDescriptionRequest(
                "Plumbing Repair", "Home Services", "   ", null, AiTone.PROFESSIONAL, AiLength.MEDIUM, false
        );
        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiGateway.generate(any())).thenReturn(new AiGenerationResult(
                "Reliable plumbing repair for homes with clear communication and professional care.",
                AiFeature.LISTING_DESCRIPTION_ASSISTANT, "test-provider", "test-model"
        ));
        when(screeningService.screen(any(), any(), any(), any()))
                .thenReturn(new ListingContentScreeningService.ScreeningResult(false, List.of()));

        AiListingDescriptionResponse response = service.generateDescription(PROVIDER_ID, request);
        assertNotNull(response);

        org.mockito.ArgumentCaptor<AiGenerationRequest> captor = org.mockito.ArgumentCaptor.forClass(AiGenerationRequest.class);
        verify(aiGateway).generate(captor.capture());
        assertTrue(captor.getValue().input().contains("Key points are optional"));
        assertTrue(captor.getValue().input().contains("Do NOT invent years of experience"));
        assertTrue(captor.getValue().context().contains("Plumbing Repair"));
        assertTrue(captor.getValue().context().contains("Home Services"));
    }

    @Test
    @DisplayName("Meta/refusal outputs are rejected, release quota, and are not cached")
    void metaRefusalOutputsRejectedAndReleaseQuota() {
        AiListingDescriptionRequest request = sampleRequest(false);
        when(aiResultCache.get(eq(AiFeature.LISTING_DESCRIPTION_ASSISTANT), any())).thenReturn(Optional.empty());
        when(aiGateway.generate(any())).thenReturn(new AiGenerationResult(
                "The provided context is insufficient to generate a complete service listing description.",
                AiFeature.LISTING_DESCRIPTION_ASSISTANT, "test-provider", "test-model"
        ));

        AiGatewayException ex = assertThrows(
                AiGatewayException.class,
                () -> service.generateDescription(PROVIDER_ID, request)
        );
        assertEquals(AiGatewayErrorCode.PROVIDER_ERROR, ex.getErrorCode());
        verify(aiUsageLimiter).release(PROVIDER_ID, AiFeature.LISTING_DESCRIPTION_ASSISTANT);
        verify(aiResultCache, never()).put(any(), any(), any());
    }

    @Test
    @DisplayName("Normal description containing 'insufficient' late in text (>200 chars) passes")
    void normalDescriptionWithLateInsufficientPasses() {
        String prefix = "A".repeat(210) + " ";
        assertFalse(AiListingDescriptionService.isMetaRefusalOutput(prefix + "We fix insufficient water pressure quickly."));
    }
}
