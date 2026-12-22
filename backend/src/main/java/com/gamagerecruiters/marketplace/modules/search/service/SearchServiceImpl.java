package com.gamagerecruiters.marketplace.modules.search.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.dto.AvailableSlotsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.PublicProviderMetrics;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.booking.service.SlotService;
import com.gamagerecruiters.marketplace.modules.booking.service.SlotServiceImpl;

import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileActivityStatus;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewService;
import com.gamagerecruiters.marketplace.modules.search.dto.PublicPricingResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchSupportedFlags;
import com.gamagerecruiters.marketplace.modules.search.semantic.ProviderRankingService;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;

@Service
public class SearchServiceImpl implements SearchService {

    private static final int MAX_TEXT_LENGTH = 120;
    private static final int MAX_CATEGORY_LENGTH = 100;
    private static final int DEFAULT_PAGE = 0;
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 24;
    private static final int MAX_AVAILABILITY_SCAN_PAGES = 20;
    private static final int AVAILABILITY_SCAN_SIZE = 100;
    private static final int NEXT_AVAILABILITY_DAYS = 7;
    private static final String DEFAULT_SORT = "recommended";
    private static final Set<String> SUPPORTED_SORTS = Set.of(
            "recommended", "price_asc", "price_desc", "best_match", "rating", "distance", "newest");
    private static final Set<String> SUPPORTED_PARAMS = Set.of(
            "q", "location", "category", "minPrice", "maxPrice", "minRating", "latitude", "longitude",
            "radiusKm", "availableDate", "verified", "sort", "page", "size");
    private static final DateTimeFormatter NEXT_AVAILABLE_TIME =
            DateTimeFormatter.ofPattern("h:mm a", Locale.US);
    private static final DateTimeFormatter NEXT_AVAILABLE_DAY =
            DateTimeFormatter.ofPattern("EEEE", Locale.US);

    private final ListingService listingService;
    private final ProviderProfileRepository providerProfileRepository;
    private final ReviewService reviewService;
    private final ProviderVerificationRepository verificationRepository;
    private final ProviderRankingService rankingService;
    private final SlotService slotService;
    private final BookingStatsFacade bookingStatsFacade;
    private final ProviderProfileModerationFacade moderationFacade;

    public SearchServiceImpl(
            ListingService listingService,
            ProviderProfileRepository providerProfileRepository,
            ReviewService reviewService,
            ProviderVerificationRepository verificationRepository,
            ProviderRankingService rankingService
    ) {
        this(listingService, providerProfileRepository, reviewService, verificationRepository,
                rankingService, null, null, null);
    }

    public SearchServiceImpl(
            ListingService listingService,
            ProviderProfileRepository providerProfileRepository,
            ReviewService reviewService,
            ProviderVerificationRepository verificationRepository,
            ProviderRankingService rankingService,
            ObjectProvider<SlotService> slotServiceProvider,
            ObjectProvider<BookingStatsFacade> bookingStatsFacadeProvider
    ) {
        this(listingService, providerProfileRepository, reviewService, verificationRepository,
                rankingService, slotServiceProvider, bookingStatsFacadeProvider, null);
    }

    @Autowired
    public SearchServiceImpl(
            ListingService listingService,
            ProviderProfileRepository providerProfileRepository,
            ReviewService reviewService,
            ProviderVerificationRepository verificationRepository,
            ProviderRankingService rankingService,
            ObjectProvider<SlotService> slotServiceProvider,
            ObjectProvider<BookingStatsFacade> bookingStatsFacadeProvider,
            ObjectProvider<ProviderProfileModerationFacade> moderationFacadeProvider
    ) {
        this.listingService = listingService;
        this.providerProfileRepository = providerProfileRepository;
        this.reviewService = reviewService;
        this.verificationRepository = verificationRepository;
        this.rankingService = rankingService;
        this.slotService = slotServiceProvider == null ? null : slotServiceProvider.getIfAvailable();
        this.bookingStatsFacade = bookingStatsFacadeProvider == null
                ? null
                : bookingStatsFacadeProvider.getIfAvailable();
        this.moderationFacade = moderationFacadeProvider == null
                ? null
                : moderationFacadeProvider.getIfAvailable();
    }

    @Override
    public SearchResponse search(SearchRequest request) {
        rejectUnsupportedFilters(request);
        validateRequest(request);

        String sort = normalizeSort(request.sort());
        Pageable pageable = PageRequest.of(request.page(), request.size(), pageSort(sort));
        Set<String> approvedProviderIds = new LinkedHashSet<>(findApprovedProviderIds());
        Collection<String> eligibleProviderIds;
        if (request.verified()) {
            eligibleProviderIds = approvedProviderIds;
        } else if (moderationFacade != null) {
            eligibleProviderIds = findVisibleProviderIds();
        } else {
            eligibleProviderIds = null;
        }

        if (eligibleProviderIds != null && eligibleProviderIds.isEmpty()) {
            return new SearchResponse(
                    List.of(),
                    request.page(),
                    request.size(),
                    0L,
                    List.of()
            );
        }

        Page<ListingResponse> listingPage = searchListings(request, sort, pageable, eligibleProviderIds);

        List<ListingResponse> listings = listingPage.getContent();
        Set<String> providerIds = distinctProviderIds(listings);
        Map<String, ProviderProfile> profiles = findProfiles(providerIds);
        Map<String, RatingSummaryResponse> ratings = reviewService.getRatingSummaries(providerIds);
        Map<String, PublicProviderMetrics> metricsByProvider = publicMetrics(providerIds);
        Map<SlotService.NextAvailableQuery, Instant> nextStarts = nextAvailableStarts(listings);
        LocalDate today = LocalDate.now(SlotServiceImpl.BUSINESS_ZONE);

        List<ProviderSearchResult> results = new ArrayList<>(listings.size());
        for (ListingResponse listing : listings) {
            String providerId = listing.providerId();
            ProviderProfile profile = profiles.get(providerId);
            RatingSummaryResponse summary = ratings.get(providerId);
            PublicProviderMetrics metrics = metricsByProvider.get(providerId);
            results.add(new ProviderSearchResult(
                    providerId,
                    profile == null ? null : profile.getId(),
                    listing.id(),
                    displayName(profile, listing),
                    listingImage(listing, profile),
                    approvedProviderIds.contains(providerId),
                    rating(summary),
                    reviewCount(summary),
                    listing.categoryName(),
                    listing.description(),
                    location(listing, profile),
                    pricing(listing),
                    listing.coverageRadiusKm(),
                    SearchSupportedFlags.NONE,
                    distanceKm(request, listing),
                    metrics == null ? null : metrics.completionRate(),
                    metrics == null ? null : metrics.responseTimeText(),
                    nextAvailable(nextStarts, providerId, listing.durationMin(), today),
                    List.of(),
                    null
            ));
        }
        if ("best_match".equals(sort)) {
            results = new ArrayList<>(rankingService.rankDeterministic(
                    results, request.q(), request.maxPrice(), request.location()).results());
        }

        return new SearchResponse(
                results,
                listingPage.getNumber(),
                listingPage.getSize(),
                listingPage.getTotalElements(),
                List.of()
        );
    }

    private Page<ListingResponse> searchListings(
            SearchRequest request,
            String sort,
            Pageable pageable,
            Collection<String> verifiedProviderIds
    ) {
        ListingService.PublicListingSearch search = new ListingService.PublicListingSearch(
                trimToNull(request.q()),
                trimToNull(request.location()),
                trimToNull(request.category()),
                request.minPrice(),
                request.maxPrice(),
                request.minRating(),
                request.latitude(),
                request.longitude(),
                request.radiusKm(),
                verifiedProviderIds
        );
        boolean legacyShape = request.minPrice() == null
                && request.minRating() == null
                && request.latitude() == null
                && request.longitude() == null
                && request.radiusKm() == null;
        if (request.availableDate() == null) {
            if (legacyShape) {
                return listingService.searchPublicListings(
                        search.q(), search.location(), search.categoryId(), search.maxPrice(),
                        search.providerIds(), pageable);
            }
            return listingService.searchPublicListings(search, pageable);
        }
        if (slotService == null) {
            return new PageImpl<>(List.of(), pageable, 0L);
        }

        List<ListingResponse> available = new ArrayList<>();
        Map<String, Boolean> availabilityCache = new HashMap<>();
        for (int scanPage = 0; scanPage < MAX_AVAILABILITY_SCAN_PAGES; scanPage++) {
            Page<ListingResponse> page = listingService.searchPublicListings(
                    search, PageRequest.of(scanPage, AVAILABILITY_SCAN_SIZE, pageable.getSort()));
            for (ListingResponse listing : page.getContent()) {
                if (hasAvailability(listing, request.availableDate(), availabilityCache)) {
                    available.add(listing);
                }
            }
            if (!page.hasNext()) {
                break;
            }
        }
        int from = (int) Math.min(pageable.getOffset(), available.size());
        int to = Math.min(from + pageable.getPageSize(), available.size());
        return new PageImpl<>(available.subList(from, to), pageable, available.size());
    }

    private boolean hasAvailability(
            ListingResponse listing,
            LocalDate date,
            Map<String, Boolean> cache
    ) {
        if (listing.providerId() == null || listing.durationMin() == null) {
            return false;
        }
        String key = listing.providerId() + '|' + date + '|' + listing.durationMin();
        return cache.computeIfAbsent(key, ignored -> {
            try {
                AvailableSlotsResponse response = slotService.getAvailableSlots(
                        listing.providerId(), date.toString(), String.valueOf(listing.durationMin()));
                return response != null && response.slots() != null && !response.slots().isEmpty();
            } catch (RuntimeException exception) {
                return false;
            }
        });
    }

    private Map<SlotService.NextAvailableQuery, Instant> nextAvailableStarts(List<ListingResponse> listings) {
        if (slotService == null || listings.isEmpty()) {
            return Map.of();
        }
        Set<SlotService.NextAvailableQuery> queries = new LinkedHashSet<>();
        for (ListingResponse listing : listings) {
            if (listing.providerId() != null && listing.durationMin() != null) {
                queries.add(new SlotService.NextAvailableQuery(listing.providerId(), listing.durationMin()));
            }
        }
        if (queries.isEmpty()) {
            return Map.of();
        }
        try {
            return slotService.findNextAvailableStarts(queries, NEXT_AVAILABILITY_DAYS);
        } catch (RuntimeException exception) {
            return Map.of();
        }
    }

    private static String nextAvailable(
            Map<SlotService.NextAvailableQuery, Instant> starts,
            String providerId,
            Integer durationMin,
            LocalDate today
    ) {
        if (providerId == null || durationMin == null || starts.isEmpty()) {
            return null;
        }
        Instant start = starts.get(new SlotService.NextAvailableQuery(providerId, durationMin));
        return start == null ? null : formatNextAvailable(start, today);
    }

    private static String formatNextAvailable(Instant start, LocalDate today) {
        if (start == null) {
            return null;
        }
        ZonedDateTime local = start.atZone(SlotServiceImpl.BUSINESS_ZONE);
        String time = local.format(NEXT_AVAILABLE_TIME);
        if (local.toLocalDate().equals(today)) {
            return "Today, " + time;
        }
        if (local.toLocalDate().equals(today.plusDays(1))) {
            return "Tomorrow, " + time;
        }
        return local.format(NEXT_AVAILABLE_DAY) + ", " + time;
    }

    private Map<String, PublicProviderMetrics> publicMetrics(Set<String> providerIds) {
        if (bookingStatsFacade == null || providerIds == null || providerIds.isEmpty()) {
            return Map.of();
        }
        try {
            return bookingStatsFacade.getPublicProviderMetrics(providerIds);
        } catch (RuntimeException exception) {
            return Map.of();
        }
    }

    private static Double distanceKm(SearchRequest request, ListingResponse listing) {
        if (request.latitude() == null || request.longitude() == null || listing.location() == null) {
            return null;
        }
        double distance = haversineKm(request.latitude(), request.longitude(),
                listing.location().latitude(), listing.location().longitude());
        return Math.round(distance * 10.0) / 10.0;
    }

    private static double haversineKm(double latitude, double longitude, double otherLatitude,
            double otherLongitude) {
        double earthRadiusKm = 6371.0088;
        double latDistance = Math.toRadians(otherLatitude - latitude);
        double lonDistance = Math.toRadians(otherLongitude - longitude);
        double a = Math.sin(latDistance / 2) * Math.sin(latDistance / 2)
                + Math.cos(Math.toRadians(latitude)) * Math.cos(Math.toRadians(otherLatitude))
                * Math.sin(lonDistance / 2) * Math.sin(lonDistance / 2);
        return earthRadiusKm * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    private void rejectUnsupportedFilters(SearchRequest request) {
        Set<String> present = request.presentParams();
        List<String> unsupported = new ArrayList<>();
        for (String name : present) {
            if (!SUPPORTED_PARAMS.contains(name)) {
                unsupported.add(name);
            }
        }
        if (unsupported.isEmpty()) {
            return;
        }
        unsupported.sort(String::compareTo);
        throw new ApiException(
                HttpStatus.BAD_REQUEST,
                "UNSUPPORTED_SEARCH_FILTER",
                "Unsupported search filters: " + String.join(", ", unsupported)
        );
    }

    private void validateRequest(SearchRequest request) {
        validateLength(request.q(), MAX_TEXT_LENGTH, "q");
        validateLength(request.location(), MAX_TEXT_LENGTH, "location");
        validateLength(request.category(), MAX_CATEGORY_LENGTH, "category");

        if (request.minPrice() != null && request.minPrice().signum() < 0) {
            throw badRequest("INVALID_MIN_PRICE", "minPrice must not be negative");
        }
        if (request.maxPrice() != null && request.maxPrice().signum() < 0) {
            throw badRequest("INVALID_MAX_PRICE", "maxPrice must not be negative");
        }
        if (request.minPrice() != null && request.maxPrice() != null
                && request.minPrice().compareTo(request.maxPrice()) > 0) {
            throw badRequest("INVALID_PRICE_RANGE", "minPrice must not exceed maxPrice");
        }
        if (request.minRating() != null
                && (!Double.isFinite(request.minRating()) || request.minRating() < 0 || request.minRating() > 5)) {
            throw badRequest("INVALID_MIN_RATING", "minRating must be between 0 and 5");
        }
        boolean hasLatitude = request.latitude() != null;
        boolean hasLongitude = request.longitude() != null;
        if (hasLatitude != hasLongitude) {
            throw badRequest("INVALID_COORDINATES", "latitude and longitude must be provided together");
        }
        if (hasLatitude && (request.latitude() < -90 || request.latitude() > 90)) {
            throw badRequest("INVALID_LATITUDE", "latitude must be between -90 and 90");
        }
        if (hasLongitude && (request.longitude() < -180 || request.longitude() > 180)) {
            throw badRequest("INVALID_LONGITUDE", "longitude must be between -180 and 180");
        }
        if (request.radiusKm() != null && (!hasLatitude || request.radiusKm() <= 0 || request.radiusKm() > 100)) {
            throw badRequest("INVALID_RADIUS", "radiusKm must be between 0 and 100 and requires coordinates");
        }
        if ("distance".equals(trimToNull(request.sort())) && !hasLatitude) {
            throw badRequest("DISTANCE_REQUIRES_COORDINATES", "sort=distance requires latitude and longitude");
        }
        if (request.availableDate() != null) {
            LocalDate today = LocalDate.now(SlotServiceImpl.BUSINESS_ZONE);
            if (request.availableDate().isBefore(today)
                    || request.availableDate().isAfter(today.plusDays(365))) {
                throw badRequest("INVALID_AVAILABLE_DATE",
                        "availableDate must be between today and 365 days ahead");
            }
        }
        if (request.page() < DEFAULT_PAGE) {
            throw badRequest("INVALID_PAGE", "page must be greater than or equal to 0");
        }
        if (request.size() < 1 || request.size() > MAX_SIZE) {
            throw badRequest("INVALID_SIZE", "size must be between 1 and " + MAX_SIZE);
        }
    }

    private void validateLength(String value, int maxLength, String paramName) {
        if (value != null && value.length() > maxLength) {
            throw badRequest(
                    "INVALID_SEARCH_PARAM",
                    paramName + " must not exceed " + maxLength + " characters"
            );
        }
    }

    private String normalizeSort(String rawSort) {
        String sort = trimToNull(rawSort);
        if (sort == null) {
            return DEFAULT_SORT;
        }
        if (!SUPPORTED_SORTS.contains(sort)) {
            throw badRequest("INVALID_SORT", "Unsupported sort: " + sort);
        }
        return sort;
    }

    private Sort pageSort(String sort) {
        return switch (sort) {
            case "price_asc" -> Sort.by(Sort.Order.asc("basePrice"), Sort.Order.asc("id"));
            case "price_desc" -> Sort.by(Sort.Order.desc("basePrice"), Sort.Order.asc("id"));
            case "rating" -> Sort.by(Sort.Order.desc("ratingAvg"), Sort.Order.asc("id"));
            case "newest" -> Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
            case "distance" -> Sort.by(Sort.Order.asc("distance"), Sort.Order.asc("id"));
            default -> Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.asc("id"));
        };
    }

    private Collection<String> findApprovedProviderIds() {
        Set<String> approvedProfileIds = new LinkedHashSet<>();
        List<ProviderVerificationRepository.ProviderIdOnly> approved =
                verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED);
        if (approved == null) {
            return approvedProfileIds;
        }
        for (ProviderVerificationRepository.ProviderIdOnly verification : approved) {
            if (verification != null && hasText(verification.getProviderId())) {
                approvedProfileIds.add(verification.getProviderId());
            }
        }
        if (approvedProfileIds.isEmpty()) {
            return approvedProfileIds;
        }

        Set<String> approvedUserIds = new LinkedHashSet<>();
        List<ProviderProfile> profiles = providerProfileRepository.findAllById(approvedProfileIds);
        if (profiles == null) {
            return approvedUserIds;
        }
        for (ProviderProfile profile : profiles) {
            if (profile != null
                    && hasText(profile.getUserId())
                    && profile.getActivityStatus() != ProviderProfileActivityStatus.PAUSED
                    && (moderationFacade == null || moderationFacade.isProfilePubliclyVisible(profile.getId()))) {
                approvedUserIds.add(profile.getUserId());
            }
        }
        return approvedUserIds;
    }

    private Collection<String> findVisibleProviderIds() {
        List<ProviderProfile> profiles = providerProfileRepository.findAll();
        if (profiles == null || profiles.isEmpty()) {
            return Set.of();
        }
        Set<String> visibleUserIds = new LinkedHashSet<>();
        for (ProviderProfile profile : profiles) {
            if (profile != null
                    && hasText(profile.getUserId())
                    && profile.getActivityStatus() != ProviderProfileActivityStatus.PAUSED
                    && moderationFacade.isProfilePubliclyVisible(profile.getId())) {
                visibleUserIds.add(profile.getUserId());
            }
        }
        return visibleUserIds;
    }

    private Set<String> distinctProviderIds(List<ListingResponse> listings) {
        Set<String> ids = new LinkedHashSet<>();
        for (ListingResponse listing : listings) {
            if (listing.providerId() != null && !listing.providerId().isBlank()) {
                ids.add(listing.providerId());
            }
        }
        return ids;
    }

    private Map<String, ProviderProfile> findProfiles(Set<String> providerIds) {
        Map<String, ProviderProfile> profiles = new LinkedHashMap<>();
        if (providerIds.isEmpty()) {
            return profiles;
        }
        List<ProviderProfile> found = providerProfileRepository.findAllByUserIdIn(providerIds);
        if (found == null) {
            return profiles;
        }
        for (ProviderProfile profile : found) {
            if (profile != null && profile.getUserId() != null) {
                profiles.put(profile.getUserId(), profile);
            }
        }
        return profiles;
    }

    private Double rating(RatingSummaryResponse summary) {
        if (summary == null || summary.reviewCount() == 0) {
            return null;
        }
        return summary.averageRating();
    }

    private Long reviewCount(RatingSummaryResponse summary) {
        return summary == null ? null : summary.reviewCount();
    }

    private String displayName(ProviderProfile profile, ListingResponse listing) {
        if (profile != null && hasText(profile.getDisplayName())) {
            return profile.getDisplayName();
        }
        return listing.title();
    }

    private String listingImage(ListingResponse listing, ProviderProfile profile) {
        if (hasText(listing.coverImageUrl())) {
            return listing.coverImageUrl();
        }
        if (listing.images() != null) {
            for (String image : listing.images()) {
                if (hasText(image)) {
                    return image;
                }
            }
        }
        return profile == null ? null : profile.getProfileImageUrl();
    }

    private String location(ListingResponse listing, ProviderProfile profile) {
        String listingLocation = joinLocation(listing.district(), listing.baseCity());
        if (listingLocation != null) {
            return listingLocation;
        }
        return profile == null ? null : joinLocation(profile.getDistrict(), profile.getCity());
    }

    private String joinLocation(String first, String second) {
        Set<String> parts = new LinkedHashSet<>();
        if (hasText(first)) {
            parts.add(first.trim());
        }
        if (hasText(second)) {
            parts.add(second.trim());
        }
        return parts.isEmpty() ? null : String.join(", ", parts);
    }

    private PublicPricingResponse pricing(ListingResponse listing) {
        PricingModel model = listing.pricingModel();
        return PublicPricingResponse.from(listing.basePrice(), model, listing.durationMin());
    }

    private static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
