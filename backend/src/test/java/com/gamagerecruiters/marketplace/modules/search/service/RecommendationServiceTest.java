package com.gamagerecruiters.marketplace.modules.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.PageImpl;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.RecommendationResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;

class RecommendationServiceTest {

    private BookingRepository bookingRepository;
    private ListingService listingService;
    private SearchService searchService;
    private RecommendationService service;

    @BeforeEach
    void setUp() {
        bookingRepository = mock(BookingRepository.class);
        listingService = mock(ListingService.class);
        searchService = mock(SearchService.class);
        service = new RecommendationService(bookingRepository, listingService, searchService);
    }

    @Test
    @DisplayName("Unauthenticated requests do not query bookings or search")
    void unauthenticatedDoesNotQuery() {
        RecommendationResponse response = service.recommend(" ");

        assertThat(response.basis()).isEqualTo("UNAUTHENTICATED");
        assertThat(response.results()).isEmpty();
        verifyNoInteractions(bookingRepository, listingService, searchService);
    }

    @Test
    @DisplayName("Booking history picks the top category and excludes already booked providers")
    void usesBookingHistoryAndExcludesBookedProviders() {
        Booking booking = new Booking();
        booking.setProviderId("booked-provider");
        booking.setListingId("listing-1");
        when(bookingRepository.findByCustomerId(eq("customer-1"), any()))
                .thenReturn(new PageImpl<>(List.of(booking)));
        ListingResponse listing = mock(ListingResponse.class);
        when(listing.categoryId()).thenReturn("cat-top");
        when(listingService.getListingsByIds(any())).thenReturn(List.of(listing));

        ProviderSearchResult booked = result("booked-provider", "listing-2");
        ProviderSearchResult recommended = result("provider-2", "listing-3");
        when(searchService.search(any())).thenReturn(new SearchResponse(
                List.of(booked, recommended), 0, 8, 2L, List.of()));

        RecommendationResponse response = service.recommend("customer-1");

        assertThat(response.basis()).isEqualTo("BOOKING_HISTORY");
        assertThat(response.results()).extracting(ProviderSearchResult::providerId)
                .containsExactly("provider-2");

        ArgumentCaptor<SearchRequest> requestCaptor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(searchService).search(requestCaptor.capture());
        SearchRequest request = requestCaptor.getValue();
        assertThat(request.category()).isEqualTo("cat-top");
        assertThat(request.sort()).isEqualTo("rating");
        assertThat(request.size()).isEqualTo(8);
        assertThat(request.presentParams()).contains("category", "sort", "size");
    }

    @Test
    @DisplayName("Falls back to top-rated providers when the history category has no matches")
    void fallsBackToTopRated() {
        when(bookingRepository.findByCustomerId(eq("customer-2"), any()))
                .thenReturn(new PageImpl<>(List.of()));
        ProviderSearchResult fallback = result("provider-9", "listing-9");
        when(searchService.search(any()))
                .thenReturn(new SearchResponse(List.of(), 0, 8, 0L, List.of()))
                .thenReturn(new SearchResponse(List.of(fallback), 0, 8, 1L, List.of()));

        RecommendationResponse response = service.recommend("customer-2");

        assertThat(response.basis()).isEqualTo("TOP_RATED");
        assertThat(response.results()).extracting(ProviderSearchResult::providerId)
                .containsExactly("provider-9");
        verify(searchService, org.mockito.Mockito.times(2)).search(any());
        verifyNoInteractions(listingService);
    }

    private static ProviderSearchResult result(String providerId, String listingId) {
        return new ProviderSearchResult(
                providerId,
                "profile-" + providerId,
                listingId,
                "Provider " + providerId,
                null,
                true,
                4.8,
                12L,
                "Electrical",
                "Description",
                "Colombo",
                null,
                15,
                null);
    }
}
