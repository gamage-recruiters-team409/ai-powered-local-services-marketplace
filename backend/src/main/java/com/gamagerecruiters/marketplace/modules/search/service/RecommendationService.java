package com.gamagerecruiters.marketplace.modules.search.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.RecommendationResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;

@Service
public class RecommendationService {

    private static final int HISTORY_SIZE = 20;
    private static final int RESULT_SIZE = 8;

    private final BookingRepository bookingRepository;
    private final ListingService listingService;
    private final SearchService searchService;

    public RecommendationService(
            BookingRepository bookingRepository,
            ListingService listingService,
            SearchService searchService
    ) {
        this.bookingRepository = bookingRepository;
        this.listingService = listingService;
        this.searchService = searchService;
    }

    public RecommendationResponse recommend(String customerId) {
        if (customerId == null || customerId.isBlank()) {
            return new RecommendationResponse(List.of(), "UNAUTHENTICATED");
        }
        List<Booking> history = bookingRepository.findByCustomerId(
                customerId, PageRequest.of(0, HISTORY_SIZE, Sort.by(Sort.Order.desc("createdAt"))))
                .getContent();
        Set<String> bookedProviderIds = new LinkedHashSet<>();
        Set<String> listingIds = new LinkedHashSet<>();
        for (Booking booking : history) {
            if (booking.getProviderId() != null) {
                bookedProviderIds.add(booking.getProviderId());
            }
            if (booking.getListingId() != null) {
                listingIds.add(booking.getListingId());
            }
        }

        Map<String, Integer> categoryCounts = new LinkedHashMap<>();
        if (!listingIds.isEmpty()) {
            for (ListingResponse listing : listingService.getListingsByIds(listingIds)) {
                if (listing.categoryId() != null) {
                    categoryCounts.merge(listing.categoryId(), 1, Integer::sum);
                }
            }
        }
        String topCategory = categoryCounts.entrySet().stream()
                .max(Map.Entry.<String, Integer>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey)
                .orElse(null);

        List<ProviderSearchResult> primary = search(topCategory, bookedProviderIds);
        if (!primary.isEmpty()) {
            return new RecommendationResponse(primary, "BOOKING_HISTORY");
        }
        List<ProviderSearchResult> fallback = search(null, bookedProviderIds);
        return new RecommendationResponse(fallback, "TOP_RATED");
    }

    private List<ProviderSearchResult> search(String categoryId, Set<String> bookedProviderIds) {
        SearchRequest request = new SearchRequest(
                null,
                null,
                categoryId,
                null,
                false,
                "rating",
                0,
                RESULT_SIZE,
                Set.of("category", "sort", "size")
        );
        SearchResponse response = searchService.search(request);
        List<ProviderSearchResult> results = new ArrayList<>();
        for (ProviderSearchResult result : response.results()) {
            if (bookedProviderIds.contains(result.providerId())) {
                continue;
            }
            results.add(result);
            if (results.size() >= RESULT_SIZE) {
                break;
            }
        }
        return results;
    }
}
