package com.gamagerecruiters.marketplace.modules.listing.service;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.bson.types.Decimal128;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.security.OwnershipChecker;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitService;
import com.gamagerecruiters.marketplace.modules.customer.service.DistrictCatalog;
import com.gamagerecruiters.marketplace.modules.listing.domain.AddOnItem;
import com.gamagerecruiters.marketplace.modules.listing.domain.ExecutionModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ServiceListing;
import com.gamagerecruiters.marketplace.modules.listing.dto.AddOnItemRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.AddOnItemResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.CreateListingRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.GeoPointDto;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingModerationRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ModerationDecision;
import com.gamagerecruiters.marketplace.modules.listing.dto.PriceSnapshotResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ProviderListingDashboardSummaryResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ProvinceGeoDto;
import com.gamagerecruiters.marketplace.modules.listing.dto.UpdateListingRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.UpdateListingStatusRequest;
import com.gamagerecruiters.marketplace.modules.listing.mapper.ListingMapper;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingRepository;
import com.gamagerecruiters.marketplace.modules.listing.service.CategoryLookupPort.CategorySnapshot;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingContentScreeningService.ScreeningResult;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingMediaValidator.ValidatedMedia;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingRatingPort.ListingRatingSnapshot;

@Service
public class ListingServiceImpl implements ListingService {

    private static final int MIN_PUBLISH_TITLE_LENGTH = 10;
    private static final int MIN_PUBLISH_DESCRIPTION_LENGTH = 50;
    private static final int DEFAULT_DRAFT_COVERAGE_RADIUS_KM = 15;
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final BigDecimal MIN_BASE_PRICE = new BigDecimal("100.00");
    private static final BigDecimal MIN_ADD_ON_PRICE = new BigDecimal("0.01");
    private static final BigDecimal MAX_MONETARY_AMOUNT = new BigDecimal("10000000.00");
    private static final int MIN_ADD_ON_TITLE_LENGTH = 2;
    private static final int MAX_ADD_ON_TITLE_LENGTH = 80;
    private static final Pattern SAFE_ADD_ON_ID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{1,64}$");
    private static final Pattern CLOUDINARY_VERSION_SEGMENT = Pattern.compile("/image/upload/v\\d+/");
    private static final Pattern SUPPORTED_IMAGE_EXT_SUFFIX = Pattern.compile("\\.(jpg|jpeg|png|webp)$", Pattern.CASE_INSENSITIVE);
    private static final String MANAGED_MEDIA_FOLDER_PREFIX = "localserve/service-listings/";
    private static final String MANAGED_MEDIA_URL_REGEX = "res\\.cloudinary\\.com|localserve/service-listings";
    private static final String BUCKET_LISTING_CREATE = "listing-create";
    private static final int CREATE_RATE_LIMIT_MAX_REQUESTS = 20;
    private static final Duration CREATE_RATE_LIMIT_WINDOW = Duration.ofMinutes(15);
    private static final String BUCKET_LISTING_MEDIA_UPLOAD = "listing-media-upload";
    private static final int MEDIA_UPLOAD_RATE_LIMIT_MAX_REQUESTS = 30;
    private static final Duration MEDIA_UPLOAD_RATE_LIMIT_WINDOW = Duration.ofMinutes(15);
    private static final String BUCKET_LISTING_MEDIA_DELETE = "listing-media-delete";
    private static final int MEDIA_DELETE_RATE_LIMIT_MAX_REQUESTS = 30;
    private static final Duration MEDIA_DELETE_RATE_LIMIT_WINDOW = Duration.ofMinutes(15);
    private static final Sort RECOMMENDED_LISTING_SORT =
            Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.asc("id"));

    private final ListingRepository listingRepository;
    private final ListingMapper listingMapper;
    private final ListingMediaValidator mediaValidator;
    private final ListingContentScreeningService contentScreeningService;
    private final ProviderEligibilityChecker providerEligibilityChecker;
    private final SriLankaDistrictGeoService districtGeoService;
    private final ObjectProvider<CategoryLookupPort> categoryLookupPortProvider;
    private final ObjectProvider<RateLimitService> rateLimitServiceProvider;
    private final MongoTemplate mongoTemplate;
    private final ObjectProvider<ListingRatingPort> listingRatingPortProvider;
    private final ObjectProvider<ListingMediaUploadService> mediaUploadServiceProvider;
    private final ListingMediaLifecycleCoordinator mediaLifecycleCoordinator;

    public ListingServiceImpl(
            ListingRepository listingRepository,
            ListingMapper listingMapper,
            ListingMediaValidator mediaValidator,
            ListingContentScreeningService contentScreeningService,
            ProviderEligibilityChecker providerEligibilityChecker,
            DistrictCatalog districtCatalog,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider
    ) {
        this(
                listingRepository,
                listingMapper,
                mediaValidator,
                contentScreeningService,
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                null,
                null
        );
    }

    public ListingServiceImpl(
            ListingRepository listingRepository,
            ListingMapper listingMapper,
            ListingMediaValidator mediaValidator,
            ListingContentScreeningService contentScreeningService,
            ProviderEligibilityChecker providerEligibilityChecker,
            SriLankaDistrictGeoService districtGeoService,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ObjectProvider<RateLimitService> rateLimitServiceProvider
    ) {
        this(
                listingRepository,
                listingMapper,
                mediaValidator,
                contentScreeningService,
                providerEligibilityChecker,
                districtGeoService,
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                null
        );
    }

    public ListingServiceImpl(
            ListingRepository listingRepository,
            ListingMapper listingMapper,
            ListingMediaValidator mediaValidator,
            ListingContentScreeningService contentScreeningService,
            ProviderEligibilityChecker providerEligibilityChecker,
            SriLankaDistrictGeoService districtGeoService,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ObjectProvider<RateLimitService> rateLimitServiceProvider,
            MongoTemplate mongoTemplate
    ) {
        this(
                listingRepository,
                listingMapper,
                mediaValidator,
                contentScreeningService,
                providerEligibilityChecker,
                districtGeoService,
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null
        );
    }

    public ListingServiceImpl(
            ListingRepository listingRepository,
            ListingMapper listingMapper,
            ListingMediaValidator mediaValidator,
            ListingContentScreeningService contentScreeningService,
            ProviderEligibilityChecker providerEligibilityChecker,
            SriLankaDistrictGeoService districtGeoService,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ObjectProvider<RateLimitService> rateLimitServiceProvider,
            MongoTemplate mongoTemplate,
            ObjectProvider<ListingRatingPort> listingRatingPortProvider
    ) {
        this(
                listingRepository,
                listingMapper,
                mediaValidator,
                contentScreeningService,
                providerEligibilityChecker,
                districtGeoService,
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                listingRatingPortProvider,
                null
        );
    }

    public ListingServiceImpl(
            ListingRepository listingRepository,
            ListingMapper listingMapper,
            ListingMediaValidator mediaValidator,
            ListingContentScreeningService contentScreeningService,
            ProviderEligibilityChecker providerEligibilityChecker,
            SriLankaDistrictGeoService districtGeoService,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ObjectProvider<RateLimitService> rateLimitServiceProvider,
            MongoTemplate mongoTemplate,
            ObjectProvider<ListingRatingPort> listingRatingPortProvider,
            ObjectProvider<ListingMediaUploadService> mediaUploadServiceProvider
    ) {
        this(
                listingRepository,
                listingMapper,
                mediaValidator,
                contentScreeningService,
                providerEligibilityChecker,
                districtGeoService,
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                listingRatingPortProvider,
                mediaUploadServiceProvider,
                new ListingMediaLifecycleCoordinator()
        );
    }

    @Autowired
    public ListingServiceImpl(
            ListingRepository listingRepository,
            ListingMapper listingMapper,
            ListingMediaValidator mediaValidator,
            ListingContentScreeningService contentScreeningService,
            ProviderEligibilityChecker providerEligibilityChecker,
            SriLankaDistrictGeoService districtGeoService,
            ObjectProvider<CategoryLookupPort> categoryLookupPortProvider,
            ObjectProvider<RateLimitService> rateLimitServiceProvider,
            MongoTemplate mongoTemplate,
            ObjectProvider<ListingRatingPort> listingRatingPortProvider,
            ObjectProvider<ListingMediaUploadService> mediaUploadServiceProvider,
            ListingMediaLifecycleCoordinator mediaLifecycleCoordinator
    ) {
        this.listingRepository = listingRepository;
        this.listingMapper = listingMapper;
        this.mediaValidator = mediaValidator;
        this.contentScreeningService = contentScreeningService;
        this.providerEligibilityChecker = providerEligibilityChecker;
        this.districtGeoService = districtGeoService;
        this.categoryLookupPortProvider = categoryLookupPortProvider;
        this.rateLimitServiceProvider = rateLimitServiceProvider;
        this.mongoTemplate = mongoTemplate;
        this.listingRatingPortProvider = listingRatingPortProvider;
        this.mediaUploadServiceProvider = mediaUploadServiceProvider;
        this.mediaLifecycleCoordinator = mediaLifecycleCoordinator != null
                ? mediaLifecycleCoordinator
                : new ListingMediaLifecycleCoordinator();
    }

    @Override
    public ListingResponse createListing(String providerUserId, CreateListingRequest request) {
        boolean saveAsDraft = Boolean.TRUE.equals(request.saveAsDraft());
        boolean publishing = !saveAsDraft;
        providerEligibilityChecker.assertEligibleToManageListing(providerUserId, publishing);
        checkCreateRateLimit(providerUserId);

        CategorySnapshot category = resolveActiveCategoryHierarchy(request.categoryId());
        Instant now = Instant.now();

        ServiceListing listing = new ServiceListing();
        listing.setProviderId(providerUserId);
        listing.setCategoryId(category.id());
        listing.setRatingAvg(0.0);
        listing.setRatingCount(0);
        listing.setCreatedAt(now);
        listing.setUpdatedAt(now);

        applyValidatedPayload(
                listing,
                request.title(),
                request.description(),
                request.pricingModel(),
                request.basePrice(),
                request.durationMin(),
                request.executionModel(),
                request.district(),
                request.baseCity(),
                request.location(),
                request.coverageRadiusKm(),
                request.serviceAreas(),
                request.images(),
                request.coverImageUrl(),
                request.addOns(),
                publishing
        );

        if (saveAsDraft) {
            listing.setStatus(ListingStatus.DRAFT);
            listing.setModerationFlags(List.of());
            listing.setModerationReason(null);
        } else {
            applyPublishScreening(listing, ListingStatus.ACTIVE);
        }

        ListingMediaUploadService mediaService = resolveMediaUploadService();
        Set<String> managedAssetKeys = extractManagedAssetLockKeys(mediaService, collectListingImageUrls(listing));
        ServiceListing saved = mediaLifecycleCoordinator.executeWithAssetLocks(managedAssetKeys, () -> {
            mediaLifecycleCoordinator.assertAttachable(providerUserId, managedAssetKeys);
            return saveListingSafely(listing);
        });
        return listingMapper.toResponse(saved, category, true);
    }

    @Override
    public Page<ListingSummaryResponse> getMyListings(
            String providerUserId,
            ListingStatus status,
            String search,
            Pageable pageable
    ) {
        return getMyListings(providerUserId, status, search, null, pageable);
    }

    @Override
    public Page<ListingSummaryResponse> getMyListings(
            String providerUserId,
            ListingStatus status,
            String search,
            Boolean categoryInactive,
            Pageable pageable
    ) {
        if (providerUserId == null || providerUserId.isBlank()) {
            throw new AccessDeniedException("Authentication is required to view your listings");
        }
        String trimmedSearch = search == null ? "" : search.trim();
        Pageable effectivePageable = normalizeBoundedPageable(pageable, DEFAULT_PAGE_SIZE, Sort.unsorted());

        if (categoryInactive != null || requiresComputedSort(effectivePageable.getSort())) {
            List<ServiceListing> all = listingRepository.findByProviderIdOrderByUpdatedAtDesc(providerUserId);
            String searchLower = trimmedSearch.toLowerCase(Locale.ROOT);
            List<ServiceListing> filtered = all == null ? List.of() : all.stream()
                    .filter(item -> status == null || item.getStatus() == status)
                    .filter(item -> searchLower.isEmpty()
                            || (item.getTitle() != null && item.getTitle().toLowerCase(Locale.ROOT).contains(searchLower)))
                    .toList();

            Map<String, CategorySnapshot> categories = resolveEffectiveCategoriesForPage(filtered);
            List<ServiceListing> categoryFiltered = new ArrayList<>();
            for (ServiceListing item : filtered) {
                CategorySnapshot cat = categories.get(item.getCategoryId());
                boolean effectiveCategoryActive = cat != null && cat.active();
                if (categoryInactive != null && effectiveCategoryActive == categoryInactive) {
                    continue;
                }
                categoryFiltered.add(item);
            }

            boolean sortsByRating = sortsByProperty(effectivePageable.getSort(), "ratingAvg");
            int total = categoryFiltered.size();
            long rawOffset = (long) effectivePageable.getPageNumber() * effectivePageable.getPageSize();
            int fromIndex = (int) Math.min(rawOffset, total);
            int toIndex = (int) Math.min((long) fromIndex + effectivePageable.getPageSize(), total);

            if (sortsByRating) {
                Map<String, ListingRatingSnapshot> ratings = resolveEffectiveRatingsForPage(categoryFiltered);
                List<ListingSummaryResponse> mapped = new ArrayList<>(total);
                for (ServiceListing item : categoryFiltered) {
                    mapped.add(listingMapper.toSummaryResponse(
                            item, categories.get(item.getCategoryId()), true, ratings.get(item.getId())));
                }
                mapped.sort(buildSummaryComparator(effectivePageable.getSort()));
                return new PageImpl<>(mapped.subList(fromIndex, toIndex), effectivePageable, total);
            }

            Map<String, ServiceListing> entityById = new HashMap<>(total);
            List<ListingSummaryResponse> sortable = new ArrayList<>(total);
            for (ServiceListing item : categoryFiltered) {
                if (item.getId() != null) {
                    entityById.put(item.getId(), item);
                }
                sortable.add(listingMapper.toSummaryResponse(item, categories.get(item.getCategoryId()), true, null));
            }
            sortable.sort(buildSummaryComparator(effectivePageable.getSort()));
            List<ListingSummaryResponse> pageSlice = sortable.subList(fromIndex, toIndex);
            List<ServiceListing> sliceEntities = new ArrayList<>(pageSlice.size());
            for (ListingSummaryResponse summary : pageSlice) {
                ServiceListing entity = entityById.get(summary.id());
                if (entity != null) {
                    sliceEntities.add(entity);
                }
            }
            Map<String, ListingRatingSnapshot> sliceRatings = resolveEffectiveRatingsForPage(sliceEntities);
            List<ListingSummaryResponse> hydratedSlice = new ArrayList<>(pageSlice.size());
            for (ListingSummaryResponse summary : pageSlice) {
                ServiceListing entity = entityById.get(summary.id());
                if (entity != null) {
                    hydratedSlice.add(listingMapper.toSummaryResponse(
                            entity, categories.get(entity.getCategoryId()), true, sliceRatings.get(entity.getId())));
                } else {
                    hydratedSlice.add(summary);
                }
            }
            return new PageImpl<>(hydratedSlice, effectivePageable, total);
        }

        Page<ServiceListing> page;
        if (trimmedSearch.isEmpty()) {
            page = status == null
                    ? listingRepository.findByProviderIdOrderByUpdatedAtDesc(providerUserId, effectivePageable)
                    : listingRepository.findByProviderIdAndStatusOrderByUpdatedAtDesc(providerUserId, status, effectivePageable);
        } else {
            page = status == null
                    ? listingRepository.findByProviderIdAndTitleContainingIgnoreCaseOrderByUpdatedAtDesc(
                            providerUserId, trimmedSearch, effectivePageable)
                    : listingRepository.findByProviderIdAndStatusAndTitleContainingIgnoreCaseOrderByUpdatedAtDesc(
                            providerUserId, status, trimmedSearch, effectivePageable);
        }

        Map<String, CategorySnapshot> categories = resolveEffectiveCategoriesForPage(page.getContent());
        Map<String, ListingRatingSnapshot> ratings = resolveEffectiveRatingsForPage(page.getContent());
        return page.map(item -> listingMapper.toSummaryResponse(
                item, categories.get(item.getCategoryId()), true, ratings.get(item.getId())));
    }

    private Pageable normalizeBoundedPageable(Pageable pageable, int defaultSize, Sort defaultSortIfUnsorted) {
        if (pageable == null || pageable.isUnpaged()) {
            Sort sort = pageable != null && pageable.getSort().isSorted()
                    ? pageable.getSort()
                    : defaultSortIfUnsorted;
            return PageRequest.of(0, defaultSize, sort);
        }
        int safePage = Math.max(0, pageable.getPageNumber());
        int safeSize = Math.min(Math.max(1, pageable.getPageSize()), MAX_PAGE_SIZE);
        Sort sort = pageable.getSort().isUnsorted() && defaultSortIfUnsorted.isSorted()
                ? defaultSortIfUnsorted
                : pageable.getSort();
        if (safePage == pageable.getPageNumber()
                && safeSize == pageable.getPageSize()
                && sort.equals(pageable.getSort())) {
            return pageable;
        }
        return PageRequest.of(safePage, safeSize, sort);
    }

    private boolean sortsByProperty(Sort sort, String propertyName) {
        if (sort == null || sort.isUnsorted()) {
            return false;
        }
        for (Sort.Order order : sort) {
            if (propertyName.equals(order.getProperty())) {
                return true;
            }
        }
        return false;
    }

    private boolean requiresComputedSort(Sort sort) {
        if (sort == null || sort.isUnsorted()) {
            return false;
        }
        for (Sort.Order order : sort) {
            String property = order.getProperty();
            boolean isDefaultUpdatedDesc = "updatedAt".equals(property) && order.isDescending();
            if (!isDefaultUpdatedDesc) {
                return true;
            }
        }
        return false;
    }

    private Comparator<ListingSummaryResponse> buildSummaryComparator(Sort sort) {
        Comparator<ListingSummaryResponse> idTieBreaker = Comparator.comparing(
                ListingSummaryResponse::id,
                Comparator.nullsLast(Comparator.naturalOrder())
        );
        Comparator<ListingSummaryResponse> fallbackRecency = Comparator.comparing(
                ListingSummaryResponse::updatedAt,
                Comparator.nullsLast(Comparator.reverseOrder())
        ).thenComparing(idTieBreaker);
        if (sort == null || sort.isUnsorted()) {
            return fallbackRecency;
        }

        Comparator<ListingSummaryResponse> combined = null;
        for (Sort.Order order : sort) {
            Comparator<ListingSummaryResponse> step = switch (order.getProperty()) {
                case "basePrice" -> Comparator.comparing(
                        ListingSummaryResponse::basePrice,
                        order.isAscending()
                                ? Comparator.nullsLast(Comparator.naturalOrder())
                                : Comparator.nullsLast(Comparator.reverseOrder())
                );
                case "ratingAvg" -> {
                    Comparator<ListingSummaryResponse> avgCmp = order.isAscending()
                            ? Comparator.comparingDouble(ListingSummaryResponse::ratingAvg)
                            : Comparator.comparingDouble(ListingSummaryResponse::ratingAvg).reversed();
                    yield avgCmp.thenComparing(
                            Comparator.comparingInt(ListingSummaryResponse::ratingCount).reversed()
                    );
                }
                case "updatedAt" -> Comparator.comparing(
                        ListingSummaryResponse::updatedAt,
                        order.isAscending()
                                ? Comparator.nullsLast(Comparator.naturalOrder())
                                : Comparator.nullsLast(Comparator.reverseOrder())
                );
                default -> fallbackRecency;
            };
            combined = combined == null ? step : combined.thenComparing(step);
        }
        return combined == null ? fallbackRecency : combined.thenComparing(fallbackRecency);
    }

    @Override
    public ProviderListingDashboardSummaryResponse getMyListingsSummary(String providerUserId) {
        if (providerUserId == null || providerUserId.isBlank()) {
            throw new AccessDeniedException("Authentication is required to view listing summary");
        }
        List<ServiceListing> all = listingRepository.findByProviderIdOrderByUpdatedAtDesc(providerUserId);
        Map<String, CategorySnapshot> categories = resolveEffectiveCategoriesForPage(all);

        long active = 0;
        long paused = 0;
        long draft = 0;
        long archived = 0;
        long flagged = 0;
        long rejected = 0;
        long categoryInactive = 0;
        long bookable = 0;

        for (ServiceListing item : all) {
            switch (item.getStatus()) {
                case ACTIVE -> active++;
                case PAUSED -> paused++;
                case DRAFT -> draft++;
                case ARCHIVED -> archived++;
                case FLAGGED -> flagged++;
                case REJECTED -> rejected++;
            }
            CategorySnapshot cat = categories.get(item.getCategoryId());
            boolean effectiveCategoryActive = cat != null && cat.active();
            if (!effectiveCategoryActive) {
                categoryInactive++;
            }
            if (listingMapper.isAvailableForBooking(item, effectiveCategoryActive)) {
                bookable++;
            }
        }

        return new ProviderListingDashboardSummaryResponse(
                all.size(),
                active,
                paused,
                draft,
                archived,
                flagged,
                rejected,
                categoryInactive,
                bookable
        );
    }

    @Override
    public ListingResponse getListingById(String id) {
        return getListingForViewer(id, CurrentUser.getUserId(), CurrentUser.getRole());
    }

    @Override
    public List<ListingResponse> getListingsByIds(Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> orderedIds = new LinkedHashSet<>();
        for (String id : ids) {
            if (id != null && !id.isBlank()) {
                orderedIds.add(id.trim());
            }
        }
        if (orderedIds.isEmpty()) {
            return List.of();
        }

        List<ServiceListing> found = listingRepository.findAllById(orderedIds);
        Map<String, ServiceListing> byId = new HashMap<>();
        for (ServiceListing listing : found) {
            if (isPubliclyReadable(listing)) {
                byId.put(listing.getId(), listing);
            }
        }
        if (byId.isEmpty()) {
            return List.of();
        }

        List<ServiceListing> publicListings = new ArrayList<>(byId.values());
        Map<String, CategorySnapshot> categories = resolveEffectiveCategoriesForPage(publicListings);
        Map<String, ListingRatingSnapshot> ratings = resolveEffectiveRatingsForPage(publicListings);
        List<ListingResponse> responses = new ArrayList<>();
        for (String id : orderedIds) {
            ServiceListing listing = byId.get(id);
            if (listing != null) {
                responses.add(listingMapper.toResponse(
                        listing,
                        categories.get(listing.getCategoryId()),
                        false,
                        ratings.get(listing.getId())
                ));
            }
        }
        return responses;
    }

    @Override
    public Page<ListingResponse> searchPublicListings(PublicListingSearch search, Pageable pageable) {
        requireMongoTemplate();
        Pageable effectivePageable = normalizeBoundedPageable(pageable, DEFAULT_PAGE_SIZE, RECOMMENDED_LISTING_SORT);
        Collection<String> providerIds = search == null ? null : search.providerIds();

        if (providerIds != null && providerIds.isEmpty()) {
            return new PageImpl<>(List.of(), effectivePageable, 0L);
        }

        List<CategorySnapshot> activeCategories = findActiveCategoriesOrNull();
        Criteria criteria = buildPublicListingCriteria(search, activeCategories);

        boolean sortByDistance = effectivePageable.getSort().getOrderFor("distance") != null;
        boolean radiusFilter = search != null && search.latitude() != null && search.longitude() != null
                && search.radiusKm() != null && search.radiusKm() > 0;
        List<ServiceListing> content;
        long total;
        if (sortByDistance || radiusFilter) {
            List<ServiceListing> all = new ArrayList<>(mongoTemplate.find(new Query(criteria), ServiceListing.class));
            if (radiusFilter) {
                double radius = search.radiusKm();
                all.removeIf(listing -> {
                    Double distance = distanceKm(search, listing);
                    return distance == null || distance > radius;
                });
            }
            all.sort(listingComparator(search, effectivePageable));
            int from = (int) Math.min(effectivePageable.getOffset(), all.size());
            int to = Math.min(from + effectivePageable.getPageSize(), all.size());
            content = all.subList(from, to);
            total = all.size();
        } else {
            content = mongoTemplate.find(new Query(criteria).with(effectivePageable), ServiceListing.class);
            total = mongoTemplate.count(new Query(criteria), ServiceListing.class);
        }

        Map<String, CategorySnapshot> categories =
                resolveEffectiveCategoriesForPage(content, activeCategories);
        Map<String, ListingRatingSnapshot> ratings = resolveEffectiveRatingsForPage(content);
        return new PageImpl<>(
                content.stream()
                        .map(listing -> listingMapper.toResponse(
                                listing,
                                categories.get(listing.getCategoryId()),
                                false,
                                ratings.get(listing.getId())))
                        .toList(),
                effectivePageable,
                total
        );
    }

    private static Comparator<ServiceListing> listingComparator(
            PublicListingSearch search,
            Pageable pageable
    ) {
        Comparator<ServiceListing> comparator = (left, right) -> 0;
        for (Sort.Order order : pageable.getSort()) {
            Comparator<ServiceListing> next = switch (order.getProperty()) {
                case "distance" -> Comparator.comparing(
                        (ServiceListing listing) -> distanceKm(search, listing),
                        Comparator.nullsLast(Double::compareTo));
                case "basePrice" -> Comparator.comparing(
                        ServiceListing::getBasePrice, Comparator.nullsLast(BigDecimal::compareTo));
                case "ratingAvg" -> Comparator.comparingDouble(ServiceListing::getRatingAvg);
                case "createdAt" -> Comparator.comparing(
                        ServiceListing::getCreatedAt, Comparator.nullsLast(Instant::compareTo));
                case "updatedAt" -> Comparator.comparing(
                        ServiceListing::getUpdatedAt, Comparator.nullsLast(Instant::compareTo));
                case "id" -> Comparator.comparing(
                        ServiceListing::getId, Comparator.nullsLast(String::compareTo));
                default -> (left, right) -> 0;
            };
            if (order.isDescending()) {
                next = next.reversed();
            }
            comparator = comparator.thenComparing(next);
        }
        return comparator.thenComparing(ServiceListing::getId, Comparator.nullsLast(String::compareTo));
    }

    private static Double distanceKm(PublicListingSearch search, ServiceListing listing) {
        if (search == null || search.latitude() == null || search.longitude() == null
                || listing.getLocation() == null) {
            return null;
        }
        return haversineKm(search.latitude(), search.longitude(),
                listing.getLocation().getY(), listing.getLocation().getX());
    }

    static double haversineKm(double latitude, double longitude, double otherLatitude, double otherLongitude) {
        double earthRadiusKm = 6371.0088;
        double latDistance = Math.toRadians(otherLatitude - latitude);
        double lonDistance = Math.toRadians(otherLongitude - longitude);
        double a = Math.sin(latDistance / 2) * Math.sin(latDistance / 2)
                + Math.cos(Math.toRadians(latitude)) * Math.cos(Math.toRadians(otherLatitude))
                * Math.sin(lonDistance / 2) * Math.sin(lonDistance / 2);
        return earthRadiusKm * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    @Override
    public List<ListingResponse> getPublicListingsByProviderId(String providerId) {
        requireMongoTemplate();
        String trimmedProviderId = trimToNull(providerId);
        if (trimmedProviderId == null) {
            return List.of();
        }

        List<CategorySnapshot> activeCategories = findActiveCategoriesOrNull();
        Criteria criteria = buildPublicListingCriteria(
                new PublicListingSearch(null, null, null, null, null, null, null, null, null, null),
                activeCategories)
                .and("providerId").is(trimmedProviderId);
        List<ServiceListing> listings = mongoTemplate.find(
                new Query(criteria).with(RECOMMENDED_LISTING_SORT), ServiceListing.class);
        Map<String, CategorySnapshot> categories =
                resolveEffectiveCategoriesForPage(listings, activeCategories);
        Map<String, ListingRatingSnapshot> ratings = resolveEffectiveRatingsForPage(listings);
        return listings.stream()
                .map(listing -> listingMapper.toResponse(
                        listing,
                        categories.get(listing.getCategoryId()),
                        false,
                        ratings.get(listing.getId())))
                .toList();
    }

    @Override
    public ListingResponse getListingForViewer(String id, String currentUserIdOrNull, Role currentRoleOrNull) {
        ServiceListing listing = findEntityOrThrow(id);
        boolean isOwner = currentUserIdOrNull != null && currentUserIdOrNull.equals(listing.getProviderId());
        boolean isModeratorViewer = currentRoleOrNull == Role.MODERATOR || currentRoleOrNull == Role.SUPER_ADMIN;

        if (!isPubliclyReadable(listing) && !isOwner && !isModeratorViewer) {
            throw new ResourceNotFoundException("LISTING_NOT_FOUND", "Listing not found");
        }

        CategorySnapshot category = resolveEffectiveCategory(listing.getCategoryId());
        ListingRatingSnapshot liveRating = resolveEffectiveRating(listing.getId());
        return listingMapper.toResponse(listing, category, isOwner || isModeratorViewer, liveRating);
    }

    @Override
    public ListingResponse updateListing(String providerUserId, String id, UpdateListingRequest request) {
        ServiceListing existing = findEntityOrThrow(id);
        OwnershipChecker.assertOwner(providerUserId, existing.getProviderId());

        if (!existing.getStatus().isProviderEditable()) {
            throw new ResourceConflictException("LISTING_ARCHIVED", "Archived listings cannot be modified");
        }

        ListingStatus currentStatus = existing.getStatus();
        if (currentStatus != ListingStatus.DRAFT && Boolean.TRUE.equals(request.saveAsDraft())) {
            throw new ResourceConflictException(
                    "INVALID_STATUS_TRANSITION",
                    "Published or moderated listings cannot revert to DRAFT"
            );
        }

        boolean keepAsDraft = currentStatus == ListingStatus.DRAFT && !Boolean.FALSE.equals(request.saveAsDraft());
        boolean publishing = !keepAsDraft;
        providerEligibilityChecker.assertEligibleToManageListing(providerUserId, publishing);

        List<String> previousImages = collectListingImageUrls(existing);

        CategorySnapshot category = resolveActiveCategoryHierarchy(request.categoryId());
        existing.setCategoryId(category.id());

        applyValidatedPayload(
                existing,
                request.title(),
                request.description(),
                request.pricingModel(),
                request.basePrice(),
                request.durationMin(),
                request.executionModel(),
                request.district(),
                request.baseCity(),
                request.location(),
                request.coverageRadiusKm(),
                request.serviceAreas(),
                request.images(),
                request.coverImageUrl(),
                request.addOns(),
                publishing
        );

        applyEditStatusAndScreening(existing, currentStatus, keepAsDraft);
        existing.setUpdatedAt(Instant.now());

        ListingMediaUploadService mediaService = resolveMediaUploadService();
        Set<String> managedAssetKeys = extractManagedAssetLockKeys(mediaService, collectListingImageUrls(existing));
        ServiceListing saved = mediaLifecycleCoordinator.executeWithAssetLocks(managedAssetKeys, () -> {
            mediaLifecycleCoordinator.assertAttachable(providerUserId, managedAssetKeys);
            return saveListingSafely(existing);
        });
        cleanupRemovedMediaBestEffort(providerUserId, saved, previousImages);
        return listingMapper.toResponse(saved, category, true, resolveEffectiveRating(saved.getId()));
    }

    @Override
    public ListingResponse updateListingStatus(
            String providerUserId,
            String id,
            UpdateListingStatusRequest request
    ) {
        ServiceListing existing = findEntityOrThrow(id);
        OwnershipChecker.assertOwner(providerUserId, existing.getProviderId());

        ListingStatus current = existing.getStatus();
        ListingStatus target = request.status();
        if (!current.canProviderTransitionTo(target)) {
            throw new ResourceConflictException(
                    "INVALID_STATUS_TRANSITION",
                    "Listing cannot transition from " + current + " to " + target
            );
        }

        CategorySnapshot category = resolveEffectiveCategory(existing.getCategoryId());
        if (target == ListingStatus.ACTIVE) {
            providerEligibilityChecker.assertEligibleToManageListing(providerUserId, true);
            category = resolveActiveCategoryHierarchy(existing.getCategoryId());
            validatePublishPrerequisitesForExisting(existing);
            applyPublishScreening(existing, ListingStatus.ACTIVE);
            existing.setHiddenByProviderSuspension(false);
        } else {
            existing.setStatus(target);
            if (target == ListingStatus.ARCHIVED) {
                existing.setHiddenByProviderSuspension(false);
            }
        }

        existing.setUpdatedAt(Instant.now());
        ServiceListing saved;
        if (target == ListingStatus.ACTIVE) {
            ListingMediaUploadService mediaService = resolveMediaUploadService();
            Set<String> managedAssetKeys = extractManagedAssetLockKeys(mediaService, collectListingImageUrls(existing));
            saved = mediaLifecycleCoordinator.executeWithAssetLocks(managedAssetKeys, () -> {
                mediaLifecycleCoordinator.assertAttachable(providerUserId, managedAssetKeys);
                return saveListingSafely(existing);
            });
        } else {
            saved = saveListingSafely(existing);
        }
        return listingMapper.toResponse(saved, category, true, resolveEffectiveRating(saved.getId()));
    }

    @Override
    public ListingResponse getListingForModeration(String id) {
        ServiceListing listing = findEntityOrThrow(id);
        CategorySnapshot category = resolveEffectiveCategory(listing.getCategoryId());
        return listingMapper.toResponse(listing, category, true, resolveEffectiveRating(listing.getId()));
    }

    @Override
    public Page<ListingSummaryResponse> getModerationQueue(ListingStatus status, Pageable pageable) {
        ListingStatus effectiveStatus = status == null ? ListingStatus.FLAGGED : status;
        Pageable effectivePageable = normalizeBoundedPageable(pageable, DEFAULT_PAGE_SIZE, Sort.unsorted());
        Page<ServiceListing> page = listingRepository.findByStatusOrderByCreatedAtAsc(effectiveStatus, effectivePageable);
        Map<String, CategorySnapshot> categories = resolveEffectiveCategoriesForPage(page.getContent());
        Map<String, ListingRatingSnapshot> ratings = resolveEffectiveRatingsForPage(page.getContent());
        return page.map(item -> listingMapper.toSummaryResponse(
                item, categories.get(item.getCategoryId()), true, ratings.get(item.getId())));
    }

    @Override
    public ListingResponse moderateListing(
            String moderatorUserId,
            String id,
            ListingModerationRequest request
    ) {
        if (moderatorUserId == null || moderatorUserId.isBlank()) {
            throw new AccessDeniedException("Moderator identity could not be resolved");
        }

        ServiceListing existing = findEntityOrThrow(id);
        ListingStatus targetStatus = request.decision() == ModerationDecision.APPROVE
                ? ListingStatus.ACTIVE
                : ListingStatus.REJECTED;

        if (!existing.getStatus().canModeratorTransitionTo(targetStatus)) {
            throw new ResourceConflictException(
                    "INVALID_MODERATION_STATE",
                    "Only FLAGGED listings can be moderated cleanly; current status is " + existing.getStatus()
            );
        }

        String trimmedReason = request.reason() == null ? null : request.reason().trim();
        if (request.decision() == ModerationDecision.REJECT && (trimmedReason == null || trimmedReason.isEmpty())) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "MODERATION_REASON_REQUIRED",
                    "A non-blank reason is required when rejecting a flagged listing"
            );
        }

        CategorySnapshot category;
        if (targetStatus == ListingStatus.ACTIVE) {
            providerEligibilityChecker.assertEligibleToManageListing(existing.getProviderId(), true);
            category = resolveActiveCategoryHierarchy(existing.getCategoryId());
            existing.setHiddenByProviderSuspension(false);
            existing.setModerationFlags(List.of());
            existing.setModerationReason(trimmedReason == null || trimmedReason.isEmpty() ? null : trimmedReason);
        } else {
            category = resolveEffectiveCategory(existing.getCategoryId());
            existing.setModerationReason(trimmedReason);
        }

        Instant now = Instant.now();
        existing.setStatus(targetStatus);
        existing.setModeratedBy(moderatorUserId);
        existing.setModeratedAt(now);
        existing.setUpdatedAt(now);

        ServiceListing saved = saveListingSafely(existing);
        return listingMapper.toResponse(saved, category, true, resolveEffectiveRating(saved.getId()));
    }

    @Override
    public PriceSnapshotResponse getListingPriceSnapshot(String listingId, List<String> selectedAddOnIds) {
        ServiceListing listing = findEntityOrThrow(listingId);
        if (listing.getStatus() != ListingStatus.ACTIVE || listing.isHiddenByProviderSuspension()) {
            throw new ResourceConflictException(
                    "LISTING_NOT_BOOKABLE",
                    "Price snapshots can only be captured for active available listings"
            );
        }

        providerEligibilityChecker.assertEligibleToManageListing(listing.getProviderId(), true);

        CategorySnapshot category = resolveActiveCategoryHierarchy(listing.getCategoryId());
        BigDecimal commissionRate = category.commissionRate() != null
                ? category.commissionRate()
                : BigDecimal.ZERO;

        List<AddOnItemResponse> selectedAddOnResponses = resolveSelectedAddOns(listing, selectedAddOnIds);

        // basePrice represents the price for the full configured listing.durationMin across both
        // FIXED and HOURLY models (FR-LIST-005); pricingModel and baseDurationMin are preserved
        // on the snapshot should WP05/WP07 later introduce variable booking-duration scaling.
        BigDecimal totalPrice = listing.getBasePrice();
        int totalDuration = listing.getDurationMin();
        for (AddOnItemResponse addOn : selectedAddOnResponses) {
            totalPrice = totalPrice.add(addOn.extraPrice());
            totalDuration += addOn.extraDurationMin();
        }

        return new PriceSnapshotResponse(
                listing.getId(),
                listing.getProviderId(),
                listing.getCategoryId(),
                listing.getTitle(),
                listing.getPricingModel(),
                listing.getBasePrice(),
                listing.getDurationMin(),
                commissionRate,
                selectedAddOnResponses,
                totalPrice,
                totalDuration,
                Instant.now()
        );
    }

    @Override
    public void updateProviderSuspensionVisibility(String providerId, boolean suspended) {
        Instant now = Instant.now();
        if (suspended) {
            List<ServiceListing> activeListings =
                    listingRepository.findByProviderIdAndStatus(providerId, ListingStatus.ACTIVE);
            for (ServiceListing listing : activeListings) {
                listing.setStatus(ListingStatus.PAUSED);
                listing.setHiddenByProviderSuspension(true);
                listing.setUpdatedAt(now);
            }
            if (!activeListings.isEmpty()) {
                saveAllListingsSafely(activeListings);
            }
            return;
        }

        List<ServiceListing> hiddenListings =
                listingRepository.findByProviderIdAndHiddenByProviderSuspensionTrue(providerId);
        if (hiddenListings.isEmpty() || !isProviderEligibleForPublication(providerId)) {
            return;
        }

        List<ServiceListing> restoredListings = new ArrayList<>();
        for (ServiceListing listing : hiddenListings) {
            if (!listing.isHiddenByProviderSuspension()) {
                continue;
            }
            listing.setHiddenByProviderSuspension(false);
            if (listing.getStatus() == ListingStatus.PAUSED) {
                listing.setStatus(ListingStatus.ACTIVE);
            }
            listing.setUpdatedAt(now);
            restoredListings.add(listing);
        }
        if (!restoredListings.isEmpty()) {
            saveAllListingsSafely(restoredListings);
        }
    }

    @Override
    public void updateListingRatingStats(String listingId, double ratingAvg, int ratingCount) {
        if (Double.isNaN(ratingAvg) || ratingAvg < 0.0 || ratingAvg > 5.0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_RATING_AVERAGE",
                    "Rating average must be between 0.0 and 5.0"
            );
        }
        if (ratingCount < 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_RATING_COUNT",
                    "Rating count must not be negative"
            );
        }

        ServiceListing listing = findEntityOrThrow(listingId);
        listing.setRatingAvg(ratingAvg);
        listing.setRatingCount(ratingCount);
        listing.setUpdatedAt(Instant.now());
        saveListingSafely(listing);
    }

    @Override
    public boolean hasBlockingListingsForCategory(String categoryId) {
        return listingRepository.existsByCategoryIdAndStatusIn(categoryId, ListingStatus.CATEGORY_BLOCKING_STATUSES);
    }

    @Override
    public List<ProvinceGeoDto> getDistrictLocations() {
        return districtGeoService.getProvincesWithCoordinates();
    }

    @Override
    public ListingMediaUploadResponse uploadListingMedia(String providerUserId, MultipartFile file) {
        providerEligibilityChecker.assertEligibleToManageListing(providerUserId, false);
        checkMediaUploadRateLimit(providerUserId);

        ListingMediaUploadService mediaService = resolveMediaUploadService();
        if (mediaService == null) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MEDIA_STORAGE_NOT_CONFIGURED",
                    "Direct cloud image upload is not available. Paste an HTTPS image URL instead."
            );
        }
        ListingMediaUploadResponse uploaded = mediaService.uploadPortfolioImage(providerUserId, file);
        if (uploaded != null && uploaded.publicId() != null) {
            mediaLifecycleCoordinator.recordUploaded(providerUserId, uploaded.publicId());
        }
        return uploaded;
    }

    @Override
    public void deleteUnusedListingMedia(String providerUserId, String publicId) {
        if (providerUserId == null || providerUserId.isBlank()) {
            throw new AccessDeniedException("Authentication is required to delete listing media");
        }
        providerEligibilityChecker.assertEligibleToManageListing(providerUserId, false);
        checkMediaDeleteRateLimit(providerUserId);

        String trimmedPublicId = trimToNull(publicId);
        if (trimmedPublicId == null) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_MEDIA_PUBLIC_ID",
                    "Media publicId is required"
            );
        }
        ListingMediaUploadService mediaService = resolveMediaUploadService();
        if (mediaService == null || mediaService.isUnconfigured()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "MEDIA_STORAGE_NOT_CONFIGURED",
                    "Direct cloud image storage is not configured on this server"
            );
        }

        // Verify ownership before inspecting references across persisted listings (prevents IDOR & existence leak).
        mediaService.assertOwnedPublicId(providerUserId, trimmedPublicId);

        String assetLockKey = trimmedPublicId.toLowerCase(Locale.ROOT);
        mediaLifecycleCoordinator.executeWithAssetLock(assetLockKey, () -> {
            if (isPublicIdReferencedByAnyListing(mediaService, providerUserId, trimmedPublicId)) {
                throw new ResourceConflictException(
                        "MEDIA_IN_USE",
                        "This image is still attached to a saved listing. Remove it from the listing and save changes instead."
                );
            }

            // Persist DELETING before calling Cloudinary so concurrent/restarted attach attempts fail closed.
            mediaLifecycleCoordinator.markDeleting(providerUserId, trimmedPublicId);
            mediaService.deletePortfolioImageByPublicId(providerUserId, trimmedPublicId);
            mediaLifecycleCoordinator.markDeleted(providerUserId, trimmedPublicId);
        });
    }

    private void cleanupRemovedMediaBestEffort(
            String providerUserId,
            ServiceListing savedListing,
            List<String> previousImageUrls
    ) {
        if (previousImageUrls == null || previousImageUrls.isEmpty()) {
            return;
        }
        ListingMediaUploadService mediaService = resolveMediaUploadService();
        if (mediaService == null || mediaService.isUnconfigured()) {
            return;
        }
        Set<String> retainedUrls = new LinkedHashSet<>(collectListingImageUrls(savedListing));
        Set<String> retainedCanonicalKeys = extractCanonicalMediaKeys(mediaService, providerUserId, retainedUrls);
        List<String> removedUrls = new ArrayList<>();
        for (String prevUrl : previousImageUrls) {
            String prevKey = canonicalMediaKey(mediaService, providerUserId, prevUrl);
            if (!retainedUrls.contains(prevUrl) && (prevKey == null || !retainedCanonicalKeys.contains(prevKey))) {
                removedUrls.add(prevUrl);
            }
        }
        if (removedUrls.isEmpty()) {
            return;
        }

        for (String removedUrl : removedUrls) {
            if (mediaService.extractManagedPublicIdFromUrl(removedUrl).isPresent()
                    && mediaService.extractOwnedPublicIdFromUrl(providerUserId, removedUrl).isEmpty()) {
                continue;
            }
            String removedKey = canonicalMediaKey(mediaService, providerUserId, removedUrl);
            String assetLockKey = extractManagedAssetLockKey(mediaService, removedUrl);
            mediaLifecycleCoordinator.executeWithAssetLock(assetLockKey, () -> {
                if (isMediaUrlReferencedByAnyListing(mediaService, providerUserId, removedUrl, removedKey)) {
                    return;
                }
                if (assetLockKey != null) {
                    mediaLifecycleCoordinator.markDeleting(providerUserId, assetLockKey);
                }
                boolean destroyed = mediaService.deletePortfolioImageByUrlBestEffort(providerUserId, removedUrl);
                if (destroyed && assetLockKey != null) {
                    mediaLifecycleCoordinator.markDeleted(providerUserId, assetLockKey);
                }
            });
        }
    }

    private boolean isPublicIdReferencedByAnyListing(
            ListingMediaUploadService mediaService,
            String providerUserId,
            String publicId
    ) {
        for (ServiceListing listing : collectListingsCandidateForMediaCheck(providerUserId)) {
            for (String url : collectListingImageUrls(listing)) {
                if (urlReferencesPublicId(mediaService, providerUserId, url, publicId)) {
                    return true;
                }
            }
        }
        return false;
    }

    private boolean isMediaUrlReferencedByAnyListing(
            ListingMediaUploadService mediaService,
            String providerUserId,
            String targetUrl,
            String targetCanonicalKey
    ) {
        for (ServiceListing listing : collectListingsCandidateForMediaCheck(providerUserId)) {
            for (String url : collectListingImageUrls(listing)) {
                if (url.equals(targetUrl)) {
                    return true;
                }
                if (targetCanonicalKey != null) {
                    String candidateKey = canonicalMediaKey(mediaService, providerUserId, url);
                    if (targetCanonicalKey.equals(candidateKey)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private List<ServiceListing> collectListingsCandidateForMediaCheck(String providerUserId) {
        List<ServiceListing> candidates = new ArrayList<>();
        List<ServiceListing> providerListings = listingRepository.findByProviderIdOrderByUpdatedAtDesc(providerUserId);
        if (providerListings != null) {
            for (ServiceListing listing : providerListings) {
                if (listing != null) {
                    candidates.add(listing);
                }
            }
        }
        List<ServiceListing> otherProviderListings =
                listingRepository.findOtherProviderListingsWithMediaMatching(providerUserId, MANAGED_MEDIA_URL_REGEX);
        if (otherProviderListings != null) {
            for (ServiceListing listing : otherProviderListings) {
                if (listing != null) {
                    candidates.add(listing);
                }
            }
        }
        return candidates;
    }

    private ListingMediaUploadService resolveMediaUploadService() {
        return mediaUploadServiceProvider == null ? null : mediaUploadServiceProvider.getIfAvailable();
    }

    private void assertManagedMediaOwnership(
            String providerUserId,
            List<String> images,
            String coverImageUrl
    ) {
        ListingMediaUploadService mediaService = resolveMediaUploadService();
        if (mediaService == null) {
            return;
        }
        if (images != null) {
            for (String url : images) {
                if (url != null && !url.isBlank()) {
                    mediaService.assertCanReferenceMediaUrl(providerUserId, url);
                }
            }
        }
        if (coverImageUrl != null && !coverImageUrl.isBlank()) {
            mediaService.assertCanReferenceMediaUrl(providerUserId, coverImageUrl);
        }
    }

    private Set<String> extractManagedAssetLockKeys(
            ListingMediaUploadService mediaService,
            Collection<String> imageUrls
    ) {
        Set<String> keys = new LinkedHashSet<>();
        if (imageUrls == null || imageUrls.isEmpty()) {
            return keys;
        }
        for (String url : imageUrls) {
            String key = extractManagedAssetLockKey(mediaService, url);
            if (key != null) {
                keys.add(key);
            }
        }
        return keys;
    }

    private String extractManagedAssetLockKey(
            ListingMediaUploadService mediaService,
            String imageUrl
    ) {
        String trimmed = trimToNull(imageUrl);
        if (trimmed == null) {
            return null;
        }
        if (mediaService != null) {
            Optional<String> managed = mediaService.extractManagedPublicIdFromUrl(trimmed);
            if (managed.isPresent()) {
                return managed.get().toLowerCase(Locale.ROOT);
            }
        }
        try {
            URI uri = URI.create(trimmed);
            if (uri.getHost() == null || !"res.cloudinary.com".equalsIgnoreCase(uri.getHost())) {
                return null;
            }
            String decodedPath = uri.getPath();
            if (decodedPath == null || decodedPath.isBlank()) {
                return null;
            }
            String lowerPath = decodedPath.toLowerCase(Locale.ROOT);
            int idx = lowerPath.indexOf("/" + MANAGED_MEDIA_FOLDER_PREFIX);
            if (idx < 0) {
                return null;
            }
            String managedTail = lowerPath.substring(idx + 1);
            return SUPPORTED_IMAGE_EXT_SUFFIX.matcher(managedTail).replaceFirst("");
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private Set<String> extractCanonicalMediaKeys(
            ListingMediaUploadService mediaService,
            String providerUserId,
            Collection<String> urls
    ) {
        Set<String> keys = new LinkedHashSet<>();
        if (urls == null || urls.isEmpty()) {
            return keys;
        }
        for (String url : urls) {
            String key = canonicalMediaKey(mediaService, providerUserId, url);
            if (key != null) {
                keys.add(key);
            }
        }
        return keys;
    }

    private String canonicalMediaKey(
            ListingMediaUploadService mediaService,
            String providerUserId,
            String imageUrl
    ) {
        String trimmed = trimToNull(imageUrl);
        if (trimmed == null) {
            return null;
        }
        if (mediaService != null) {
            Optional<String> managed = mediaService.extractManagedPublicIdFromUrl(trimmed);
            if (managed.isPresent()) {
                return "pid:" + managed.get().toLowerCase(Locale.ROOT);
            }
            Optional<String> extracted = mediaService.extractOwnedPublicIdFromUrl(providerUserId, trimmed);
            if (extracted.isPresent()) {
                return "pid:" + extracted.get().toLowerCase(Locale.ROOT);
            }
        }
        try {
            URI uri = URI.create(trimmed);
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String decodedPath = uri.getPath();
            if (decodedPath == null || decodedPath.isBlank()) {
                return "raw:" + trimmed.toLowerCase(Locale.ROOT);
            }
            String normalizedPath = CLOUDINARY_VERSION_SEGMENT.matcher(decodedPath).replaceFirst("/image/upload/");
            normalizedPath = SUPPORTED_IMAGE_EXT_SUFFIX.matcher(normalizedPath).replaceFirst("");
            return "uri:" + host + normalizedPath.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException ex) {
            return "raw:" + trimmed.toLowerCase(Locale.ROOT);
        }
    }

    private List<String> collectListingImageUrls(ServiceListing listing) {
        if (listing == null) {
            return List.of();
        }
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        if (listing.getImages() != null) {
            for (String url : listing.getImages()) {
                String trimmed = trimToNull(url);
                if (trimmed != null) {
                    urls.add(trimmed);
                }
            }
        }
        String cover = trimToNull(listing.getCoverImageUrl());
        if (cover != null) {
            urls.add(cover);
        }
        return new ArrayList<>(urls);
    }

    private boolean urlReferencesPublicId(
            ListingMediaUploadService mediaService,
            String providerUserId,
            String imageUrl,
            String publicId
    ) {
        if (imageUrl == null || publicId == null) {
            return false;
        }
        if (mediaService != null) {
            Optional<String> managed = mediaService.extractManagedPublicIdFromUrl(imageUrl);
            if (managed.isPresent() && managed.get().equalsIgnoreCase(publicId)) {
                return true;
            }
            Optional<String> extracted = mediaService.extractOwnedPublicIdFromUrl(providerUserId, imageUrl);
            if (extracted.isPresent() && extracted.get().equalsIgnoreCase(publicId)) {
                return true;
            }
        }
        String decodedPath;
        try {
            URI uri = URI.create(imageUrl.trim());
            decodedPath = uri.getPath() != null ? uri.getPath() : imageUrl.split("\\?", 2)[0];
        } catch (IllegalArgumentException ex) {
            decodedPath = imageUrl.split("\\?", 2)[0];
        }
        String lowerPath = decodedPath.toLowerCase(Locale.ROOT);
        String lowerPid = publicId.toLowerCase(Locale.ROOT);
        return lowerPath.contains("/" + lowerPid + ".") || lowerPath.endsWith("/" + lowerPid);
    }

    private void requireMongoTemplate() {
        if (mongoTemplate == null) {
            throw new IllegalStateException("MongoTemplate is required for public listing search");
        }
    }

    private Criteria buildPublicListingCriteria(
            PublicListingSearch search,
            List<CategorySnapshot> activeCategories
    ) {
        PublicListingSearch safeSearch = search == null
                ? new PublicListingSearch(null, null, null, null, null, null, null, null, null, null)
                : search;
        Set<String> activeCategoryIds = activeCategories == null
                ? null
                : activeCategoryIds(activeCategories);
        List<Criteria> filters = new ArrayList<>();
        filters.add(Criteria.where("status").in(ListingStatus.PUBLIC_DISCOVERY_STATUSES));
        filters.add(Criteria.where("hiddenByProviderSuspension").ne(true));

        String queryText = trimToNull(safeSearch.q());
        if (queryText != null) {
            String regex = Pattern.quote(queryText);
            List<Criteria> keywordMatches = new ArrayList<>();
            keywordMatches.add(Criteria.where("title").regex(regex, "i"));
            keywordMatches.add(Criteria.where("description").regex(regex, "i"));
            Set<String> matchingCategoryIds = matchingCategoryIds(queryText, activeCategories);
            if (!matchingCategoryIds.isEmpty()) {
                keywordMatches.add(Criteria.where("categoryId").in(matchingCategoryIds));
            }
            filters.add(new Criteria().orOperator(keywordMatches.toArray(Criteria[]::new)));
        }

        String locationText = trimToNull(safeSearch.location());
        if (locationText != null) {
            String regex = Pattern.quote(locationText);
            filters.add(new Criteria().orOperator(
                    Criteria.where("district").regex(regex, "i"),
                    Criteria.where("baseCity").regex(regex, "i"),
                    Criteria.where("serviceAreas").regex(regex, "i")
            ));
        }

        String category = trimToNull(safeSearch.categoryId());
        if (category != null) {
            filters.add(Criteria.where("categoryId").is(category));
        }

        if (safeSearch.minPrice() != null) {
            filters.add(Criteria.where("basePrice").gte(new Decimal128(safeSearch.minPrice())));
        }

        if (safeSearch.maxPrice() != null) {
            filters.add(Criteria.where("basePrice").lte(new Decimal128(safeSearch.maxPrice())));
        }

        if (safeSearch.minRating() != null) {
            filters.add(Criteria.where("ratingAvg").gte(safeSearch.minRating()));
        }

        if (safeSearch.providerIds() != null) {
            filters.add(Criteria.where("providerId").in(safeSearch.providerIds()));
        }

        if (activeCategoryIds != null) {
            filters.add(Criteria.where("categoryId").in(activeCategoryIds));
        }

        return new Criteria().andOperator(filters.toArray(Criteria[]::new));
    }

    private List<CategorySnapshot> findActiveCategoriesOrNull() {
        CategoryLookupPort port = categoryLookupPortProvider != null
                ? categoryLookupPortProvider.getIfAvailable()
                : null;
        if (port == null) {
            return null;
        }
        List<CategorySnapshot> active = port.findActiveCategories();
        return active == null ? List.of() : active;
    }

    private Set<String> activeCategoryIds(List<CategorySnapshot> activeCategories) {
        Set<String> ids = new LinkedHashSet<>();
        for (CategorySnapshot category : activeCategories) {
            if (category != null
                    && category.active()
                    && category.id() != null
                    && !category.id().isBlank()) {
                ids.add(category.id());
            }
        }
        return ids;
    }

    private Set<String> matchingCategoryIds(String queryText, List<CategorySnapshot> activeCategories) {
        if (activeCategories == null || activeCategories.isEmpty()) {
            return Set.of();
        }
        Pattern literalPattern = Pattern.compile(Pattern.quote(queryText), Pattern.CASE_INSENSITIVE);
        Set<String> ids = new LinkedHashSet<>();
        for (CategorySnapshot category : activeCategories) {
            if (category == null
                    || !category.active()
                    || category.id() == null
                    || category.id().isBlank()
                    || category.name() == null
                    || !literalPattern.matcher(category.name()).find()) {
                continue;
            }
            ids.add(category.id());
        }
        return ids;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void checkCreateRateLimit(String providerUserId) {
        if (rateLimitServiceProvider == null) {
            return;
        }
        RateLimitService rateLimitService = rateLimitServiceProvider.getIfAvailable();
        if (rateLimitService != null) {
            rateLimitService.check(
                    BUCKET_LISTING_CREATE,
                    providerUserId,
                    CREATE_RATE_LIMIT_MAX_REQUESTS,
                    CREATE_RATE_LIMIT_WINDOW
            );
        }
    }

    private void checkMediaUploadRateLimit(String providerUserId) {
        if (rateLimitServiceProvider == null) {
            return;
        }
        RateLimitService rateLimitService = rateLimitServiceProvider.getIfAvailable();
        if (rateLimitService != null) {
            rateLimitService.check(
                    BUCKET_LISTING_MEDIA_UPLOAD,
                    providerUserId,
                    MEDIA_UPLOAD_RATE_LIMIT_MAX_REQUESTS,
                    MEDIA_UPLOAD_RATE_LIMIT_WINDOW
            );
        }
    }

    private void checkMediaDeleteRateLimit(String providerUserId) {
        if (rateLimitServiceProvider == null) {
            return;
        }
        RateLimitService rateLimitService = rateLimitServiceProvider.getIfAvailable();
        if (rateLimitService != null) {
            rateLimitService.check(
                    BUCKET_LISTING_MEDIA_DELETE,
                    providerUserId,
                    MEDIA_DELETE_RATE_LIMIT_MAX_REQUESTS,
                    MEDIA_DELETE_RATE_LIMIT_WINDOW
            );
        }
    }

    private ServiceListing saveListingSafely(ServiceListing listing) {
        try {
            return listingRepository.save(listing);
        } catch (OptimisticLockingFailureException ex) {
            throw new ResourceConflictException(
                    "LISTING_CONCURRENT_MODIFICATION",
                    "Listing was modified concurrently; please refresh and retry"
            );
        }
    }

    private void saveAllListingsSafely(List<ServiceListing> listings) {
        try {
            listingRepository.saveAll(listings);
        } catch (OptimisticLockingFailureException ex) {
            throw new ResourceConflictException(
                    "LISTING_CONCURRENT_MODIFICATION",
                    "Listings were modified concurrently; please refresh and retry"
            );
        }
    }

    private ServiceListing findEntityOrThrow(String id) {
        return listingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("LISTING_NOT_FOUND", "Listing not found"));
    }

    private CategoryLookupPort requireCategoryPort() {
        CategoryLookupPort port = categoryLookupPortProvider.getIfAvailable();
        if (port == null) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "CATEGORY_LOOKUP_UNAVAILABLE",
                    "Category verification is temporarily unavailable"
            );
        }
        return port;
    }

    private CategorySnapshot resolveActiveCategoryHierarchy(String categoryId) {
        CategoryLookupPort port = requireCategoryPort();
        CategorySnapshot category = port.findById(categoryId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "CATEGORY_NOT_FOUND", "Category not found with id: " + categoryId));

        if (!category.active()) {
            throw new ResourceConflictException(
                    "CATEGORY_INACTIVE",
                    "Listings cannot use an inactive category"
            );
        }

        if (category.parentId() != null && !category.parentId().isBlank()) {
            CategorySnapshot parent = port.findById(category.parentId())
                    .orElseThrow(() -> new ResourceConflictException(
                            "PARENT_CATEGORY_UNAVAILABLE",
                            "Parent category for '" + category.name() + "' could not be found"
                    ));
            if (!parent.active()) {
                throw new ResourceConflictException(
                        "PARENT_CATEGORY_INACTIVE",
                        "Listings cannot use a subcategory whose parent category is inactive"
                );
            }
        }
        return category;
    }

    private CategorySnapshot resolveEffectiveCategory(String categoryId) {
        CategoryLookupPort port = categoryLookupPortProvider != null
                ? categoryLookupPortProvider.getIfAvailable()
                : null;
        if (port == null || categoryId == null) {
            return null;
        }
        CategorySnapshot category = port.findById(categoryId).orElse(null);
        return applyParentActiveStatus(port, category, new HashMap<>());
    }

    private Map<String, CategorySnapshot> resolveEffectiveCategoriesForPage(
            List<ServiceListing> listings,
            List<CategorySnapshot> activeCategories
    ) {
        if (activeCategories == null) {
            return resolveEffectiveCategoriesForPage(listings);
        }
        Map<String, CategorySnapshot> categories = new HashMap<>();
        for (CategorySnapshot category : activeCategories) {
            if (category != null && category.id() != null && !category.id().isBlank()) {
                categories.put(category.id(), category);
            }
        }
        return categories;
    }

    private Map<String, CategorySnapshot> resolveEffectiveCategoriesForPage(List<ServiceListing> listings) {
        CategoryLookupPort port = categoryLookupPortProvider != null
                ? categoryLookupPortProvider.getIfAvailable()
                : null;
        Map<String, CategorySnapshot> result = new HashMap<>();
        if (port == null || listings == null || listings.isEmpty()) {
            return result;
        }
        Map<String, CategorySnapshot> rawCache = new HashMap<>();
        for (ServiceListing listing : listings) {
            String categoryId = listing.getCategoryId();
            if (categoryId != null && !result.containsKey(categoryId)) {
                CategorySnapshot raw = rawCache.computeIfAbsent(categoryId, id -> port.findById(id).orElse(null));
                result.put(categoryId, applyParentActiveStatus(port, raw, rawCache));
            }
        }
        return result;
    }

    private ListingRatingSnapshot resolveEffectiveRating(String listingId) {
        if (listingId == null || listingId.isBlank() || listingRatingPortProvider == null) {
            return null;
        }
        ListingRatingPort port = listingRatingPortProvider.getIfAvailable();
        if (port == null) {
            return null;
        }
        return port.findListingRating(listingId).orElse(null);
    }

    private Map<String, ListingRatingSnapshot> resolveEffectiveRatingsForPage(List<ServiceListing> listings) {
        Map<String, ListingRatingSnapshot> result = new HashMap<>();
        if (listingRatingPortProvider == null || listings == null || listings.isEmpty()) {
            return result;
        }
        ListingRatingPort port = listingRatingPortProvider.getIfAvailable();
        if (port == null) {
            return result;
        }
        Set<String> seenIds = new LinkedHashSet<>();
        for (ServiceListing listing : listings) {
            String listingId = listing.getId();
            if (listingId != null && !listingId.isBlank() && seenIds.add(listingId)) {
                port.findListingRating(listingId).ifPresent(snapshot -> result.put(listingId, snapshot));
            }
        }
        return result;
    }

    private CategorySnapshot applyParentActiveStatus(
            CategoryLookupPort port,
            CategorySnapshot category,
            Map<String, CategorySnapshot> rawCache
    ) {
        if (category == null || !category.active() || category.parentId() == null || category.parentId().isBlank()) {
            return category;
        }
        CategorySnapshot parent = rawCache.computeIfAbsent(
                category.parentId(), id -> port.findById(id).orElse(null));
        if (parent == null || !parent.active()) {
            return new CategorySnapshot(
                    category.id(),
                    category.name(),
                    category.parentId(),
                    false,
                    category.commissionRate()
            );
        }
        return category;
    }

    private String resolveAndValidateDistrict(String rawDistrict) {
        return districtGeoService.resolveCanonicalDistrict(rawDistrict)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "INVALID_DISTRICT",
                        "District '" + (rawDistrict == null ? "" : rawDistrict.trim()) + "' is not a valid Sri Lankan district"
                ));
    }

    private void validateLocationBounds(GeoPointDto location) {
        if (!districtGeoService.isWithinSriLankaBounds(location)) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_LOCATION_BOUNDS",
                    "Location coordinates must fall within Sri Lanka bounds"
            );
        }
    }

    private void applyValidatedPayload(
            ServiceListing target,
            String rawTitle,
            String rawDescription,
            PricingModel pricingModel,
            BigDecimal basePrice,
            Integer durationMin,
            ExecutionModel executionModel,
            String rawDistrict,
            String rawBaseCity,
            GeoPointDto location,
            Integer coverageRadiusKm,
            List<String> rawServiceAreas,
            List<String> rawImages,
            String rawCoverImageUrl,
            List<AddOnItemRequest> rawAddOns,
            boolean publishing
    ) {
        String canonicalDistrict = resolveAndValidateDistrict(rawDistrict);
        List<String> serviceAreas = normalizeServiceAreas(rawServiceAreas);
        String trimmedTitle = rawTitle == null ? "" : rawTitle.trim();
        String trimmedDescription = rawDescription == null ? null : rawDescription.trim();
        String trimmedBaseCity = rawBaseCity == null ? "" : rawBaseCity.trim();

        if (basePrice != null) {
            validateMonetaryAmount(basePrice, "Base price", MIN_BASE_PRICE);
        }

        if (publishing) {
            validatePublishRequiredFields(
                    trimmedTitle,
                    trimmedDescription,
                    pricingModel,
                    basePrice,
                    durationMin,
                    executionModel,
                    trimmedBaseCity,
                    location,
                    coverageRadiusKm,
                    serviceAreas
            );
        }

        GeoPointDto effectiveLocation = location;
        if (effectiveLocation == null && !publishing) {
            effectiveLocation = districtGeoService.getDistrictCenter(canonicalDistrict);
        } else if (effectiveLocation != null) {
            validateLocationBounds(effectiveLocation);
        }

        ExecutionModel effectiveExecutionModel = executionModel != null ? executionModel : ExecutionModel.ON_SITE;
        Integer effectiveCoverageRadiusKm = coverageRadiusKm != null ? coverageRadiusKm : DEFAULT_DRAFT_COVERAGE_RADIUS_KM;

        ValidatedMedia media = mediaValidator.validate(rawImages, rawCoverImageUrl, publishing);
        assertManagedMediaOwnership(target.getProviderId(), media.images(), media.coverImageUrl());
        List<AddOnItem> addOns = normalizeAddOns(rawAddOns);

        target.setTitle(trimmedTitle);
        target.setDescription(trimmedDescription);
        target.setPricingModel(pricingModel);
        target.setBasePrice(basePrice);
        target.setDurationMin(durationMin);
        target.setExecutionModel(effectiveExecutionModel);
        target.setDistrict(canonicalDistrict);
        target.setBaseCity(trimmedBaseCity);
        target.setLocation(listingMapper.toGeoJsonPoint(effectiveLocation));
        target.setCoverageRadiusKm(effectiveCoverageRadiusKm);
        target.setServiceAreas(serviceAreas);
        target.setImages(media.images());
        target.setCoverImageUrl(media.coverImageUrl());
        target.setAddOns(addOns);
    }

    private void validatePublishPrerequisitesForExisting(ServiceListing existing) {
        resolveAndValidateDistrict(existing.getDistrict());
        GeoPointDto point = listingMapper.toGeoPointDto(existing.getLocation());
        validatePublishRequiredFields(
                existing.getTitle(),
                existing.getDescription(),
                existing.getPricingModel(),
                existing.getBasePrice(),
                existing.getDurationMin(),
                existing.getExecutionModel(),
                existing.getBaseCity(),
                point,
                existing.getCoverageRadiusKm(),
                existing.getServiceAreas()
        );
        validateLocationBounds(point);
        mediaValidator.validate(existing.getImages(), existing.getCoverImageUrl(), true);
        assertManagedMediaOwnership(existing.getProviderId(), existing.getImages(), existing.getCoverImageUrl());
    }

    private void validatePublishRequiredFields(
            String title,
            String description,
            PricingModel pricingModel,
            BigDecimal basePrice,
            Integer durationMin,
            ExecutionModel executionModel,
            String baseCity,
            GeoPointDto location,
            Integer coverageRadiusKm,
            List<String> serviceAreas
    ) {
        if (title == null || title.trim().length() < MIN_PUBLISH_TITLE_LENGTH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    "Title must be at least " + MIN_PUBLISH_TITLE_LENGTH + " characters when publishing"
            );
        }
        if (description == null || description.trim().length() < MIN_PUBLISH_DESCRIPTION_LENGTH) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    "Description must be at least " + MIN_PUBLISH_DESCRIPTION_LENGTH + " characters when publishing"
            );
        }
        if (pricingModel == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Pricing model is required when publishing");
        }
        if (basePrice == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Base price is required when publishing");
        }
        validateMonetaryAmount(basePrice, "Base price", MIN_BASE_PRICE);
        if (durationMin == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Duration is required when publishing");
        }
        if (executionModel == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Execution model is required when publishing");
        }
        if (baseCity == null || baseCity.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Base city is required when publishing");
        }
        if (location == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Location coordinates are required when publishing");
        }
        if (coverageRadiusKm == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Coverage radius is required when publishing");
        }
        if (serviceAreas == null || serviceAreas.isEmpty()) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    "At least 1 service area is required when publishing"
            );
        }
    }

    private void applyEditStatusAndScreening(
            ServiceListing listing,
            ListingStatus previousStatus,
            boolean keepAsDraft
    ) {
        if (keepAsDraft) {
            listing.setStatus(ListingStatus.DRAFT);
            listing.setModerationFlags(List.of());
            listing.setModerationReason(null);
            return;
        }

        if (previousStatus == ListingStatus.FLAGGED || previousStatus == ListingStatus.REJECTED) {
            ScreeningResult screening = screenListingText(listing);
            listing.setStatus(ListingStatus.FLAGGED);
            if (screening.flagged()) {
                listing.setModerationFlags(screening.flagReasons());
                listing.setModerationReason(String.join("; ", screening.flagReasons()));
            } else {
                listing.setModerationFlags(List.of());
                listing.setModerationReason("Updated by provider; awaiting moderator review");
            }
            return;
        }

        ListingStatus cleanTargetStatus = previousStatus == ListingStatus.PAUSED
                ? ListingStatus.PAUSED
                : ListingStatus.ACTIVE;
        applyPublishScreening(listing, cleanTargetStatus);
    }

    private void applyPublishScreening(ServiceListing listing, ListingStatus cleanTargetStatus) {
        ScreeningResult screening = screenListingText(listing);
        if (screening.flagged()) {
            listing.setStatus(ListingStatus.FLAGGED);
            listing.setModerationFlags(screening.flagReasons());
            listing.setModerationReason(String.join("; ", screening.flagReasons()));
            return;
        }

        listing.setStatus(cleanTargetStatus);
        listing.setModerationFlags(List.of());
        if (listing.getModeratedBy() == null) {
            listing.setModerationReason(null);
        }
    }

    private ScreeningResult screenListingText(ServiceListing listing) {
        List<String> addOnTitles = listing.getAddOns() == null
                ? List.of()
                : listing.getAddOns().stream()
                        .map(AddOnItem::getTitle)
                        .filter(t -> t != null && !t.isBlank())
                        .toList();
        List<String> addOnDescriptions = listing.getAddOns() == null
                ? List.of()
                : listing.getAddOns().stream()
                        .map(AddOnItem::getDescription)
                        .filter(d -> d != null && !d.isBlank())
                        .toList();
        return contentScreeningService.screen(
                listing.getTitle(),
                listing.getDescription(),
                addOnTitles,
                addOnDescriptions
        );
    }

    private List<String> normalizeServiceAreas(List<String> rawAreas) {
        if (rawAreas == null || rawAreas.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String area : rawAreas) {
            if (area != null && !area.isBlank()) {
                unique.add(area.trim());
            }
        }
        return new ArrayList<>(unique);
    }

    private void validateMonetaryAmount(BigDecimal value, String fieldLabel, BigDecimal minValue) {
        if (value == null) {
            return;
        }
        if (value.stripTrailingZeros().scale() > 2) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    fieldLabel + " must have at most 2 decimal places"
            );
        }
        if (value.compareTo(minValue) < 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    fieldLabel + " must be at least LKR " + minValue.toPlainString()
            );
        }
        if (value.compareTo(MAX_MONETARY_AMOUNT) > 0) {
            throw new ApiException(
                    HttpStatus.BAD_REQUEST,
                    "VALIDATION_FAILED",
                    fieldLabel + " must not exceed LKR " + MAX_MONETARY_AMOUNT.toPlainString()
            );
        }
    }

    private List<AddOnItem> normalizeAddOns(List<AddOnItemRequest> requests) {
        if (requests == null || requests.isEmpty()) {
            return List.of();
        }
        List<AddOnItem> normalized = new ArrayList<>();
        LinkedHashSet<String> seenIds = new LinkedHashSet<>();
        for (AddOnItemRequest req : requests) {
            String addOnId = (req.addOnId() == null || req.addOnId().isBlank())
                    ? UUID.randomUUID().toString()
                    : req.addOnId().trim();
            if (!SAFE_ADD_ON_ID_PATTERN.matcher(addOnId).matches()) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_FAILED",
                        "Add-on ID must be 1 to 64 letters, digits, hyphens, or underscores"
                );
            }
            if (!seenIds.add(addOnId)) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "DUPLICATE_ADD_ON_ID",
                        "Duplicate addOnId in listing payload: " + addOnId
                );
            }
            String trimmedTitle = req.title() == null ? "" : req.title().trim();
            if (trimmedTitle.length() < MIN_ADD_ON_TITLE_LENGTH || trimmedTitle.length() > MAX_ADD_ON_TITLE_LENGTH) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "VALIDATION_FAILED",
                        "Add-on title must be between " + MIN_ADD_ON_TITLE_LENGTH
                                + " and " + MAX_ADD_ON_TITLE_LENGTH + " characters"
                );
            }
            validateMonetaryAmount(req.extraPrice(), "Add-on extra price", MIN_ADD_ON_PRICE);
            boolean active = req.active() == null || req.active();
            String description = req.description() == null || req.description().isBlank()
                    ? null
                    : req.description().trim();
            normalized.add(new AddOnItem(
                    addOnId,
                    trimmedTitle,
                    description,
                    req.extraPrice(),
                    req.extraDurationMin(),
                    active
            ));
        }
        return normalized;
    }

    private List<AddOnItemResponse> resolveSelectedAddOns(ServiceListing listing, List<String> selectedAddOnIds) {
        if (selectedAddOnIds == null || selectedAddOnIds.isEmpty()) {
            return List.of();
        }

        Map<String, AddOnItem> byId = new LinkedHashMap<>();
        if (listing.getAddOns() != null) {
            for (AddOnItem item : listing.getAddOns()) {
                byId.put(item.getAddOnId(), item);
            }
        }

        LinkedHashSet<String> requestedIds = new LinkedHashSet<>();
        for (String rawId : selectedAddOnIds) {
            if (rawId == null || rawId.isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_ADD_ON_ID", "Selected add-on ID must not be blank");
            }
            requestedIds.add(rawId.trim());
        }

        List<AddOnItemResponse> selected = new ArrayList<>();
        for (String addOnId : requestedIds) {
            AddOnItem item = byId.get(addOnId);
            if (item == null) {
                throw new ResourceNotFoundException("ADD_ON_NOT_FOUND", "Add-on not found on listing: " + addOnId);
            }
            if (!item.isActive()) {
                throw new ResourceConflictException("ADD_ON_INACTIVE", "Add-on is inactive: " + addOnId);
            }
            selected.add(listingMapper.toAddOnItemResponse(item));
        }
        return selected;
    }

    private boolean isProviderEligibleForPublication(String providerUserId) {
        if (providerUserId == null || providerUserId.isBlank() || providerEligibilityChecker == null) {
            return false;
        }
        try {
            providerEligibilityChecker.assertEligibleToManageListing(providerUserId, true);
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /**
     * Excludes non-public statuses and suspension-hidden listings from guest/customer reads (BR-010)
     * while preserving ordinary provider-paused visibility for customer favourites (FR-CUST-005).
     */
    private boolean isPubliclyReadable(ServiceListing listing) {
        return listing != null
                && listing.getStatus() != null
                && listing.getStatus().isFavouriteReadable()
                && !listing.isHiddenByProviderSuspension();
    }
}
