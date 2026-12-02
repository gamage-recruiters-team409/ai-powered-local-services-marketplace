package com.gamagerecruiters.marketplace.modules.search.dto;

import java.util.List;

public record ProviderSearchResult(
        String providerId,
        String profileId,
        String listingId,
        String name,
        String image,
        boolean verified,
        Double rating,
        Long reviewCount,
        String category,
        String description,
        String location,
        PublicPricingResponse pricing,
        Integer coverageRadiusKm,
        SearchSupportedFlags supported,
        Double distanceKm,
        Double completionRate,
        String responseTimeText,
        String nextAvailable,
        List<String> inclusions,
        String cancellationPolicy
) {
    public ProviderSearchResult {
        pricing = pricing == null ? new PublicPricingResponse(null, null, null, null, null) : pricing;
        supported = supported == null ? SearchSupportedFlags.NONE : supported;
        inclusions = inclusions == null ? List.of() : List.copyOf(inclusions);
    }

    public ProviderSearchResult(
            String providerId,
            String profileId,
            String listingId,
            String name,
            String image,
            boolean verified,
            Double rating,
            Long reviewCount,
            String category,
            String description,
            String location,
            PublicPricingResponse pricing,
            Integer coverageRadiusKm,
            SearchSupportedFlags supported
    ) {
        this(providerId, profileId, listingId, name, image, verified, rating, reviewCount, category,
                description, location, pricing, coverageRadiusKm, supported, null, null, null, null,
                List.of(), null);
    }
}
