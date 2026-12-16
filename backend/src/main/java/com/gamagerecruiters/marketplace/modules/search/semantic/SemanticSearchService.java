package com.gamagerecruiters.marketplace.modules.search.semantic;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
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
import com.gamagerecruiters.marketplace.modules.listing.service.CategoryLookupPort;
import com.gamagerecruiters.marketplace.modules.search.dto.ProviderSearchResult;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SearchResponse;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticFilters;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticInterpretation;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchRequest;
import com.gamagerecruiters.marketplace.modules.search.dto.SemanticSearchResponse;
import com.gamagerecruiters.marketplace.modules.search.semantic.IntentExtractionParser.ExtractedIntent;
import com.gamagerecruiters.marketplace.modules.search.service.SearchService;

@Service
public class SemanticSearchService {

    private static final Logger log = LoggerFactory.getLogger(SemanticSearchService.class);

    public static final String STATUS_APPLIED = "APPLIED";
    public static final String STATUS_FALLBACK = "FALLBACK";
    public static final String STATUS_FALLBACK_RATE_LIMITED = "FALLBACK_RATE_LIMITED";

    private static final int MAX_QUERY_CHARS = 120;
    private static final int MAX_SIZE = 24;
    private static final int SEARCH_PAGE_SIZE = 24;
    private static final int MAX_RATING_SCAN_PAGES = 100;
    private static final Set<String> PRESENT_PARAMS = Set.of(
            "q", "location", "category", "maxPrice", "verified", "sort", "page", "size");
    private static final List<String> UNSUPPORTED = List.of("distance/radius", "availability date");

    private final AiGateway aiGateway;
    private final SearchService searchService;
    private final IntentPromptBuilder promptBuilder;
    private final IntentExtractionParser parser;
    private final ObjectProvider<CategoryLookupPort> categoryLookupPortProvider;
    private final ProviderRankingService rankingService;
    private final AiExecutionCoordinator executionCoordinator;
    private final int aiTimeoutSeconds;

    public SemanticSearchService(
            AiGateway aiGateway,
            SearchService searchService,
            IntentPromptBuilder promptBuilder,
            IntentExtractionParser parser,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ProviderRankingService rankingService,
            @Value("${app.ai.semantic.timeout-seconds:20}") int aiTimeoutSeconds
    ) {
        this(aiGateway, searchService, promptBuilder, parser, categoryLookupPortProvider,
                rankingService, AiExecutionCoordinator.withDefaultConcurrency(), aiTimeoutSeconds);
    }

    @Autowired
    public SemanticSearchService(
            AiGateway aiGateway,
            SearchService searchService,
            IntentPromptBuilder promptBuilder,
            IntentExtractionParser parser,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ProviderRankingService rankingService,
            AiExecutionCoordinator executionCoordinator,
            @Value("${app.ai.semantic.timeout-seconds:20}") int aiTimeoutSeconds
    ) {
        this.aiGateway = aiGateway;
        this.searchService = searchService;
        this.promptBuilder = promptBuilder;
        this.parser = parser;
        this.categoryLookupPortProvider = categoryLookupPortProvider;
        this.rankingService = rankingService;
        this.executionCoordinator = executionCoordinator == null
                ? AiExecutionCoordinator.withDefaultConcurrency()
                : executionCoordinator;
        this.aiTimeoutSeconds = aiTimeoutSeconds;
    }

    public SemanticSearchResponse search(SemanticSearchRequest request) {
        return search(request, null);
    }

    public SemanticSearchResponse search(SemanticSearchRequest request, String apiKeyOverride) {
        validate(request);
        String query = IntentPromptBuilder.sanitizeQuery(request.query());
        String location = normalizedLocation(request.location());

        List<CategoryLookupPort.CategorySnapshot> categories = activeCategories();
        AiOutcome outcome = extractIntent(query, categories, apiKeyOverride);
        ExtractedIntent intent = outcome.intent();
        SemanticFilters parsedFilters = intent == null ? SemanticFilters.empty() : intent.filters();
        List<String> assumptions = new ArrayList<>();
        List<String> unsupported = new ArrayList<>(UNSUPPORTED);

        String normalizedQuery = intent == null
                ? query
                : IntentPromptBuilder.sanitizeQuery(intent.normalizedQuery());
        String categoryLabel = trimToNull(parsedFilters.category());
        String categoryId = resolveCategoryId(categoryLabel, categories, assumptions);
        if (categoryId != null) {
            categoryLabel = canonicalCategoryName(categoryId, categories);
        }
        if (trimToNull(parsedFilters.location()) != null) {
            assumptions.add("Location was taken from the search form.");
        }
        assumptions.add("Only verified providers are included.");
        if (intent != null) {
            assumptions.addAll(intent.assumptions());
            unsupported.addAll(intent.unsupported());
        } else {
            FallbackIntent fallbackIntent = fallbackIntent(query, categories);
            if (categoryId == null && fallbackIntent.categoryId() != null) {
                categoryId = fallbackIntent.categoryId();
                categoryLabel = canonicalCategoryName(categoryId, categories);
                assumptions.add("Category was inferred from the search text.");
            }
            if (fallbackIntent.query() != null) {
                normalizedQuery = fallbackIntent.query();
            }
        }

        SearchPage page = searchPage(
                normalizedQuery,
                location,
                categoryId,
                parsedFilters.maxPrice(),
                parsedFilters.minRating(),
                request.page(),
                request.size(),
                assumptions
        );
        if (page.totalCount() == 0 && !normalizedQuery.equalsIgnoreCase(query)) {
            SearchPage originalPage = searchPage(
                    query,
                    location,
                    categoryId,
                    parsedFilters.maxPrice(),
                    parsedFilters.minRating(),
                    request.page(),
                    request.size(),
                    assumptions
            );
            if (originalPage.totalCount() > 0) {
                page = originalPage;
                normalizedQuery = query;
                assumptions.add("Original query text was used after simplified search returned no results.");
            }
        }
        if (page.totalCount() == 0 && categoryId != null && normalizedQuery != null && !normalizedQuery.isBlank()) {
            SearchPage categoryOnlyPage = searchPage(
                    null,
                    location,
                    categoryId,
                    parsedFilters.maxPrice(),
                    parsedFilters.minRating(),
                    request.page(),
                    request.size(),
                    assumptions
            );
            if (categoryOnlyPage.totalCount() > 0) {
                page = categoryOnlyPage;
                assumptions.add("Keyword text was too narrow; the matched category was used instead.");
            }
        }

        SemanticFilters filters = new SemanticFilters(
                categoryId == null ? null : categoryLabel,
                location,
                parsedFilters.maxPrice(),
                true,
                parsedFilters.minRating(),
                parsedFilters.date()
        );
        ProviderRankingService.RankedResults ranked = STATUS_FALLBACK_RATE_LIMITED.equals(outcome.status())
                ? rankingService.rankDeterministic(
                        page.results(), normalizedQuery, parsedFilters.maxPrice(), location)
                : rankingService.rank(
                        page.results(), normalizedQuery, parsedFilters.maxPrice(), location, apiKeyOverride);
        return new SemanticSearchResponse(
                ranked.results(),
                page.page(),
                page.size(),
                page.totalCount(),
                new SemanticInterpretation(
                        outcome.status(),
                        normalizedQuery,
                        filters,
                        dedupe(assumptions),
                        dedupe(unsupported)
                ),
                ranked.ranking()
        );
    }

    public SemanticSearchResponse fallbackSearch(SemanticSearchRequest request, String status) {
        validate(request);
        String query = IntentPromptBuilder.sanitizeQuery(request.query());
        String location = normalizedLocation(request.location());
        List<String> assumptions = new ArrayList<>();
        assumptions.add("Only verified providers are included.");
        List<CategoryLookupPort.CategorySnapshot> categories = activeCategories();
        FallbackIntent fallbackIntent = fallbackIntent(query, categories);
        String normalizedQuery = fallbackIntent.query() != null ? fallbackIntent.query() : query;
        String categoryId = fallbackIntent.categoryId();
        String categoryLabel = categoryId == null ? null : canonicalCategoryName(categoryId, categories);
        if (categoryId != null) {
            assumptions.add("Category was inferred from the search text.");
        }
        if (fallbackIntent.query() != null && !fallbackIntent.query().equalsIgnoreCase(query)) {
            assumptions.add("Keyword text was simplified for fallback search.");
        }
        SearchPage page = searchPage(
                normalizedQuery,
                location,
                categoryId,
                null,
                null,
                request.page(),
                request.size(),
                assumptions
        );
        if (page.totalCount() == 0 && !normalizedQuery.equalsIgnoreCase(query)) {
            SearchPage originalPage = searchPage(
                    query,
                    location,
                    categoryId,
                    null,
                    null,
                    request.page(),
                    request.size(),
                    assumptions
            );
            if (originalPage.totalCount() > 0) {
                page = originalPage;
                normalizedQuery = query;
                assumptions.add("Original query text was used after simplified search returned no results.");
            }
        }
        if (page.totalCount() == 0 && categoryId != null && normalizedQuery != null && !normalizedQuery.isBlank()) {
            SearchPage categoryOnlyPage = searchPage(
                    null,
                    location,
                    categoryId,
                    null,
                    null,
                    request.page(),
                    request.size(),
                    assumptions
            );
            if (categoryOnlyPage.totalCount() > 0) {
                page = categoryOnlyPage;
                assumptions.add("Keyword text was too narrow; the matched category was used instead.");
            }
        }
        SemanticFilters filters = new SemanticFilters(categoryLabel, location, null, true, null, null);
        ProviderRankingService.RankedResults ranked = rankingService.rankDeterministic(
                page.results(), normalizedQuery, null, location);
        return new SemanticSearchResponse(
                ranked.results(),
                page.page(),
                page.size(),
                page.totalCount(),
                new SemanticInterpretation(
                        status,
                        normalizedQuery,
                        filters,
                        dedupe(assumptions),
                        dedupe(UNSUPPORTED)
                ),
                ranked.ranking()
        );
    }

    public void validate(SemanticSearchRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            throw badRequest("INVALID_QUERY", "query must not be blank");
        }
        if (request.query().length() > MAX_QUERY_CHARS) {
            throw badRequest("INVALID_QUERY", "query must not exceed " + MAX_QUERY_CHARS + " characters");
        }
        if (request.page() < 0) {
            throw badRequest("INVALID_PAGE", "page must be greater than or equal to 0");
        }
        if (request.size() < 1 || request.size() > MAX_SIZE) {
            throw badRequest("INVALID_SIZE", "size must be between 1 and " + MAX_SIZE);
        }
    }

    private AiOutcome extractIntent(
            String query,
            List<CategoryLookupPort.CategorySnapshot> categories,
            String apiKeyOverride
    ) {
        try {
            AiGenerationResult generated = executionCoordinator.execute(
                    Duration.ofSeconds(Math.max(1, aiTimeoutSeconds)),
                    () -> generate(
                            promptBuilder.build(query, categoryLabels(categories)),
                            apiKeyOverride));
            return new AiOutcome(parser.parse(generated.content()), STATUS_APPLIED);
        } catch (RuntimeException failure) {
            String status = isRateLimited(failure) ? STATUS_FALLBACK_RATE_LIMITED : STATUS_FALLBACK;
            log.warn("Semantic AI extraction failed status={} cause={}", status,
                    failure.getClass().getSimpleName());
            return new AiOutcome(null, status);
        }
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

    private SearchPage searchPage(
            String query,
            String location,
            String categoryId,
            BigDecimal maxPrice,
            Double minRating,
            int page,
            int size,
            List<String> assumptions
    ) {
        SearchPage result = searchPageOnce(query, location, categoryId, maxPrice, minRating, page, size, assumptions);
        if (result.totalCount() == 0 && query != null && categoryId != null) {
            SearchPage broadened = searchPageOnce(
                    null, location, categoryId, maxPrice, minRating, page, size, assumptions);
            if (broadened.totalCount() > 0) {
                assumptions.add("Keyword text was too narrow; the matched category was used instead.");
                return broadened;
            }
        }
        return result;
    }

    private SearchPage searchPageOnce(
            String query,
            String location,
            String categoryId,
            BigDecimal maxPrice,
            Double minRating,
            int page,
            int size,
            List<String> assumptions
    ) {
        if (minRating == null) {
            SearchResponse response = searchService.search(searchRequest(
                    query, location, categoryId, maxPrice, page, size));
            return new SearchPage(response.results(), response.page(), response.size(), response.totalCount(), false);
        }

        List<ProviderSearchResult> matching = new ArrayList<>();
        boolean truncated = false;
        for (int candidatePage = 0; candidatePage < MAX_RATING_SCAN_PAGES; candidatePage++) {
            SearchResponse chunk = searchService.search(searchRequest(
                    query, location, categoryId, maxPrice, candidatePage, SEARCH_PAGE_SIZE));
            for (ProviderSearchResult result : chunk.results()) {
                if (result.rating() != null && result.rating() >= minRating) {
                    matching.add(result);
                }
            }
            long scanned = (long) (candidatePage + 1) * SEARCH_PAGE_SIZE;
            if (chunk.results().isEmpty() || scanned >= chunk.totalCount()) {
                break;
            }
            if (candidatePage == MAX_RATING_SCAN_PAGES - 1) {
                truncated = true;
            }
        }
        if (truncated) {
            assumptions.add("Rating filtering covered only the first "
                    + MAX_RATING_SCAN_PAGES * SEARCH_PAGE_SIZE + " matching listings.");
        }

        long fromLong = (long) page * size;
        int from = fromLong > matching.size() ? matching.size() : (int) fromLong;
        int to = Math.min(from + size, matching.size());
        return new SearchPage(
                matching.subList(from, to), page, size, matching.size(), truncated);
    }

    private SearchRequest searchRequest(
            String query,
            String location,
            String categoryId,
            BigDecimal maxPrice,
            int page,
            int size
    ) {
        return new SearchRequest(
                query,
                location,
                categoryId,
                maxPrice,
                true,
                "recommended",
                page,
                size,
                PRESENT_PARAMS
        );
    }

    private List<CategoryLookupPort.CategorySnapshot> activeCategories() {
        if (categoryLookupPortProvider == null) {
            return List.of();
        }
        CategoryLookupPort port = categoryLookupPortProvider.getIfAvailable();
        if (port == null) {
            return List.of();
        }
        try {
            List<CategoryLookupPort.CategorySnapshot> found = port.findActiveCategories();
            return found == null ? List.of() : found;
        } catch (RuntimeException failure) {
            return List.of();
        }
    }

    private List<String> categoryLabels(List<CategoryLookupPort.CategorySnapshot> categories) {
        List<String> labels = new ArrayList<>();
        for (CategoryLookupPort.CategorySnapshot category : categories) {
            if (category != null && category.name() != null && !category.name().isBlank()) {
                labels.add(category.name());
            }
        }
        return labels;
    }

    private String resolveCategoryId(
            String label,
            List<CategoryLookupPort.CategorySnapshot> categories,
            List<String> assumptions
    ) {
        if (label == null) {
            return null;
        }
        String normalized = label.toLowerCase(Locale.ROOT);
        for (CategoryLookupPort.CategorySnapshot category : categories) {
            if (category == null || category.id() == null || category.name() == null) {
                continue;
            }
            if (normalized.equals(category.id().toLowerCase(Locale.ROOT))
                    || normalized.equals(category.name().toLowerCase(Locale.ROOT))) {
                return category.id();
            }
        }
        List<CategoryLookupPort.CategorySnapshot> partial = new ArrayList<>();
        for (CategoryLookupPort.CategorySnapshot category : categories) {
            if (category == null || category.id() == null || category.name() == null) {
                continue;
            }
            String name = category.name().toLowerCase(Locale.ROOT);
            if (name.startsWith(normalized) || normalized.startsWith(name)
                    || name.contains(normalized) || normalized.contains(name)) {
                partial.add(category);
            }
        }
        if (partial.size() == 1) {
            return partial.get(0).id();
        }
        assumptions.add("Unrecognized category was ignored.");
        return null;
    }

    private String canonicalCategoryName(String categoryId, List<CategoryLookupPort.CategorySnapshot> categories) {
        for (CategoryLookupPort.CategorySnapshot category : categories) {
            if (category != null && categoryId.equals(category.id())) {
                return category.name();
            }
        }
        return null;
    }

    private FallbackIntent fallbackIntent(String query, List<CategoryLookupPort.CategorySnapshot> categories) {
        if (query == null || query.isBlank()) {
            return new FallbackIntent(null, null);
        }
        String loweredQuery = query.toLowerCase(Locale.ROOT);
        String matchedCategoryId = null;
        String matchedCategoryName = null;
        if (categories != null) {
            for (CategoryLookupPort.CategorySnapshot category : categories) {
                if (category == null || !category.active() || category.id() == null || category.name() == null) {
                    continue;
                }
                String name = category.name().trim();
                if (name.isEmpty()) {
                    continue;
                }
                if (containsCategoryName(loweredQuery, name.toLowerCase(Locale.ROOT))) {
                    if (matchedCategoryName == null || name.length() > matchedCategoryName.length()) {
                        matchedCategoryId = category.id();
                        matchedCategoryName = name;
                    }
                }
            }
        }

        String working = query;
        if (matchedCategoryName != null) {
            // Remove the matched category name/token when categoryId is inferred to avoid redundant query text.
            working = removeCategoryName(working, matchedCategoryName);
            working = removeCategoryTokens(working, matchedCategoryName);
        }
        String simplified = simplifyFallbackQuery(working);
        if (simplified == null && matchedCategoryId == null) {
            // No category inferred: only strip obvious filler/stop words from the original query.
            simplified = simplifyFallbackQuery(query);
        }
        if (simplified != null && simplified.equalsIgnoreCase(query.trim())) {
            simplified = null;
        }
        return new FallbackIntent(matchedCategoryId, simplified);
    }

    private boolean containsCategoryName(String loweredQuery, String loweredCategoryName) {
        String pattern = "\\b" + java.util.regex.Pattern.quote(loweredCategoryName) + "\\b";
        if (java.util.regex.Pattern.compile(pattern).matcher(loweredQuery).find()) {
            return true;
        }
        List<String> categoryTokens = new ArrayList<>();
        for (String token : loweredCategoryName.split("[^a-z0-9]+")) {
            if (token.length() >= 4) {
                categoryTokens.add(token);
            }
        }
        if (categoryTokens.isEmpty()) {
            return false;
        }
        String[] queryTokens = loweredQuery.split("[^a-z0-9]+");
        // Multi-word categories: require all significant tokens present to avoid false positives (e.g. "home" != "Home Cleaning").
        if (categoryTokens.size() > 1) {
            for (String categoryToken : categoryTokens) {
                boolean found = false;
                for (String queryToken : queryTokens) {
                    if (queryToken.length() < 4) {
                        continue;
                    }
                    if (categoryToken.equals(queryToken)
                            || (categoryToken.length() >= 5 && queryToken.startsWith(categoryToken.substring(0, 5)))
                            || (queryToken.length() >= 5 && categoryToken.startsWith(queryToken.substring(0, 5)))) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    return false;
                }
            }
            return true;
        }
        // Single-word category: allow a conservative token/prefix match.
        String categoryToken = categoryTokens.get(0);
        for (String queryToken : queryTokens) {
            if (queryToken.length() < 4) {
                continue;
            }
            if (categoryToken.equals(queryToken)
                    || (categoryToken.length() >= 5 && queryToken.startsWith(categoryToken.substring(0, 5)))
                    || (queryToken.length() >= 5 && categoryToken.startsWith(queryToken.substring(0, 5)))) {
                return true;
            }
        }
        return false;
    }

    private String removeCategoryName(String query, String categoryName) {
        String pattern = "(?i)\\b" + java.util.regex.Pattern.quote(categoryName) + "\\b";
        return query.replaceAll(pattern, " ");
    }

    private String removeCategoryTokens(String query, String categoryName) {
        if (query == null || categoryName == null) {
            return query;
        }
        String[] categoryTokens = categoryName.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
        String[] queryTokens = query.split("\\s+");
        List<String> kept = new ArrayList<>();
        for (String queryToken : queryTokens) {
            String lowered = queryToken.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
            boolean categoryTokenMatch = false;
            for (String categoryToken : categoryTokens) {
                if (categoryToken.length() < 4 || lowered.length() < 4) {
                    continue;
                }
                if (lowered.equals(categoryToken)
                        || (categoryToken.length() >= 5 && lowered.startsWith(categoryToken.substring(0, 5)))
                        || (lowered.length() >= 5 && categoryToken.startsWith(lowered.substring(0, 5)))) {
                    categoryTokenMatch = true;
                    break;
                }
            }
            if (!categoryTokenMatch) {
                kept.add(queryToken);
            }
        }
        return String.join(" ", kept);
    }

    private String simplifyFallbackQuery(String value) {
        if (value == null) {
            return null;
        }
        // Preserve sanitized/redacted placeholders and avoid guessing intent.
        if (value.indexOf('[') >= 0 || value.indexOf(']') >= 0) {
            return null;
        }
        String cleaned = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (cleaned.isEmpty()) {
            return null;
        }
        String[] rawTokens = cleaned.split(" ");
        Set<String> stopwords = Set.of(
                "a", "an", "and", "any", "anyone", "around", "asap", "at", "be", "can",
                "find", "for", "get", "help", "i", "in", "is", "looking", "me", "my",
                "near", "need", "needed", "please", "provider", "providers", "service",
                "services", "someone", "somebody", "the", "to", "urgently", "want", "wanted", "with");
        List<String> tokens = new ArrayList<>();
        boolean removedNoise = false;
        for (String token : rawTokens) {
            if (token.isBlank()) {
                continue;
            }
            if (token.length() < 2 || stopwords.contains(token) || tokens.contains(token)) {
                removedNoise = true;
                continue;
            }
            tokens.add(token);
            if (tokens.size() == 6) {
                break;
            }
        }
        if (tokens.isEmpty() || !removedNoise) {
            return null;
        }
        return String.join(" ", tokens);
    }

    private record FallbackIntent(String categoryId, String query) {
    }

    private List<String> dedupe(List<String> values) {
        return List.copyOf(new LinkedHashSet<>(values));
    }

    private String normalizedLocation(String value) {
        String location = trimToNull(value);
        if (location != null && location.length() > MAX_QUERY_CHARS) {
            return location.substring(0, MAX_QUERY_CHARS);
        }
        return location;
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    private record AiOutcome(ExtractedIntent intent, String status) {
    }

    private record SearchPage(
            List<ProviderSearchResult> results,
            int page,
            int size,
            long totalCount,
            boolean truncated
    ) {
    }
}
