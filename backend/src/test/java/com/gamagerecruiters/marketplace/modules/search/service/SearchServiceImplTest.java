package com.gamagerecruiters.marketplace.modules.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.PublicProviderMetrics;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.SlotService;
import com.gamagerecruiters.marketplace.modules.listing.domain.ExecutionModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewService;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticRanking;
import com.gamagerecruiters.marketplace.modules.search.semantic.ProviderRankingService;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;

class SearchServiceImplTest {

    private ListingService listingService;
    private ProviderProfileRepository providerProfileRepository;
    private ReviewService reviewService;
    private ProviderVerificationRepository verificationRepository;
    private ProviderRankingService rankingService;
    private SearchServiceImpl service;

    @BeforeEach
    void setUp() {
        listingService = mock(ListingService.class);
        providerProfileRepository = mock(ProviderProfileRepository.class);
        reviewService = mock(ReviewService.class);
        verificationRepository = mock(ProviderVerificationRepository.class);
        rankingService = mock(ProviderRankingService.class);
        service = new SearchServiceImpl(
                listingService, providerProfileRepository, reviewService, verificationRepository, rankingService);
    }

    @Test
    @DisplayName("Rejects legacy unsupported filters with UNSUPPORTED_SEARCH_FILTER")
    void rejectsUnsupportedFilters() {
        TestRequest request = request("recommended", 0, 12).withPresentParams(Set.of(
                "serviceTypes", "availability", "maxDistanceMiles", "backgroundChecked"))
                .withSort("rating");

        assertThatThrownBy(() -> service.search(request.toSearchRequest()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("UNSUPPORTED_SEARCH_FILTER");
                    assertThat(apiEx.getMessage()).contains(
                            "serviceTypes", "availability", "maxDistanceMiles",
                            "backgroundChecked");
                });

        verifyNoInteractions(listingService, providerProfileRepository, reviewService, verificationRepository);
    }

    @Test
    @DisplayName("Rejects unknown query params with UNSUPPORTED_SEARCH_FILTER")
    void rejectsUnknownParams() {
        TestRequest request = request("recommended", 0, 12).withPresentParams(Set.of("distance"));

        assertThatThrownBy(() -> service.search(request.toSearchRequest()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(apiEx.getErrorCode()).isEqualTo("UNSUPPORTED_SEARCH_FILTER");
                    assertThat(apiEx.getMessage()).contains("distance");
                });

        verifyNoInteractions(listingService, providerProfileRepository, reviewService, verificationRepository);
    }

    @Test
    @DisplayName("Rejects invalid page, size, sort and length bounds before querying listings")
    void rejectsInvalidParameters() {
        assertBadRequest(request("recommended", -1, 12));
        assertBadRequest(request("recommended", 0, 0));
        assertBadRequest(request("recommended", 0, 25));
        assertBadRequest(request("bogus", 0, 12));
        assertBadRequest(request("recommended", 0, 12).withQ("x".repeat(121)));
        assertBadRequest(request("recommended", 0, 12).withLocation("y".repeat(121)));
        assertBadRequest(request("recommended", 0, 12).withCategory("z".repeat(101)));
        assertBadRequest(request("recommended", 0, 12).withMaxPrice(new BigDecimal("-1")));

        verifyNoInteractions(listingService, providerProfileRepository, reviewService, verificationRepository);
    }

    @Test
    @DisplayName("Supported filters, sort and pagination are delegated; results map from batch lookups")
    void mapsSearchPageWithBatchLookups() {
        ListingResponse first = listing("listing-1", "user-1", new BigDecimal("3000.00"),
                "Wiring Repair", "Licensed Home Electrical Repair", "https://cdn.example.com/1.jpg", 15);
        ListingResponse second = listing("listing-2", "user-2", null,
                "Painting", "Interior Painting", null, null);
        Pageable requestedPageable = PageRequest.of(1, 2,
                Sort.by(Sort.Order.asc("basePrice"), Sort.Order.asc("id")));
        Page<ListingResponse> listingPage = new PageImpl<>(List.of(first, second), requestedPageable, 7L);
        when(listingService.searchPublicListings(any(), any(), any(), any(), any(), any()))
                .thenReturn(listingPage);

        ProviderProfile profileOne = profile("profile-1", "user-1", "Ada Electrical", "https://cdn.example.com/avatar.jpg");
        ProviderProfile profileTwo = profile("profile-2", "user-2", "Ben Painting",
                "https://cdn.example.com/avatar2.jpg");
        when(providerProfileRepository.findAllByUserIdIn(any()))
                .thenReturn(List.of(profileOne, profileTwo));
        when(verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED))
                .thenReturn(List.of(() -> "profile-1"));
        when(providerProfileRepository.findAllById(Set.of("profile-1")))
                .thenReturn(List.of(profileOne));
        when(reviewService.getRatingSummaries(any()))
                .thenReturn(Map.of(
                        "user-1", summary("user-1", 4.5, 2),
                        "user-2", summary("user-2", 0.0, 0)));

        TestRequest request = request("price_asc", 1, 2)
                .withQ("wiring")
                .withLocation("Colombo")
                .withCategory("cat-1")
                .withMaxPrice(new BigDecimal("5000"));
        SearchResponse response = service.search(request.toSearchRequest());

        assertThat(response.page()).isEqualTo(1);
        assertThat(response.size()).isEqualTo(2);
        assertThat(response.totalCount()).isEqualTo(7L);
        assertThat(response.unsupportedFilters()).isEmpty();
        assertThat(response.results()).hasSize(2);

        ProviderSearchResult resultOne = response.results().get(0);
        assertThat(resultOne.providerId()).isEqualTo("user-1");
        assertThat(resultOne.profileId()).isEqualTo("profile-1");
        assertThat(resultOne.listingId()).isEqualTo("listing-1");
        assertThat(resultOne.name()).isEqualTo("Ada Electrical");
        assertThat(resultOne.image()).isEqualTo("https://cdn.example.com/1.jpg");
        assertThat(resultOne.verified()).isTrue();
        assertThat(resultOne.rating()).isEqualTo(4.5);
        assertThat(resultOne.reviewCount()).isEqualTo(2L);
        assertThat(resultOne.category()).isEqualTo("Wiring Repair");
        assertThat(resultOne.location()).isEqualTo("Colombo, Dehiwala");
        assertThat(resultOne.pricing().amount()).isEqualByComparingTo("3000.00");
        assertThat(resultOne.pricing().model()).isEqualTo("FIXED");
        assertThat(resultOne.pricing().durationMinutes()).isEqualTo(60);
        assertThat(resultOne.pricing().currency()).isNull();
        assertThat(resultOne.pricing().unit()).isNull();
        assertThat(resultOne.coverageRadiusKm()).isEqualTo(15);
        assertThat(resultOne.supported().distance()).isFalse();
        assertThat(resultOne.supported().availability()).isFalse();
        assertThat(resultOne.supported().backgroundCheck()).isFalse();
        assertThat(resultOne.supported().serviceTypes()).isFalse();

        ProviderSearchResult resultTwo = response.results().get(1);
        assertThat(resultTwo.profileId()).isEqualTo("profile-2");
        assertThat(resultTwo.name()).isEqualTo("Ben Painting");
        assertThat(resultTwo.image()).isEqualTo("https://cdn.example.com/avatar2.jpg");
        assertThat(resultTwo.verified()).isFalse();
        assertThat(resultTwo.rating()).isNull();
        assertThat(resultTwo.reviewCount()).isZero();
        assertThat(resultTwo.pricing().amount()).isNull();
        assertThat(resultTwo.pricing().model()).isNull();
        assertThat(resultTwo.pricing().durationMinutes()).isNull();

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(listingService).searchPublicListings(
                eq("wiring"), eq("Colombo"), eq("cat-1"), eq(new BigDecimal("5000")),
                isNull(), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageNumber()).isEqualTo(1);
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(2);
        assertThat(pageableCaptor.getValue().getSort().getOrderFor("basePrice").getDirection())
                .isEqualTo(Sort.Direction.ASC);
        assertThat(pageableCaptor.getValue().getSort().getOrderFor("id").getDirection())
                .isEqualTo(Sort.Direction.ASC);

        verify(providerProfileRepository).findAllByUserIdIn(any());
        verify(verificationRepository).findProviderIdsByStatus(ProviderVerificationStatus.APPROVED);
        verify(verificationRepository, never()).findAllByProviderIdIn(any());
        verify(reviewService).getRatingSummaries(any());
        verify(providerProfileRepository, never()).findByUserId(any());
    }

    @Test
    @DisplayName("Enrichment batches availability and public metrics into one lookup each")
    @SuppressWarnings("unchecked")
    void batchesAvailabilityAndMetrics() {
        ListingResponse listing = listing("listing-1", "user-1", new BigDecimal("3000.00"),
                "Wiring Repair", "Licensed Home Electrical Repair", null, 15);
        when(listingService.searchPublicListings(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(listing), PageRequest.of(0, 12), 1L));
        when(providerProfileRepository.findAllByUserIdIn(any()))
                .thenReturn(List.of(profile("profile-1", "user-1", "Ada Electrical", null)));
        when(reviewService.getRatingSummaries(any())).thenReturn(Map.of());

        SlotService slots = mock(SlotService.class);
        BookingStatsFacade stats = mock(BookingStatsFacade.class);
        SlotService.NextAvailableQuery query = new SlotService.NextAvailableQuery("user-1", 60);
        when(slots.findNextAvailableStarts(anyCollection(), eq(7)))
                .thenReturn(Map.of(query, Instant.parse("2026-12-03T03:30:00Z")));
        when(stats.getPublicProviderMetrics(anyCollection()))
                .thenReturn(Map.of("user-1", new PublicProviderMetrics(9L, 0.75, "Replies within 5 min")));
        ObjectProvider<SlotService> slotProvider = mock(ObjectProvider.class);
        ObjectProvider<BookingStatsFacade> statsProvider = mock(ObjectProvider.class);
        when(slotProvider.getIfAvailable()).thenReturn(slots);
        when(statsProvider.getIfAvailable()).thenReturn(stats);
        SearchServiceImpl batched = new SearchServiceImpl(
                listingService, providerProfileRepository, reviewService, verificationRepository,
                rankingService, slotProvider, statsProvider);

        ProviderSearchResult result = batched.search(request("recommended", 0, 12).toSearchRequest())
                .results().get(0);

        assertThat(result.completionRate()).isEqualTo(0.75);
        assertThat(result.responseTimeText()).isEqualTo("Replies within 5 min");
        assertThat(result.nextAvailable()).isNotNull();
        verify(slots).findNextAvailableStarts(Set.of(query), 7);
        verify(stats).getPublicProviderMetrics(Set.of("user-1"));
        verify(slots, never()).getAvailableSlots(anyString(), anyString(), anyString());
        verify(stats, never()).getPublicProviderMetrics(anyString());
    }

    @Test
    @DisplayName("sort=best_match reorders the returned page without changing pagination or supported filters")
    void bestMatchSortReordersReturnedPage() {
        ListingResponse first = listing("listing-1", "user-1", new BigDecimal("3000.00"),
                "Wiring Repair", "Licensed Home Electrical Repair", null, 15);
        ListingResponse second = listing("listing-2", "user-2", new BigDecimal("4000.00"),
                "Painting", "Interior Painting", null, 10);
        when(listingService.searchPublicListings(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(first, second), PageRequest.of(0, 2), 2L));
        when(providerProfileRepository.findAllByUserIdIn(any()))
                .thenReturn(List.of(
                        profile("profile-1", "user-1", "Ada Electrical", null),
                        profile("profile-2", "user-2", "Ben Painting", null)));
        when(reviewService.getRatingSummaries(any()))
                .thenReturn(Map.of("user-1", summary("user-1", 4.5, 2)));
        when(rankingService.rankDeterministic(any(), any(), any(), any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            List<ProviderSearchResult> input = invocation.getArgument(0);
            return new ProviderRankingService.RankedResults(
                    List.of(input.get(1), input.get(0)), new SemanticRanking("rule", Map.of()));
        });

        SearchResponse response = service.search(request("best_match", 0, 2).withQ("plumber").toSearchRequest());

        assertThat(response.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2", "listing-1");
        assertThat(response.page()).isZero();
        assertThat(response.size()).isEqualTo(2);
        assertThat(response.totalCount()).isEqualTo(2L);
        assertThat(response.unsupportedFilters()).isEmpty();
        verify(rankingService).rankDeterministic(any(), any(), any(), any());
        verify(rankingService, never()).rank(any(), any(), any(), any());
        verify(rankingService, never()).rank(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Multiple listings for one provider share the same provider rating identity")
    void sharesProviderRatingAcrossListings() {
        ListingResponse first = listing("listing-1", "user-shared", new BigDecimal("2000.00"),
                "Wiring Repair", "Licensed Home Electrical Repair", null, 10);
        ListingResponse second = listing("listing-2", "user-shared", new BigDecimal("3000.00"),
                "Panel Upgrade", "Electrical Panel Upgrade", null, 20);
        Page<ListingResponse> listingPage = new PageImpl<>(
                List.of(first, second), PageRequest.of(0, 12), 2L);
        when(listingService.searchPublicListings(any(), any(), any(), any(), any(), any()))
                .thenReturn(listingPage);
        when(providerProfileRepository.findAllByUserIdIn(Set.of("user-shared")))
                .thenReturn(List.of(profile("profile-shared", "user-shared", "Shared Provider", null)));
        when(reviewService.getRatingSummaries(any()))
                .thenReturn(Map.of("user-shared", summary("user-shared", 4.6, 3)));

        SearchResponse response = service.search(request("recommended", 0, 12).toSearchRequest());

        assertThat(response.results()).hasSize(2);
        assertThat(response.results())
                .extracting(ProviderSearchResult::providerId)
                .containsExactly("user-shared", "user-shared");
        assertThat(response.results())
                .extracting(ProviderSearchResult::rating)
                .containsExactly(4.6, 4.6);
        assertThat(response.results())
                .extracting(ProviderSearchResult::reviewCount)
                .containsExactly(3L, 3L);
        verify(reviewService).getRatingSummaries(Set.of("user-shared"));
    }

    @Test
    @DisplayName("verified=true resolves approved profile ids to user ids and maps verification status back")
    void verifiedFilterResolvesProfileIdsToUserIds() {
        ListingResponse listing = listing("listing-1", "user-1", new BigDecimal("100"),
                "Cleaning", "Home Cleaning", null, 10);
        ProviderProfile profile = profile("profile-1", "user-1", "Ada Cleaning", null);
        when(verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED))
                .thenReturn(List.of(() -> "profile-1"));
        when(providerProfileRepository.findAllById(any()))
                .thenReturn(List.of(profile));
        when(listingService.searchPublicListings(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(listing), PageRequest.of(0, 12), 1L));
        when(providerProfileRepository.findAllByUserIdIn(Set.of("user-1")))
                .thenReturn(List.of(profile));
        when(reviewService.getRatingSummaries(any())).thenReturn(Map.of());

        SearchResponse response = service.search(request("recommended", 0, 12).withVerified(true).toSearchRequest());

        assertThat(response.results()).hasSize(1);
        assertThat(response.results().get(0).providerId()).isEqualTo("user-1");
        assertThat(response.results().get(0).profileId()).isEqualTo("profile-1");
        assertThat(response.results().get(0).verified()).isTrue();
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> idsCaptor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(listingService).searchPublicListings(any(), any(), any(), any(), idsCaptor.capture(), any());
        assertThat(idsCaptor.getValue()).containsExactly("user-1");
        verify(verificationRepository).findProviderIdsByStatus(ProviderVerificationStatus.APPROVED);
    }

    @Test
    @DisplayName("verified=true with no approved providers returns empty response without calling listing search")
    void verifiedFilterWithNoApprovedProvidersReturnsEmpty() {
        when(verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED))
                .thenReturn(List.of());

        SearchResponse response = service.search(request("recommended", 0, 12).withVerified(true).toSearchRequest());

        assertThat(response.results()).isEmpty();
        assertThat(response.totalCount()).isZero();
        verify(listingService, never()).searchPublicListings(any(), any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("Missing image, rating and price stay null instead of being fabricated")
    void keepsMissingValuesNull() {
        ListingResponse listing = listing("listing-3", "user-3", null, null, "Untitled", null, null);
        when(listingService.searchPublicListings(any(), any(), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of(listing), PageRequest.of(0, 12), 1L));
        when(reviewService.getRatingSummaries(any()))
                .thenReturn(Map.of("user-3", summary("user-3", 0.0, 0)));

        SearchResponse response = service.search(request("recommended", 0, 12).toSearchRequest());

        ProviderSearchResult result = response.results().get(0);
        assertThat(result.profileId()).isNull();
        assertThat(result.image()).isNull();
        assertThat(result.rating()).isNull();
        assertThat(result.reviewCount()).isZero();
        assertThat(result.category()).isNull();
        assertThat(result.pricing().amount()).isNull();
        assertThat(result.pricing().model()).isNull();
        assertThat(result.pricing().durationMinutes()).isNull();
        assertThat(result.pricing().currency()).isNull();
        assertThat(result.pricing().unit()).isNull();
        assertThat(result.coverageRadiusKm()).isNull();
    }

    @Test
    @DisplayName("Moderation-hidden providers are excluded before repository pagination and restore preserves verification rules")
    void excludesModerationHiddenProvidersBeforePaginationAndRestoresSafely() {
        ProviderProfileModerationFacade moderationFacade = mock(ProviderProfileModerationFacade.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<ProviderProfileModerationFacade> moderationProvider = mock(ObjectProvider.class);
        when(moderationProvider.getIfAvailable()).thenReturn(moderationFacade);
        SearchServiceImpl moderatedSearch = new SearchServiceImpl(
                listingService, providerProfileRepository, reviewService, verificationRepository,
                rankingService, null, null, moderationProvider);

        ProviderProfile hiddenProfile = profile("profile-hidden", "user-hidden", "Hidden Provider", null);
        ProviderProfile visibleProfile1 = profile("profile-1", "user-1", "Visible One", null);
        ProviderProfile visibleProfile2 = profile("profile-2", "user-2", "Visible Two", null);
        ListingResponse visibleListing1 = listing("listing-1", "user-1", new BigDecimal("100"),
                "Cleaning", "Visible Cleaning 1", null, 10);

        when(providerProfileRepository.findAll()).thenReturn(List.of(hiddenProfile, visibleProfile1, visibleProfile2));
        when(moderationFacade.isProfilePubliclyVisible("profile-hidden")).thenReturn(false);
        when(moderationFacade.isProfilePubliclyVisible("profile-1")).thenReturn(true);
        when(moderationFacade.isProfilePubliclyVisible("profile-2")).thenReturn(true);
        when(listingService.searchPublicListings(any(), any(), any(), any(), anyCollection(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(visibleListing1), PageRequest.of(0, 1), 2L));
        when(providerProfileRepository.findAllByUserIdIn(any())).thenReturn(List.of(visibleProfile1));
        when(reviewService.getRatingSummaries(any())).thenReturn(Map.of());

        SearchResponse hiddenResponse = moderatedSearch.search(request("recommended", 0, 1).toSearchRequest());
        assertThat(hiddenResponse.totalCount()).isEqualTo(2L);
        assertThat(hiddenResponse.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-1");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.Collection<String>> hiddenIdsCaptor = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(listingService).searchPublicListings(any(), any(), any(), any(), hiddenIdsCaptor.capture(), eq(PageRequest.of(0, 1, Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.asc("id")))));
        assertThat(hiddenIdsCaptor.getValue()).containsExactly("user-1", "user-2");

        // Restoring moderation visibility makes user-hidden discoverable without granting verified=true
        ListingResponse restoredListing = listing("listing-hidden", "user-hidden", new BigDecimal("100"),
                "Cleaning", "Restored Cleaning", null, 10);
        when(moderationFacade.isProfilePubliclyVisible("profile-hidden")).thenReturn(true);
        when(listingService.searchPublicListings(any(), any(), any(), any(), anyCollection(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(restoredListing), PageRequest.of(0, 1), 3L));
        when(providerProfileRepository.findAllByUserIdIn(any())).thenReturn(List.of(hiddenProfile));
        SearchResponse restoredResponse = moderatedSearch.search(request("recommended", 0, 1).toSearchRequest());
        assertThat(restoredResponse.totalCount()).isEqualTo(3L);
        assertThat(restoredResponse.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-hidden");
        assertThat(restoredResponse.results().get(0).verified()).isFalse();
    }

    @Test
    @DisplayName("Ordinary search with moderation visibility preserves repository pagination beyond 2000 listings")
    void ordinarySearchWithModerationFacadePreservesPaginationBeyondScanLimit() {
        ProviderProfileModerationFacade moderationFacade = mock(ProviderProfileModerationFacade.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<ProviderProfileModerationFacade> moderationProvider = mock(ObjectProvider.class);
        when(moderationProvider.getIfAvailable()).thenReturn(moderationFacade);
        SearchServiceImpl moderatedSearch = new SearchServiceImpl(
                listingService, providerProfileRepository, reviewService, verificationRepository,
                rankingService, null, null, moderationProvider);

        ProviderProfile visibleProfile = profile("profile-2500", "user-2500", "Tail Provider", null);
        ProviderProfile hiddenProfile = profile("profile-hidden", "user-hidden", "Hidden Provider", null);
        ListingResponse tailListing = listing("listing-2500", "user-2500", new BigDecimal("150"),
                "Plumbing", "Tail Plumbing", null, 10);

        when(providerProfileRepository.findAll()).thenReturn(List.of(hiddenProfile, visibleProfile));
        when(moderationFacade.isProfilePubliclyVisible("profile-hidden")).thenReturn(false);
        when(moderationFacade.isProfilePubliclyVisible("profile-2500")).thenReturn(true);

        Pageable requestedPage = PageRequest.of(104, 24, Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.asc("id")));
        when(listingService.searchPublicListings(any(), any(), any(), any(), anyCollection(), eq(requestedPage)))
                .thenReturn(new PageImpl<>(List.of(tailListing), requestedPage, 2500L));
        when(providerProfileRepository.findAllByUserIdIn(Set.of("user-2500")))
                .thenReturn(List.of(visibleProfile));
        when(reviewService.getRatingSummaries(any())).thenReturn(Map.of());

        SearchResponse response = moderatedSearch.search(request("recommended", 104, 24).toSearchRequest());

        assertThat(response.page()).isEqualTo(104);
        assertThat(response.size()).isEqualTo(24);
        assertThat(response.totalCount()).isEqualTo(2497L);
        assertThat(response.results()).extracting(ProviderSearchResult::listingId)
                .containsExactly("listing-2500");
        verify(listingService).searchPublicListings(
                any(), any(), any(), any(), eq(Set.of("user-2500")), eq(requestedPage));
    }

    @Test
    @DisplayName("Accepts decimal minRating=4.5 and rejects out-of-range minRating outside 0..5")
    void validatesAndDelegatesDecimalMinRating() {
        ListingResponse highRated = listing("listing-1", "user-1", new BigDecimal("100"),
                "Cleaning", "Top Cleaning", null, 10);
        when(listingService.searchPublicListings(any(ListingService.PublicListingSearch.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(highRated), PageRequest.of(0, 10), 1L));
        when(providerProfileRepository.findAllByUserIdIn(any()))
                .thenReturn(List.of(profile("profile-1", "user-1", "Top Cleaning", null)));
        when(reviewService.getRatingSummaries(any())).thenReturn(Map.of("user-1", summary("user-1", 4.8, 5)));

        SearchRequest valid = new SearchRequest(
                null, null, null, null, false, "recommended", 0, 10,
                Set.of("minRating", "size"), null, 4.5, null, null, null, null);
        SearchResponse response = service.search(valid);
        assertThat(response.results()).hasSize(1);

        ArgumentCaptor<ListingService.PublicListingSearch> captor =
                ArgumentCaptor.forClass(ListingService.PublicListingSearch.class);
        verify(listingService).searchPublicListings(captor.capture(), any(Pageable.class));
        assertThat(captor.getValue().minRating()).isEqualTo(4.5);

        SearchRequest tooHigh = new SearchRequest(
                null, null, null, null, false, "recommended", 0, 10,
                Set.of("minRating"), null, 5.5, null, null, null, null);
        assertThatThrownBy(() -> service.search(tooHigh))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("INVALID_MIN_RATING"));

        SearchRequest negative = new SearchRequest(
                null, null, null, null, false, "recommended", 0, 10,
                Set.of("minRating"), null, -0.1, null, null, null, null);
        assertThatThrownBy(() -> service.search(negative))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("INVALID_MIN_RATING"));
    }

    private void assertBadRequest(TestRequest request) {
        assertThatThrownBy(() -> service.search(request.toSearchRequest()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    private static TestRequest request(String sort, int page, int size) {
        return new TestRequest(null, null, null, null, false, sort, page, size, Set.of());
    }

    private static ListingResponse listing(
            String id,
            String providerId,
            BigDecimal price,
            String categoryName,
            String title,
            String image,
            Integer coverageRadiusKm
    ) {
        return new ListingResponse(
                id,
                providerId,
                "cat-1",
                categoryName,
                null,
                title,
                "Description for " + id,
                price == null ? null : PricingModel.FIXED,
                price,
                price == null ? null : 60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                null,
                coverageRadiusKm,
                List.of("Dehiwala"),
                image == null ? List.of() : List.of(image),
                null,
                List.of(),
                ListingStatus.ACTIVE,
                true,
                List.of(),
                null,
                null,
                0.0,
                0,
                null,
                null,
                null
        );
    }

    private static ProviderProfile profile(String id, String userId, String name, String image) {
        ProviderProfile profile = new ProviderProfile();
        profile.setId(id);
        profile.setUserId(userId);
        profile.setDisplayName(name);
        profile.setProfileImageUrl(image);
        profile.setBio("Public bio for " + name);
        profile.setDistrict("Colombo");
        profile.setCity("Dehiwala");
        profile.setCategoryIds(List.of("cat-1"));
        return profile;
    }


    private static RatingSummaryResponse summary(String providerId, double average, long count) {
        return new RatingSummaryResponse(providerId, average, count, Map.of());
    }

    private static final class TestRequest {
        private String q;
        private String location;
        private String category;
        private BigDecimal maxPrice;
        private boolean verified;
        private String sort;
        private final int page;
        private final int size;
        private Set<String> presentParams;

        private TestRequest(
                String q,
                String location,
                String category,
                BigDecimal maxPrice,
                boolean verified,
                String sort,
                int page,
                int size,
                Set<String> presentParams
        ) {
            this.q = q;
            this.location = location;
            this.category = category;
            this.maxPrice = maxPrice;
            this.verified = verified;
            this.sort = sort;
            this.page = page;
            this.size = size;
            this.presentParams = presentParams;
        }

        private TestRequest withQ(String value) {
            q = value;
            return this;
        }

        private TestRequest withLocation(String value) {
            location = value;
            return this;
        }

        private TestRequest withCategory(String value) {
            category = value;
            return this;
        }

        private TestRequest withMaxPrice(BigDecimal value) {
            maxPrice = value;
            return this;
        }

        private TestRequest withVerified(boolean value) {
            verified = value;
            return this;
        }

        private TestRequest withSort(String value) {
            sort = value;
            return this;
        }

        private TestRequest withPresentParams(Set<String> value) {
            presentParams = value;
            return this;
        }

        private SearchRequest toSearchRequest() {
            return new SearchRequest(q, location, category, maxPrice, verified, sort, page, size, presentParams);
        }
    }
}
