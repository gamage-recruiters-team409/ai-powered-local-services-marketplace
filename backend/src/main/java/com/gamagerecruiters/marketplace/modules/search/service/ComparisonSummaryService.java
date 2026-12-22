package com.gamagerecruiters.marketplace.modules.search.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiExecutionCoordinator;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGateway;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationRequest;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGenerationResult;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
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

@Service
public class ComparisonSummaryService {

    private static final Logger log = LoggerFactory.getLogger(ComparisonSummaryService.class);

    public static final String STATUS_APPLIED = "APPLIED";
    public static final String STATUS_FALLBACK = "FALLBACK";
    public static final String STATUS_FALLBACK_RATE_LIMITED = "FALLBACK_RATE_LIMITED";

    private static final int MIN_PROVIDERS = 2;
    private static final int MAX_PROVIDERS = 3;

    private final ListingService listingService;
    private final ProviderProfileRepository profileRepository;
    private final ProviderVerificationRepository verificationRepository;
    private final AiGateway aiGateway;
    private final ComparisonPromptBuilder promptBuilder;
    private final AiExecutionCoordinator executionCoordinator;
    private final ProviderProfileModerationFacade moderationFacade;
    private final int aiTimeoutSeconds;

    public ComparisonSummaryService(
            ListingService listingService,
            ProviderProfileRepository profileRepository,
            ProviderVerificationRepository verificationRepository,
            AiGateway aiGateway,
            ComparisonPromptBuilder promptBuilder,
            @Value("${app.ai.comparison.timeout-seconds:10}") int aiTimeoutSeconds
    ) {
        this(listingService, profileRepository, verificationRepository, aiGateway, promptBuilder,
                AiExecutionCoordinator.withDefaultConcurrency(), null, aiTimeoutSeconds);
    }

    @Autowired
    public ComparisonSummaryService(
            ListingService listingService,
            ProviderProfileRepository profileRepository,
            ProviderVerificationRepository verificationRepository,
            AiGateway aiGateway,
            ComparisonPromptBuilder promptBuilder,
            AiExecutionCoordinator executionCoordinator,
            ObjectProvider<ProviderProfileModerationFacade> moderationFacadeProvider,
            @Value("${app.ai.comparison.timeout-seconds:10}") int aiTimeoutSeconds
    ) {
        this.listingService = listingService;
        this.profileRepository = profileRepository;
        this.verificationRepository = verificationRepository;
        this.aiGateway = aiGateway;
        this.promptBuilder = promptBuilder;
        this.executionCoordinator = executionCoordinator == null
                ? AiExecutionCoordinator.withDefaultConcurrency()
                : executionCoordinator;
        this.moderationFacade = moderationFacadeProvider == null
                ? null
                : moderationFacadeProvider.getIfAvailable();
        this.aiTimeoutSeconds = aiTimeoutSeconds;
    }

    public ComparisonSummaryResponse summarize(ComparisonSummaryRequest request, String apiKeyOverride) {
        List<ComparisonCandidate> candidates = loadCandidates(request);
        try {
            AiGenerationRequest generationRequest = promptBuilder.build(candidates);
            AiGenerationResult generated = executionCoordinator.execute(
                    Duration.ofSeconds(Math.max(1, aiTimeoutSeconds)),
                    () -> generate(generationRequest, apiKeyOverride));
            String summary = ComparisonPromptBuilder.sanitizeSummary(generated.content());
            if (summary == null || !ComparisonPromptBuilder.isGrounded(summary, candidates)) {
                log.warn("Comparison AI summary failed grounding check status={}", STATUS_FALLBACK);
                return response(candidates, fallbackSummary(candidates), STATUS_FALLBACK);
            }
            return response(candidates, summary, STATUS_APPLIED);
        } catch (RuntimeException failure) {
            String status = isRateLimited(failure) ? STATUS_FALLBACK_RATE_LIMITED : STATUS_FALLBACK;
            log.warn("Comparison AI summary failed status={} cause={}", status,
                    failure.getClass().getSimpleName());
            return response(candidates, fallbackSummary(candidates), status);
        }
    }

    public ComparisonSummaryResponse fallback(ComparisonSummaryRequest request, String status) {
        List<ComparisonCandidate> candidates = loadCandidates(request);
        return response(candidates, fallbackSummary(candidates), status);
    }

    public void validate(ComparisonSummaryRequest request) {
        normalizeIds(request == null ? null : request.listingIds());
    }

    private List<ComparisonCandidate> loadCandidates(ComparisonSummaryRequest request) {
        List<String> ids = normalizeIds(request == null ? null : request.listingIds());
        List<ListingResponse> listings = listingService.getListingsByIds(ids);
        Map<String, ListingResponse> byId = new HashMap<>();
        for (ListingResponse listing : listings) {
            if (listing != null
                    && listing.id() != null
                    && listing.status() != null
                    && ListingStatus.PUBLIC_DISCOVERY_STATUSES.contains(listing.status())) {
                byId.put(listing.id(), listing);
            }
        }
        if (byId.size() != ids.size()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "COMPARISON_UNAVAILABLE",
                    "One or more selected providers are no longer available for comparison");
        }

        Set<String> providerUserIds = new LinkedHashSet<>();
        for (String id : ids) {
            String providerId = byId.get(id).providerId();
            if (providerId != null && !providerId.isBlank()) {
                providerUserIds.add(providerId);
            }
        }
        Map<String, ProviderProfile> profileByUserId = new HashMap<>();
        if (!providerUserIds.isEmpty()) {
            for (ProviderProfile profile : profileRepository.findAllByUserIdIn(providerUserIds)) {
                if (profile != null && profile.getUserId() != null) {
                    profileByUserId.put(profile.getUserId(), profile);
                }
            }
        }
        Set<String> approvedProfileIds = new LinkedHashSet<>();
        for (ProviderVerificationRepository.ProviderIdOnly verification :
                verificationRepository.findProviderIdsByStatus(ProviderVerificationStatus.APPROVED)) {
            if (verification != null && verification.getProviderId() != null
                    && !verification.getProviderId().isBlank()) {
                approvedProfileIds.add(verification.getProviderId());
            }
        }

        List<ComparisonCandidate> candidates = new ArrayList<>(ids.size());
        for (String id : ids) {
            ListingResponse listing = byId.get(id);
            ProviderProfile profile = profileByUserId.get(listing.providerId());
            if (profile == null
                    || profile.getId() == null
                    || profile.getActivityStatus() == ProviderProfileActivityStatus.PAUSED
                    || !approvedProfileIds.contains(profile.getId())
                    || (moderationFacade != null && !moderationFacade.isProfilePubliclyVisible(profile.getId()))) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "COMPARISON_UNAVAILABLE",
                        "One or more selected providers are not eligible for comparison");
            }
            String providerName = firstNonBlank(profile.getDisplayName(), listing.title());
            candidates.add(new ComparisonCandidate(
                    listing.id(),
                    providerName,
                    listing.title(),
                    listing.categoryName(),
                    listing.description(),
                    listing.basePrice(),
                    listing.pricingModel() == null ? null : listing.pricingModel().name(),
                    listing.durationMin(),
                    listing.ratingAvg(),
                    listing.ratingCount(),
                    firstNonBlank(listing.baseCity(), listing.district()),
                    listing.coverageRadiusKm()));
        }
        return candidates;
    }

    private List<String> normalizeIds(Collection<String> rawIds) {
        if (rawIds == null || rawIds.isEmpty()) {
            throw badRequest("At least 2 listingIds are required for comparison");
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (String rawId : rawIds) {
            if (rawId == null || rawId.isBlank()) {
                throw badRequest("listingIds must not contain blank values");
            }
            ids.add(rawId.trim());
        }
        if (ids.size() < MIN_PROVIDERS || ids.size() > MAX_PROVIDERS) {
            throw badRequest("Comparison requires between 2 and 3 unique listingIds");
        }
        return List.copyOf(ids);
    }

    private AiGenerationResult generate(AiGenerationRequest request, String apiKeyOverride) {
        if (apiKeyOverride == null || apiKeyOverride.isBlank()) {
            return aiGateway.generate(request);
        }
        return aiGateway.generate(request, apiKeyOverride);
    }

    private boolean isRateLimited(Throwable failure) {
        Throwable current = failure;
        while (current != null) {
            if (current instanceof AiGatewayException gatewayException
                    && gatewayException.getErrorCode() == AiGatewayErrorCode.RATE_LIMITED) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private static ComparisonSummaryResponse response(
            List<ComparisonCandidate> candidates,
            String summary,
            String status
    ) {
        return new ComparisonSummaryResponse(
                summary,
                status,
                candidates.stream().map(ComparisonCandidate::listingId).toList());
    }

    private static String fallbackSummary(List<ComparisonCandidate> candidates) {
        if (candidates.isEmpty()) {
            return "Comparison data is not available right now.";
        }
        String names = String.join(", ", candidates.stream()
                .map(ComparisonCandidate::providerName)
                .filter(name -> name != null && !name.isBlank())
                .toList());
        ComparisonCandidate bestRated = null;
        for (ComparisonCandidate candidate : candidates) {
            if (candidate.rating() != null
                    && (bestRated == null || candidate.rating() > bestRated.rating())) {
                bestRated = candidate;
            }
        }
        ComparisonCandidate lowestPrice = null;
        for (ComparisonCandidate candidate : candidates) {
            if (candidate.startingPrice() != null
                    && (lowestPrice == null
                    || candidate.startingPrice().compareTo(lowestPrice.startingPrice()) < 0)) {
                lowestPrice = candidate;
            }
        }
        StringBuilder summary = new StringBuilder("Comparing ").append(names).append('.');
        if (bestRated != null) {
            summary.append(' ').append(bestRated.providerName())
                    .append(" has the highest customer rating at ")
                    .append(bestRated.rating()).append(" out of 5.");
        } else {
            summary.append(" Customer ratings are not provided.");
        }
        if (lowestPrice != null) {
            summary.append(' ').append(lowestPrice.providerName())
                    .append(" has the lowest listed starting price at ")
                    .append(lowestPrice.startingPrice().stripTrailingZeros().toPlainString()).append('.');
        } else {
            summary.append(" Starting prices are not provided.");
        }
        summary.append(" Compare coverage, response times, and cancellation terms before choosing.");
        return summary.toString();
    }

    private static String firstNonBlank(String first, String second) {
        if (first != null && !first.isBlank()) {
            return first;
        }
        return second;
    }

    private static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_COMPARISON_REQUEST", message);
    }

    public record ComparisonCandidate(
            String listingId,
            String providerName,
            String listingTitle,
            String category,
            String description,
            BigDecimal startingPrice,
            String pricingModel,
            Integer durationMinutes,
            Double rating,
            Integer reviewCount,
            String city,
            Integer coverageRadiusKm
    ) {
    }
}
