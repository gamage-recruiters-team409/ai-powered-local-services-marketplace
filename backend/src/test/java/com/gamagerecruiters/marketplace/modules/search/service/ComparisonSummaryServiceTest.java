package com.gamagerecruiters.marketplace.modules.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiExecutionCoordinator;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiFeature;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileActivityStatus;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.search.dto.ComparisonSummaryRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.ComparisonSummaryResponse;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;

class ComparisonSummaryServiceTest {

    private ListingService listingService;
    private ProviderProfileRepository profileRepository;
    private ProviderVerificationRepository verificationRepository;
    private AiGateway aiGateway;
    private ComparisonSummaryService service;

    @BeforeEach
    void setUp() {
        listingService = mock(ListingService.class);
        profileRepository = mock(ProviderProfileRepository.class);
        verificationRepository = mock(ProviderVerificationRepository.class);
        aiGateway = mock(AiGateway.class);
        service = new ComparisonSummaryService(
                listingService,
                profileRepository,
                verificationRepository,
                aiGateway,
                new ComparisonPromptBuilder(new ObjectMapper()),
                5);
    }

    @Test
    @DisplayName("Rejects fewer than two or more than three unique listing ids")
    void rejectsInvalidIdCardinality() {
        assertBadRequest(new ComparisonSummaryRequest(List.of("one")));
        assertBadRequest(new ComparisonSummaryRequest(List.of("one", "two", "three", "four")));
        assertBadRequest(new ComparisonSummaryRequest(List.of("one", "one")));
        assertBadRequest(new ComparisonSummaryRequest(List.of("one", " ")));
        assertBadRequest(new ComparisonSummaryRequest(Arrays.asList("one", null)));
        assertBadRequest(new ComparisonSummaryRequest(null));

        verifyNoInteractions(listingService, profileRepository, verificationRepository, aiGateway);
    }

    @Test
    @DisplayName("Generates a sanitized AI summary from approved public providers")
    void generatesSanitizedSummary() {
        stubApprovedProviders();
        when(aiGateway.generate(any(AiGenerationRequest.class))).thenReturn(new AiGenerationResult(
                "  **Ada** offers the best value.  ",
                AiFeature.COMPARISON_SUMMARY,
                "gemini",
                "test-model"));

        ComparisonSummaryResponse response = service.summarize(
                new ComparisonSummaryRequest(List.of("listing-1", "listing-2")), null);

        assertThat(response.status()).isEqualTo(ComparisonSummaryService.STATUS_APPLIED);
        assertThat(response.summary()).isEqualTo("Ada offers the best value.");
        assertThat(response.listingIds()).containsExactly("listing-1", "listing-2");

        ArgumentCaptor<AiGenerationRequest> requestCaptor = ArgumentCaptor.forClass(AiGenerationRequest.class);
        verify(aiGateway).generate(requestCaptor.capture());
        AiGenerationRequest request = requestCaptor.getValue();
        assertThat(request.feature()).isEqualTo(AiFeature.COMPARISON_SUMMARY);
        assertThat(request.input()).contains("Ada Electrical");
        assertThat(request.input()).contains("[email]");
        assertThat(request.input()).contains("[number]");
        assertThat(request.input()).doesNotContain("ada@example.com");
        assertThat(request.input()).doesNotContain("+94 77 123 4567");
        verify(verificationRepository, never()).findAllByProviderIdIn(any());
    }

    @Test
    @DisplayName("Falls back to a deterministic summary when the AI gateway fails")
    void fallsBackWhenAiFails() {
        stubApprovedProviders();
        when(aiGateway.generate(any(AiGenerationRequest.class)))
                .thenThrow(new AiGatewayException(AiGatewayErrorCode.PROVIDER_ERROR, "failed"));

        ComparisonSummaryResponse response = service.summarize(
                new ComparisonSummaryRequest(List.of("listing-1", "listing-2")), null);

        assertThat(response.status()).isEqualTo(ComparisonSummaryService.STATUS_FALLBACK);
        assertThat(response.summary()).contains("Comparing Ada Electrical, Bright Spark");
        assertThat(response.summary()).contains("highest customer rating");
    }

    @Test
    @DisplayName("Rejects providers that are not publicly readable or approved")
    void rejectsUnapprovedProviders() {
        ListingResponse first = listing("listing-1", "user-1", "Ada Electrical");
        ListingResponse second = listing("listing-2", "user-2", "Bright Spark");
        when(listingService.getListingsByIds(any())).thenReturn(List.of(first, second));
        when(profileRepository.findAllByUserIdIn(any())).thenReturn(List.of(
                profile("profile-1", "user-1", "Ada Electrical"),
                profile("profile-2", "user-2", "Bright Spark")));
        when(verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED))
                .thenReturn(List.of(() -> "profile-1"));

        assertThatThrownBy(() -> service.summarize(
                new ComparisonSummaryRequest(List.of("listing-1", "listing-2")), null))
                .isInstanceOf(ApiException.class)
                .satisfies(failure -> assertThat(((ApiException) failure).getErrorCode())
                        .isEqualTo("COMPARISON_UNAVAILABLE"));
        verifyNoInteractions(aiGateway);
    }

    @Test
    @DisplayName("Fallback entry point still validates selected providers")
    void fallbackValidatesProviders() {
        stubApprovedProviders();

        ComparisonSummaryResponse response = service.fallback(
                new ComparisonSummaryRequest(List.of("listing-1", "listing-2")),
                ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED);

        assertThat(response.status()).isEqualTo(ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED);
        assertThat(response.summary()).contains("lowest listed starting price");
        verifyNoInteractions(aiGateway);
    }

    @Test
    void rejectsPausedListingForBothAiAndFallbackSummaries() {
        stubApprovedProviders();
        ListingResponse paused = listing("listing-1", "user-1", "Ada Electrical");
        when(paused.status()).thenReturn(ListingStatus.PAUSED);
        ListingResponse active = listing("listing-2", "user-2", "Bright Spark");
        when(listingService.getListingsByIds(any())).thenReturn(List.of(paused, active));

        ComparisonSummaryRequest request = new ComparisonSummaryRequest(List.of("listing-1", "listing-2"));
        assertThatThrownBy(() -> service.summarize(request, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("COMPARISON_UNAVAILABLE"));
        assertThatThrownBy(() -> service.fallback(request, ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("COMPARISON_UNAVAILABLE"));
        verifyNoInteractions(aiGateway);
    }

    @Test
    void rejectsVoluntarilyPausedProviderForBothAiAndFallbackSummaries() {
        stubApprovedProviders();
        ProviderProfile pausedProfile = profile("profile-1", "user-1", "Ada Electrical");
        pausedProfile.setActivityStatus(ProviderProfileActivityStatus.PAUSED);
        when(profileRepository.findAllByUserIdIn(any())).thenReturn(List.of(
                pausedProfile,
                profile("profile-2", "user-2", "Bright Spark")));

        ComparisonSummaryRequest request = new ComparisonSummaryRequest(List.of("listing-1", "listing-2"));
        assertThatThrownBy(() -> service.summarize(request, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("COMPARISON_UNAVAILABLE"));
        assertThatThrownBy(() -> service.fallback(request, ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("COMPARISON_UNAVAILABLE"));
        verifyNoInteractions(aiGateway);
    }

    @Test
    void rejectsModerationHiddenProviderForBothAiAndFallbackSummaries() {
        ProviderProfileModerationFacade moderationFacade = mock(ProviderProfileModerationFacade.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<ProviderProfileModerationFacade> provider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(moderationFacade);
        ComparisonSummaryService moderatedService = new ComparisonSummaryService(
                listingService, profileRepository, verificationRepository, aiGateway,
                new ComparisonPromptBuilder(new ObjectMapper()),
                AiExecutionCoordinator.withDefaultConcurrency(), provider, 1);

        stubApprovedProviders();
        when(moderationFacade.isProfilePubliclyVisible("profile-1")).thenReturn(false);
        when(moderationFacade.isProfilePubliclyVisible("profile-2")).thenReturn(true);

        ComparisonSummaryRequest request = new ComparisonSummaryRequest(List.of("listing-1", "listing-2"));
        assertThatThrownBy(() -> moderatedService.summarize(request, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("COMPARISON_UNAVAILABLE"));
        assertThatThrownBy(() -> moderatedService.fallback(request, ComparisonSummaryService.STATUS_FALLBACK_RATE_LIMITED))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("COMPARISON_UNAVAILABLE"));
        verifyNoInteractions(aiGateway);
    }

    @Test
    void fallsBackToDeterministicSummaryWhenAiOutputContainsFabricatedClaims() {
        stubApprovedProviders();
        when(aiGateway.generate(any())).thenReturn(new AiGenerationResult(
                "Ada Electrical is available today for LKR 99999 and rated 2.1/5.",
                null, "gemini", "test-model"));

        ComparisonSummaryResponse response = service.summarize(
                new ComparisonSummaryRequest(List.of("listing-1", "listing-2")), null);

        assertThat(response.status()).isEqualTo(ComparisonSummaryService.STATUS_FALLBACK);
        assertThat(response.summary()).contains("Comparing Ada Electrical, Bright Spark.");
    }

    @Test
    void fallsBackWhenPriceOrRatingIsAttributedToWrongProvider() {
        stubApprovedProviders();
        // 4200 belongs to Bright Spark, not Ada Electrical
        when(aiGateway.generate(any())).thenReturn(new AiGenerationResult(
                "Ada Electrical starts at LKR 4200 with a rating of 4.6/5.",
                null, "gemini", "test-model"));

        ComparisonSummaryResponse response = service.summarize(
                new ComparisonSummaryRequest(List.of("listing-1", "listing-2")), null);

        assertThat(response.status()).isEqualTo(ComparisonSummaryService.STATUS_FALLBACK);
        assertThat(response.summary()).contains("Comparing Ada Electrical, Bright Spark.");
    }

    private void stubApprovedProviders() {
        ListingResponse first = listing("listing-1", "user-1", "Ada Electrical");
        when(first.description()).thenReturn("Wiring help. Email ada@example.com or call +94 77 123 4567.");
        when(first.basePrice()).thenReturn(new BigDecimal("3500.00"));
        when(first.durationMin()).thenReturn(90);
        when(first.pricingModel()).thenReturn(PricingModel.FIXED);
        when(first.ratingAvg()).thenReturn(4.9);
        when(first.ratingCount()).thenReturn(42);
        when(first.baseCity()).thenReturn("Dehiwala");
        when(first.coverageRadiusKm()).thenReturn(15);
        ListingResponse second = listing("listing-2", "user-2", "Bright Spark");
        when(second.basePrice()).thenReturn(new BigDecimal("4200.00"));
        when(second.durationMin()).thenReturn(60);
        when(second.pricingModel()).thenReturn(PricingModel.FIXED);
        when(second.ratingAvg()).thenReturn(4.6);
        when(second.ratingCount()).thenReturn(18);
        when(second.baseCity()).thenReturn("Colombo");
        when(second.coverageRadiusKm()).thenReturn(10);

        when(listingService.getListingsByIds(any())).thenReturn(List.of(first, second));
        when(profileRepository.findAllByUserIdIn(any())).thenReturn(List.of(
                profile("profile-1", "user-1", "Ada Electrical"),
                profile("profile-2", "user-2", "Bright Spark")));
        when(verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED))
                .thenReturn(List.of(() -> "profile-1", () -> "profile-2"));
    }

    private void assertBadRequest(ComparisonSummaryRequest request) {
        assertThatThrownBy(() -> service.summarize(request, null))
                .isInstanceOf(ApiException.class)
                .satisfies(failure -> assertThat(((ApiException) failure).getErrorCode())
                        .isEqualTo("INVALID_COMPARISON_REQUEST"));
    }

    private static ListingResponse listing(String id, String providerId, String title) {
        ListingResponse listing = mock(ListingResponse.class);
        when(listing.id()).thenReturn(id);
        when(listing.providerId()).thenReturn(providerId);
        when(listing.title()).thenReturn(title);
        when(listing.categoryName()).thenReturn("Electrical");
        when(listing.district()).thenReturn("Colombo");
        when(listing.status()).thenReturn(ListingStatus.ACTIVE);
        return listing;
    }

    private static ProviderProfile profile(String id, String userId, String displayName) {
        ProviderProfile profile = new ProviderProfile();
        profile.setId(id);
        profile.setUserId(userId);
        profile.setDisplayName(displayName);
        return profile;
    }

}
