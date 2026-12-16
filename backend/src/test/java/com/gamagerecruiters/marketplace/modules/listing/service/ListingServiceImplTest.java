package com.gamagerecruiters.marketplace.modules.listing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.bson.Document;
import org.bson.types.Decimal128;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.geo.GeoJsonPoint;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitService;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.customer.service.DistrictCatalog;
import com.gamagerecruiters.marketplace.modules.listing.domain.AddOnItem;
import com.gamagerecruiters.marketplace.modules.listing.domain.ExecutionModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ServiceListing;
import com.gamagerecruiters.marketplace.modules.listing.dto.AddOnItemRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.CreateListingRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.GeoPointDto;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingModerationRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingSummaryResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ModerationDecision;
import com.gamagerecruiters.marketplace.modules.listing.dto.PriceSnapshotResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.ProviderListingDashboardSummaryResponse;
import com.gamagerecruiters.marketplace.modules.listing.dto.UpdateListingRequest;
import com.gamagerecruiters.marketplace.modules.listing.dto.UpdateListingStatusRequest;
import com.gamagerecruiters.marketplace.modules.listing.mapper.ListingMapper;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingRepository;
import com.gamagerecruiters.marketplace.modules.listing.service.CategoryLookupPort.CategorySnapshot;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingRatingPort.ListingRatingSnapshot;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerification;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacadeImpl;

@ExtendWith(MockitoExtension.class)
class ListingServiceImplTest {

    private static final String PROVIDER_ID = "provider-1";
    private static final String OTHER_PROVIDER_ID = "provider-2";
    private static final String MODERATOR_ID = "moderator-1";
    private static final String ROOT_CAT_ID = "cat-root";
    private static final String SUB_CAT_ID = "cat-sub";

    @Mock
    private ListingRepository listingRepository;

    @Mock
    private ProviderEligibilityChecker providerEligibilityChecker;

    @Mock
    private DistrictCatalog districtCatalog;

    @Mock
    private ObjectProvider<CategoryLookupPort> categoryLookupPortProvider;

    @Mock
    private CategoryLookupPort categoryLookupPort;

    @Mock
    private ObjectProvider<RateLimitService> rateLimitServiceProvider;

    @Mock
    private RateLimitService rateLimitService;

    @Mock
    private MongoTemplate mongoTemplate;

    private ListingServiceImpl listingService;

    private ListingServiceImpl searchService;

    @BeforeEach
    void setUp() {
        searchService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate
        );
        listingService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider
        );
    }

    private void stubActiveCategoryHierarchy() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findById(SUB_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(categoryLookupPort.findById(ROOT_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10"))));
    }

    private CreateListingRequest validCreateRequest(String description, Boolean saveAsDraft) {
        return new CreateListingRequest(
                SUB_CAT_ID,
                "Licensed Home Electrical Repair",
                description,
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala", "Mount Lavinia"),
                List.of("https://cdn.example.com/wiring-1.jpg"),
                null,
                List.of(new AddOnItemRequest("addon-rush", "Same-day rush visit",
                        new BigDecimal("1000.00"), 30, true)),
                saveAsDraft
        );
    }

    private ServiceListing persistedListing(String id, ListingStatus status) {
        ServiceListing listing = new ServiceListing();
        listing.setId(id);
        listing.setProviderId(PROVIDER_ID);
        listing.setCategoryId(SUB_CAT_ID);
        listing.setTitle("Licensed Home Electrical Repair");
        listing.setDescription("Full breaker panel diagnostics, wiring replacement, and household earthing safety testing.");
        listing.setPricingModel(PricingModel.FIXED);
        listing.setBasePrice(new BigDecimal("3500.00"));
        listing.setDurationMin(90);
        listing.setExecutionModel(ExecutionModel.ON_SITE);
        listing.setDistrict("Colombo");
        listing.setBaseCity("Dehiwala");
        listing.setLocation(new GeoJsonPoint(79.8612, 6.9271));
        listing.setCoverageRadiusKm(15);
        listing.setServiceAreas(List.of("Dehiwala", "Mount Lavinia"));
        listing.setImages(List.of("https://cdn.example.com/wiring-1.jpg"));
        listing.setCoverImageUrl("https://cdn.example.com/wiring-1.jpg");
        listing.setAddOns(List.of(
                new AddOnItem("addon-rush", "Same-day rush visit", new BigDecimal("1000.00"), 30, true),
                new AddOnItem("addon-off", "Disabled add-on", new BigDecimal("500.00"), 15, false)
        ));
        listing.setStatus(status);
        listing.setVersion(1L);
        listing.setCreatedAt(Instant.now());
        listing.setUpdatedAt(Instant.now());
        return listing;
    }

    @Test
    @DisplayName("Creates clean published listing as ACTIVE when category & parent are active and district is valid")
    void createListingCleanPublishesAsActive() {
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> {
            ServiceListing arg = inv.getArgument(0);
            arg.setId("listing-1");
            return arg;
        });

        ListingResponse response = listingService.createListing(
                PROVIDER_ID,
                validCreateRequest(
                        "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                        false
                )
        );

        assertThat(response.id()).isEqualTo("listing-1");
        assertThat(response.status()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(response.availableForBooking()).isTrue();
        assertThat(response.categoryName()).isEqualTo("Wiring Repair");
        assertThat(response.parentCategoryId()).isEqualTo(ROOT_CAT_ID);
    }

    @Test
    @DisplayName("Flags listing into FLAGGED (never ACTIVE) when description hides Sri Lankan phone number")
    void createListingWithContactLeakFlagsInsteadOfActivating() {
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        ListingResponse response = listingService.createListing(
                PROVIDER_ID,
                validCreateRequest(
                        "Fast electrical repairs across Colombo! Call 0 7 7 - 1 2 3 - 4 5 6 7 anytime for direct quotes.",
                        false
                )
        );

        assertThat(response.status()).isEqualTo(ListingStatus.FLAGGED);
        assertThat(response.availableForBooking()).isFalse();
        assertThat(response.moderationFlags()).anyMatch(f -> f.startsWith("PHONE_NUMBER_DETECTED"));
    }

    @Test
    @DisplayName("Allows relaxed description and missing images when saving as DRAFT")
    void createListingSaveAsDraftAllowsIncompleteContent() {
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateListingRequest draftRequest = new CreateListingRequest(
                SUB_CAT_ID,
                "Draft wiring",
                "WIP",
                PricingModel.HOURLY,
                new BigDecimal("1500.00"),
                60,
                ExecutionModel.WORKSHOP,
                "Colombo",
                "Nugegoda",
                new GeoPointDto(79.89, 6.86),
                5,
                List.of(),
                List.of(),
                null,
                List.of(),
                true
        );

        ListingResponse response = listingService.createListing(PROVIDER_ID, draftRequest);
        assertThat(response.status()).isEqualTo(ListingStatus.DRAFT);
    }

    @Test
    @DisplayName("Fails closed with 503 SERVICE_UNAVAILABLE when CategoryLookupPort bean is absent")
    void failsClosedWhenCategoryLookupUnavailable() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(null);

        assertThatThrownBy(() -> listingService.createListing(
                PROVIDER_ID,
                validCreateRequest("Complete electrical service across Colombo district with quality guarantee.", false)
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(apiEx.getErrorCode()).isEqualTo("CATEGORY_LOOKUP_UNAVAILABLE");
                });
    }

    @Test
    @DisplayName("Rejects listing creation or reactivation under active subcategory whose parent category is inactive")
    void rejectsInactiveParentCategory() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findById(SUB_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(categoryLookupPort.findById(ROOT_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, false, new BigDecimal("0.10"))));

        assertThatThrownBy(() -> listingService.createListing(
                PROVIDER_ID,
                validCreateRequest("Complete electrical service across Colombo district with quality guarantee.", false)
        ))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("parent category is inactive");
    }

    @Test
    @DisplayName("Rejects invalid Sri Lankan district with 400 INVALID_DISTRICT")
    void rejectsInvalidDistrict() {
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Atlantis")).thenReturn(false);

        CreateListingRequest invalidDistrictReq = new CreateListingRequest(
                SUB_CAT_ID,
                "Licensed Home Electrical Repair",
                "Complete home breaker panel fault diagnosis and earthing safety maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                90,
                ExecutionModel.ON_SITE,
                "Atlantis",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/wiring-1.jpg"),
                null,
                List.of(),
                false
        );

        assertThatThrownBy(() -> listingService.createListing(PROVIDER_ID, invalidDistrictReq))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("INVALID_DISTRICT"));
    }

    @Test
    @DisplayName("Blocks IDOR update and status change attempts from another provider with AccessDeniedException")
    void blocksIdorFromAnotherProvider() {
        when(listingRepository.findById("listing-1"))
                .thenReturn(Optional.of(persistedListing("listing-1", ListingStatus.ACTIVE)));

        UpdateListingRequest updateReq = new UpdateListingRequest(
                SUB_CAT_ID,
                "Updated Electrical Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("4000.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/wiring-1.jpg"),
                null,
                List.of(),
                null
        );

        assertThatThrownBy(() -> listingService.updateListing(OTHER_PROVIDER_ID, "listing-1", updateReq))
                .isInstanceOf(AccessDeniedException.class);

        assertThatThrownBy(() -> listingService.updateListingStatus(
                OTHER_PROVIDER_ID, "listing-1", new UpdateListingStatusRequest(ListingStatus.PAUSED, null)))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    @DisplayName("Blocks self-activating FLAGGED or REJECTED listings and rejects edits on ARCHIVED listings")
    void blocksModerationBypassAndArchivedEdits() {
        when(listingRepository.findById("flagged-1"))
                .thenReturn(Optional.of(persistedListing("flagged-1", ListingStatus.FLAGGED)));
        when(listingRepository.findById("rejected-1"))
                .thenReturn(Optional.of(persistedListing("rejected-1", ListingStatus.REJECTED)));
        when(listingRepository.findById("archived-1"))
                .thenReturn(Optional.of(persistedListing("archived-1", ListingStatus.ARCHIVED)));

        assertThatThrownBy(() -> listingService.updateListingStatus(
                PROVIDER_ID, "flagged-1", new UpdateListingStatusRequest(ListingStatus.ACTIVE, null)))
                .isInstanceOf(ResourceConflictException.class);

        assertThatThrownBy(() -> listingService.updateListingStatus(
                PROVIDER_ID, "rejected-1", new UpdateListingStatusRequest(ListingStatus.ACTIVE, null)))
                .isInstanceOf(ResourceConflictException.class);

        UpdateListingRequest updateReq = new UpdateListingRequest(
                SUB_CAT_ID,
                "Updated Title",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("4000.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/wiring-1.jpg"),
                null,
                List.of(),
                null
        );

        assertThatThrownBy(() -> listingService.updateListing(PROVIDER_ID, "archived-1", updateReq))
                .isInstanceOf(ResourceConflictException.class)
                .hasMessageContaining("Archived");
    }

    @Test
    @DisplayName("PUT edit on FLAGGED listing never self-activates even when contact leak is removed")
    void putOnFlaggedNeverSelfActivates() {
        ServiceListing flagged = persistedListing("flagged-1", ListingStatus.FLAGGED);
        flagged.setModerationFlags(List.of("PHONE_NUMBER_DETECTED: old flag"));
        when(listingRepository.findById("flagged-1")).thenReturn(Optional.of(flagged));
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateListingRequest cleanEdit = new UpdateListingRequest(
                SUB_CAT_ID,
                "Updated Electrical Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("4000.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/wiring-1.jpg"),
                null,
                List.of(),
                null
        );

        ListingResponse response = listingService.updateListing(PROVIDER_ID, "flagged-1", cleanEdit);
        assertThat(response.status()).isEqualTo(ListingStatus.FLAGGED);
        assertThat(response.moderationReason()).contains("awaiting moderator review");
    }

    @Test
    @DisplayName("WP01 / FR-CUST-005: returns ACTIVE and PAUSED (unavailable) publicly, hides DRAFT/ARCHIVED/FLAGGED from guests & non-owners")
    void customerFavouriteVisibilityRules() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(null);
        when(listingRepository.findById("paused-1"))
                .thenReturn(Optional.of(persistedListing("paused-1", ListingStatus.PAUSED)));
        when(listingRepository.findById("draft-1"))
                .thenReturn(Optional.of(persistedListing("draft-1", ListingStatus.DRAFT)));
        when(listingRepository.findById("archived-1"))
                .thenReturn(Optional.of(persistedListing("archived-1", ListingStatus.ARCHIVED)));
        when(listingRepository.findById("flagged-1"))
                .thenReturn(Optional.of(persistedListing("flagged-1", ListingStatus.FLAGGED)));

        ListingResponse publicPaused = listingService.getListingForViewer("paused-1", null, null);
        assertThat(publicPaused.status()).isEqualTo(ListingStatus.PAUSED);
        assertThat(publicPaused.availableForBooking()).isFalse();

        assertThatThrownBy(() -> listingService.getListingForViewer("draft-1", null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> listingService.getListingForViewer("archived-1", null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> listingService.getListingForViewer("archived-1", "cust-1", Role.CUSTOMER))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> listingService.getListingForViewer("archived-1", OTHER_PROVIDER_ID, Role.PROVIDER))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> listingService.getListingForViewer("flagged-1", "cust-1", Role.CUSTOMER))
                .isInstanceOf(ResourceNotFoundException.class);

        ListingResponse ownerArchived = listingService.getListingForViewer("archived-1", PROVIDER_ID, Role.PROVIDER);
        assertThat(ownerArchived.status()).isEqualTo(ListingStatus.ARCHIVED);

        ListingResponse ownerFlagged = listingService.getListingForViewer("flagged-1", PROVIDER_ID, Role.PROVIDER);
        assertThat(ownerFlagged.status()).isEqualTo(ListingStatus.FLAGGED);

        ListingResponse moderatorFlagged = listingService.getListingForViewer("flagged-1", MODERATOR_ID, Role.MODERATOR);
        assertThat(moderatorFlagged.status()).isEqualTo(ListingStatus.FLAGGED);
    }

    @Test
    @DisplayName("Moderation requires FLAGGED state and non-blank reason on REJECT")
    void moderationRules() {
        ServiceListing flagged = persistedListing("flagged-1", ListingStatus.FLAGGED);
        flagged.setModerationFlags(List.of("EMAIL_ADDRESS_DETECTED: flag"));
        when(listingRepository.findById("flagged-1")).thenReturn(Optional.of(flagged));
        stubActiveCategoryHierarchy();
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> listingService.moderateListing(
                MODERATOR_ID, "flagged-1", new ListingModerationRequest(ModerationDecision.REJECT, "   ")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MODERATION_REASON_REQUIRED"));

        ListingResponse approved = listingService.moderateListing(
                MODERATOR_ID, "flagged-1", new ListingModerationRequest(ModerationDecision.APPROVE, "False positive"));
        assertThat(approved.status()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(approved.moderationFlags()).isEmpty();
        verify(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, true);

        ServiceListing active = persistedListing("active-1", ListingStatus.ACTIVE);
        when(listingRepository.findById("active-1")).thenReturn(Optional.of(active));

        assertThatThrownBy(() -> listingService.moderateListing(
                MODERATOR_ID, "active-1", new ListingModerationRequest(ModerationDecision.REJECT, "Nope")))
                .isInstanceOf(ResourceConflictException.class);
    }

    @Test
    @DisplayName("Moderation approval cannot activate FLAGGED listings belonging to suspended or unverified providers")
    void moderationApprovalRejectsSuspendedOrUnverifiedProviders() {
        ServiceListing suspendedOwnersListing = persistedListing("flagged-susp", ListingStatus.FLAGGED);
        suspendedOwnersListing.setModerationFlags(List.of("SPAM_DETECTED"));
        when(listingRepository.findById("flagged-susp")).thenReturn(Optional.of(suspendedOwnersListing));
        doThrow(new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_ACCOUNT_INACTIVE", "Account suspended"))
                .when(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, true);

        assertThatThrownBy(() -> listingService.moderateListing(
                MODERATOR_ID,
                "flagged-susp",
                new ListingModerationRequest(ModerationDecision.APPROVE, "Content clean")
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("PROVIDER_ACCOUNT_INACTIVE"));
        assertThat(suspendedOwnersListing.getStatus()).isEqualTo(ListingStatus.FLAGGED);
        verify(listingRepository, never()).save(any(ServiceListing.class));

        ServiceListing unverifiedOwnersListing = persistedListing("flagged-unver", ListingStatus.FLAGGED);
        unverifiedOwnersListing.setProviderId(OTHER_PROVIDER_ID);
        when(listingRepository.findById("flagged-unver")).thenReturn(Optional.of(unverifiedOwnersListing));
        doThrow(new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_NOT_VERIFIED", "Verification not approved"))
                .when(providerEligibilityChecker).assertEligibleToManageListing(OTHER_PROVIDER_ID, true);

        assertThatThrownBy(() -> listingService.moderateListing(
                MODERATOR_ID,
                "flagged-unver",
                new ListingModerationRequest(ModerationDecision.APPROVE, "Content clean")
        ))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("PROVIDER_NOT_VERIFIED"));
        assertThat(unverifiedOwnersListing.getStatus()).isEqualTo(ListingStatus.FLAGGED);
        verify(listingRepository, never()).save(any(ServiceListing.class));

        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));
        ListingResponse rejected = listingService.moderateListing(
                MODERATOR_ID,
                "flagged-susp",
                new ListingModerationRequest(ModerationDecision.REJECT, "Confirmed violation")
        );
        assertThat(rejected.status()).isEqualTo(ListingStatus.REJECTED);
    }

    @Test
    @DisplayName("Moderation approval checks the actual listing owner's eligibility while keeping moderator SecurityContext unchanged")
    void moderationApprovalChecksListingOwnerWithoutMutatingModeratorSecurityContext() {
        ServiceListing ownersFlagged = persistedListing("flagged-owner-2", ListingStatus.FLAGGED);
        ownersFlagged.setProviderId(OTHER_PROVIDER_ID);
        ownersFlagged.setModerationFlags(List.of("EXTERNAL_LINK_DETECTED"));
        when(listingRepository.findById("flagged-owner-2")).thenReturn(Optional.of(ownersFlagged));
        stubActiveCategoryHierarchy();
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        SecurityContext moderatorContext = SecurityContextHolder.createEmptyContext();
        Authentication moderatorAuth = new UsernamePasswordAuthenticationToken(
                new UserPrincipal(MODERATOR_ID, "mod@test.local", Role.MODERATOR),
                null,
                List.of(new SimpleGrantedAuthority("ROLE_MODERATOR"))
        );
        moderatorContext.setAuthentication(moderatorAuth);
        SecurityContextHolder.setContext(moderatorContext);
        try {
            doAnswer(inv -> {
                assertThat(SecurityContextHolder.getContext()).isSameAs(moderatorContext);
                assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(moderatorAuth);
                assertThat(CurrentUser.getUserId()).isEqualTo(MODERATOR_ID);
                assertThat(CurrentUser.getRole()).isEqualTo(Role.MODERATOR);
                return null;
            }).when(providerEligibilityChecker).assertEligibleToManageListing(OTHER_PROVIDER_ID, true);

            ListingResponse approved = listingService.moderateListing(
                    MODERATOR_ID,
                    "flagged-owner-2",
                    new ListingModerationRequest(ModerationDecision.APPROVE, "Verified safe content")
            );

            assertThat(approved.status()).isEqualTo(ListingStatus.ACTIVE);
            assertThat(approved.providerId()).isEqualTo(OTHER_PROVIDER_ID);
            verify(providerEligibilityChecker).assertEligibleToManageListing(OTHER_PROVIDER_ID, true);
            verify(providerEligibilityChecker, never()).assertEligibleToManageListing(MODERATOR_ID, true);
            assertThat(SecurityContextHolder.getContext()).isSameAs(moderatorContext);
            assertThat(CurrentUser.getUserId()).isEqualTo(MODERATOR_ID);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("PriceSnapshot FIXED pricing computes total price/duration with active add-ons and rejects inactive/unknown add-ons or non-ACTIVE listings")
    void priceSnapshotFixedPricingAndValidation() {
        ServiceListing active = persistedListing("active-1", ListingStatus.ACTIVE);
        when(listingRepository.findById("active-1")).thenReturn(Optional.of(active));
        stubActiveCategoryHierarchy();

        PriceSnapshotResponse snapshot = listingService.getListingPriceSnapshot("active-1", List.of("addon-rush"));
        assertThat(snapshot.pricingModel()).isEqualTo(PricingModel.FIXED);
        assertThat(snapshot.basePrice()).isEqualByComparingTo("3500.00");
        assertThat(snapshot.baseDurationMin()).isEqualTo(90);
        assertThat(snapshot.commissionRate()).isEqualByComparingTo("0.12");
        assertThat(snapshot.totalPrice()).isEqualByComparingTo("4500.00");
        assertThat(snapshot.totalDurationMin()).isEqualTo(120);
        assertThat(snapshot.selectedAddOns()).hasSize(1);

        assertThatThrownBy(() -> listingService.getListingPriceSnapshot("active-1", List.of("addon-off")))
                .isInstanceOf(ResourceConflictException.class);

        assertThatThrownBy(() -> listingService.getListingPriceSnapshot("active-1", List.of("unknown-addon")))
                .isInstanceOf(ResourceNotFoundException.class);

        ServiceListing paused = persistedListing("paused-1", ListingStatus.PAUSED);
        when(listingRepository.findById("paused-1")).thenReturn(Optional.of(paused));

        assertThatThrownBy(() -> listingService.getListingPriceSnapshot("paused-1", List.of()))
                .isInstanceOf(ResourceConflictException.class);
    }

    @Test
    @DisplayName("PriceSnapshot HOURLY pricing treats basePrice as covering configured multi-hour durationMin plus add-ons")
    void priceSnapshotHourlyPricingCalculation() {
        ServiceListing hourlyActive = persistedListing("hourly-1", ListingStatus.ACTIVE);
        hourlyActive.setPricingModel(PricingModel.HOURLY);
        hourlyActive.setBasePrice(new BigDecimal("4000.00"));
        hourlyActive.setDurationMin(120);
        when(listingRepository.findById("hourly-1")).thenReturn(Optional.of(hourlyActive));
        stubActiveCategoryHierarchy();

        PriceSnapshotResponse baseOnly = listingService.getListingPriceSnapshot("hourly-1", List.of());
        assertThat(baseOnly.pricingModel()).isEqualTo(PricingModel.HOURLY);
        assertThat(baseOnly.basePrice()).isEqualByComparingTo("4000.00");
        assertThat(baseOnly.baseDurationMin()).isEqualTo(120);
        assertThat(baseOnly.totalPrice()).isEqualByComparingTo("4000.00");
        assertThat(baseOnly.totalDurationMin()).isEqualTo(120);
        assertThat(baseOnly.commissionRate()).isEqualByComparingTo("0.12");

        PriceSnapshotResponse withAddOn = listingService.getListingPriceSnapshot("hourly-1", List.of("addon-rush"));
        assertThat(withAddOn.pricingModel()).isEqualTo(PricingModel.HOURLY);
        assertThat(withAddOn.totalPrice()).isEqualByComparingTo("5000.00");
        assertThat(withAddOn.totalDurationMin()).isEqualTo(150);
    }

    @Test
    @DisplayName("Suspension cascade pauses ACTIVE listings and unsuspending restores only suspension-hidden listings")
    void suspensionVisibilityCascadeAndCategoryBlockCheck() {
        ServiceListing active = persistedListing("l1", ListingStatus.ACTIVE);
        when(listingRepository.findByProviderIdAndStatus(PROVIDER_ID, ListingStatus.ACTIVE))
                .thenReturn(List.of(active));

        listingService.updateProviderSuspensionVisibility(PROVIDER_ID, true);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<ServiceListing>> savedCaptor = ArgumentCaptor.forClass(List.class);
        verify(listingRepository).saveAll(savedCaptor.capture());
        assertThat(savedCaptor.getValue().get(0).getStatus()).isEqualTo(ListingStatus.PAUSED);
        assertThat(savedCaptor.getValue().get(0).isHiddenByProviderSuspension()).isTrue();

        when(listingRepository.existsByCategoryIdAndStatusIn(SUB_CAT_ID, ListingStatus.CATEGORY_BLOCKING_STATUSES))
                .thenReturn(true);
        assertThat(listingService.hasBlockingListingsForCategory(SUB_CAT_ID)).isTrue();
    }

    @Test
    @DisplayName("Step 1 draft saves with null pricing/location and normalizes UI district label; publish rejects null pricing")
    void step1DraftDefaultsAndPublishStrictValidation() {
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateListingRequest step1Draft = new CreateListingRequest(
                SUB_CAT_ID,
                "Emergency Pipe Leak Repair",
                null,
                null,
                null,
                null,
                null,
                "Colombo District (Western Province)",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                true
        );

        ListingResponse draft = listingService.createListing(PROVIDER_ID, step1Draft);
        assertThat(draft.status()).isEqualTo(ListingStatus.DRAFT);
        assertThat(draft.district()).isEqualTo("Colombo");
        assertThat(draft.location()).isNotNull();
        assertThat(draft.coverageRadiusKm()).isEqualTo(15);

        CreateListingRequest publishMissingPrice = new CreateListingRequest(
                SUB_CAT_ID,
                "Emergency Pipe Leak Repair",
                "Complete pipe leak inspection, valve replacement, and pressure testing across Colombo.",
                PricingModel.FIXED,
                null,
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/1.jpg"),
                null,
                null,
                false
        );

        assertThatThrownBy(() -> listingService.createListing(PROVIDER_ID, publishMissingPrice))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("Accepts +0 Mins add-on duration, flags contact leak in add-on description, and rejects out-of-Sri-Lanka coordinates")
    void zeroDurationAddOnDescriptionScreeningAndSriLankaBounds() {
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        CreateListingRequest withZeroMinAddOnLeak = new CreateListingRequest(
                SUB_CAT_ID,
                "Emergency Pipe Leak Repair",
                "Complete pipe leak inspection, valve replacement, and pressure testing across Colombo.",
                PricingModel.FIXED,
                new BigDecimal("2800.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/1.jpg"),
                null,
                List.of(new AddOnItemRequest(
                        null,
                        "Emergency Night Callout",
                        "Call 0771234567 after 8 PM",
                        new BigDecimal("1500.00"),
                        0,
                        true
                )),
                false
        );

        ListingResponse flagged = listingService.createListing(PROVIDER_ID, withZeroMinAddOnLeak);
        assertThat(flagged.status()).isEqualTo(ListingStatus.FLAGGED);
        assertThat(flagged.activeAddOnCount()).isEqualTo(1);
        assertThat(flagged.addOns().get(0).extraDurationMin()).isZero();
        assertThat(flagged.addOns().get(0).description()).isEqualTo("Call 0771234567 after 8 PM");

        CreateListingRequest outOfBounds = new CreateListingRequest(
                SUB_CAT_ID,
                "Emergency Pipe Leak Repair",
                "Complete pipe leak inspection, valve replacement, and pressure testing across Colombo.",
                PricingModel.FIXED,
                new BigDecimal("2800.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(0.0, 0.0),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/1.jpg"),
                null,
                List.of(),
                false
        );

        assertThatThrownBy(() -> listingService.createListing(PROVIDER_ID, outOfBounds))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("INVALID_LOCATION_BOUNDS"));
    }

    @Test
    @DisplayName("FR-CUST-005 batch lookup returns ACTIVE and ordinary PAUSED in order, excluding suspension-hidden, DRAFT, ARCHIVED, and FLAGGED")
    void batchGetListingsByIdsRespectsOrderAndPrivacy() {
        ServiceListing active = persistedListing("id-active", ListingStatus.ACTIVE);
        ServiceListing paused = persistedListing("id-paused", ListingStatus.PAUSED);
        ServiceListing suspensionHidden = persistedListing("id-suspended-paused", ListingStatus.PAUSED);
        suspensionHidden.setHiddenByProviderSuspension(true);
        ServiceListing draft = persistedListing("id-draft", ListingStatus.DRAFT);
        ServiceListing archived = persistedListing("id-archived", ListingStatus.ARCHIVED);
        ServiceListing flagged = persistedListing("id-flagged", ListingStatus.FLAGGED);

        when(listingRepository.findAllById(any()))
                .thenReturn(List.of(flagged, archived, suspensionHidden, paused, draft, active));
        stubActiveCategoryHierarchy();

        List<ListingResponse> results = listingService.getListingsByIds(
                List.of("id-active", "id-draft", "id-suspended-paused", "id-archived", "id-paused", "id-flagged"));

        assertThat(results).extracting(ListingResponse::id)
                .containsExactly("id-active", "id-paused");
        assertThat(results.get(0).availableForBooking()).isTrue();
        assertThat(results.get(0).version()).isNull();
        assertThat(results.get(0).addOns()).hasSize(1);
        assertThat(results.get(1).availableForBooking()).isFalse();
    }

    @Test
    @DisplayName("Category or parent deactivation marks categoryActive=false and counts inactive categories in dashboard summary")
    void categoryDeactivationAndDashboardSummaryAndSearchAndRatingAndRateLimit() {
        ServiceListing active = persistedListing("l-active", ListingStatus.ACTIVE);
        ServiceListing paused = persistedListing("l-paused", ListingStatus.PAUSED);
        paused.setCategoryId("cat-sub-inactive-parent");

        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID))
                .thenReturn(List.of(active, paused));
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findById(SUB_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(categoryLookupPort.findById(ROOT_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10"))));
        when(categoryLookupPort.findById("cat-sub-inactive-parent")).thenReturn(Optional.of(
                new CategorySnapshot("cat-sub-inactive-parent", "Drain Cleaning", "cat-root-off", true, new BigDecimal("0.10"))));
        when(categoryLookupPort.findById("cat-root-off")).thenReturn(Optional.of(
                new CategorySnapshot("cat-root-off", "Plumbing", null, false, new BigDecimal("0.10"))));

        ProviderListingDashboardSummaryResponse summary = listingService.getMyListingsSummary(PROVIDER_ID);
        assertThat(summary.totalListings()).isEqualTo(2);
        assertThat(summary.activeCount()).isEqualTo(1);
        assertThat(summary.pausedCount()).isEqualTo(1);
        assertThat(summary.categoryInactiveCount()).isEqualTo(1);

        when(listingRepository.findByProviderIdAndTitleContainingIgnoreCaseOrderByUpdatedAtDesc(
                PROVIDER_ID, "Electrical", PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(active)));
        Page<ListingSummaryResponse> searched = listingService.getMyListings(
                PROVIDER_ID, null, "Electrical", PageRequest.of(0, 20));
        assertThat(searched.getContent()).hasSize(1);
        assertThat(searched.getContent().get(0).activeAddOnCount()).isEqualTo(1);
        assertThat(searched.getContent().get(0).categoryActive()).isTrue();

        when(listingRepository.findById("l-paused")).thenReturn(Optional.of(paused));
        ListingResponse pausedRead = listingService.getListingForViewer("l-paused", PROVIDER_ID, Role.PROVIDER);
        assertThat(pausedRead.categoryActive()).isFalse();
        assertThat(pausedRead.availableForBooking()).isFalse();

        when(listingRepository.findById("l-active")).thenReturn(Optional.of(active));
        listingService.updateListingRatingStats("l-active", 4.9, 34);
        assertThat(active.getRatingAvg()).isEqualTo(4.9);
        assertThat(active.getRatingCount()).isEqualTo(34);

        when(rateLimitServiceProvider.getIfAvailable()).thenReturn(rateLimitService);
        org.mockito.Mockito.doThrow(new RateLimitExceededException(60))
                .when(rateLimitService)
                .check(any(), any(), org.mockito.ArgumentMatchers.anyInt(), any());

        assertThatThrownBy(() -> listingService.createListing(
                PROVIDER_ID,
                validCreateRequest("Complete home breaker panel fault diagnosis and earthing safety maintenance.", false)
        )).isInstanceOf(RateLimitExceededException.class);
    }

    @Test
    @DisplayName("Missing category, missing parent category, and unavailable lookup fail closed on both full and summary DTOs")
    void missingOrUnavailableCategoryFailsClosedAcrossFullAndSummaryDtos() {
        ServiceListing active = persistedListing("l-active", ListingStatus.ACTIVE);

        // 1. Unavailable CategoryLookupPort bean
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(null);
        when(listingRepository.findById("l-active")).thenReturn(Optional.of(active));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(active)));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID))
                .thenReturn(List.of(active));

        ListingResponse unavailableFull = listingService.getListingForViewer("l-active", PROVIDER_ID, Role.PROVIDER);
        assertThat(unavailableFull.categoryActive()).isFalse();
        assertThat(unavailableFull.availableForBooking()).isFalse();

        Page<ListingSummaryResponse> unavailablePage = listingService.getMyListings(
                PROVIDER_ID, null, null, PageRequest.of(0, 20));
        assertThat(unavailablePage.getContent().get(0).categoryActive()).isFalse();
        assertThat(unavailablePage.getContent().get(0).availableForBooking()).isFalse();
        assertThat(listingService.getMyListingsSummary(PROVIDER_ID).categoryInactiveCount()).isEqualTo(1);

        // 2. Category ID cannot be resolved (missing category)
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findById(SUB_CAT_ID)).thenReturn(Optional.empty());

        ListingResponse missingCatFull = listingService.getListingForViewer("l-active", null, null);
        assertThat(missingCatFull.categoryActive()).isFalse();
        assertThat(missingCatFull.availableForBooking()).isFalse();

        Page<ListingSummaryResponse> missingCatPage = listingService.getMyListings(
                PROVIDER_ID, null, null, PageRequest.of(0, 20));
        assertThat(missingCatPage.getContent().get(0).categoryActive()).isFalse();
        assertThat(missingCatPage.getContent().get(0).availableForBooking()).isFalse();

        // 3. Active child category whose parent category cannot be resolved (missing parent)
        when(categoryLookupPort.findById(SUB_CAT_ID)).thenReturn(Optional.of(
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(categoryLookupPort.findById(ROOT_CAT_ID)).thenReturn(Optional.empty());

        ListingResponse missingParentFull = listingService.getListingForViewer("l-active", null, null);
        assertThat(missingParentFull.categoryActive()).isFalse();
        assertThat(missingParentFull.availableForBooking()).isFalse();

        Page<ListingSummaryResponse> missingParentPage = listingService.getMyListings(
                PROVIDER_ID, null, null, PageRequest.of(0, 20));
        assertThat(missingParentPage.getContent().get(0).categoryActive()).isFalse();
        assertThat(missingParentPage.getContent().get(0).availableForBooking()).isFalse();
        assertThat(listingService.getMyListingsSummary(PROVIDER_ID).categoryInactiveCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("Anonymous and empty SecurityContext lookups on getListingById expose customer-safe details only and hide non-public listings")
    void getListingByIdSafelyHandlesAnonymousAndEmptyAuthContext() {
        ServiceListing active = persistedListing("public-active", ListingStatus.ACTIVE);
        active.setModerationFlags(List.of("HISTORICAL_FLAG"));
        active.setModerationReason("Internal moderator audit note");
        active.setModeratedAt(Instant.now());
        ServiceListing draft = persistedListing("private-draft", ListingStatus.DRAFT);
        ServiceListing archived = persistedListing("private-archived", ListingStatus.ARCHIVED);

        when(listingRepository.findById("public-active")).thenReturn(Optional.of(active));
        when(listingRepository.findById("private-draft")).thenReturn(Optional.of(draft));
        when(listingRepository.findById("private-archived")).thenReturn(Optional.of(archived));
        stubActiveCategoryHierarchy();

        try {
            SecurityContextHolder.clearContext();
            ListingResponse clearedRead = listingService.getListingById("public-active");
            assertThat(clearedRead.status()).isEqualTo(ListingStatus.ACTIVE);
            assertThat(clearedRead.availableForBooking()).isTrue();
            assertThat(clearedRead.moderationFlags()).isEmpty();
            assertThat(clearedRead.moderationReason()).isNull();
            assertThat(clearedRead.moderatedAt()).isNull();
            assertThat(clearedRead.version()).isNull();
            assertThat(clearedRead.addOns()).hasSize(1);
            assertThatThrownBy(() -> listingService.getListingById("private-draft"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> listingService.getListingById("private-archived"))
                    .isInstanceOf(ResourceNotFoundException.class);

            SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                    "anon-key", "anonymousUser", AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
            ListingResponse anonRead = listingService.getListingById("public-active");
            assertThat(anonRead.id()).isEqualTo("public-active");
            assertThat(anonRead.moderationFlags()).isEmpty();
            assertThat(anonRead.moderationReason()).isNull();
            assertThat(anonRead.moderatedAt()).isNull();
            assertThat(anonRead.version()).isNull();
            assertThat(anonRead.addOns()).hasSize(1);
            assertThatThrownBy(() -> listingService.getListingById("private-draft"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> listingService.getListingById("private-archived"))
                    .isInstanceOf(ResourceNotFoundException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("BR-010: excludes suspension-hidden PAUSED listings from guest/customer lookups while keeping owner, moderator, and ordinary PAUSED visibility")
    void suspendedProviderListingsHiddenFromPublicWhileOrdinaryPausedRemainsReadable() {
        ServiceListing activeListing = persistedListing("susp-active", ListingStatus.ACTIVE);
        ServiceListing ordinaryPaused = persistedListing("ord-paused", ListingStatus.PAUSED);

        when(listingRepository.findByProviderIdAndStatus(PROVIDER_ID, ListingStatus.ACTIVE))
                .thenReturn(List.of(activeListing));
        listingService.updateProviderSuspensionVisibility(PROVIDER_ID, true);

        assertThat(activeListing.getStatus()).isEqualTo(ListingStatus.PAUSED);
        assertThat(activeListing.isHiddenByProviderSuspension()).isTrue();

        when(listingRepository.findById("susp-active")).thenReturn(Optional.of(activeListing));
        when(listingRepository.findById("ord-paused")).thenReturn(Optional.of(ordinaryPaused));
        when(listingRepository.findAllById(any())).thenReturn(List.of(activeListing, ordinaryPaused));
        stubActiveCategoryHierarchy();

        try {
            // Single-listing public/guest & customer & other-provider checks reject suspension-hidden PAUSED
            SecurityContextHolder.clearContext();
            assertThatThrownBy(() -> listingService.getListingById("susp-active"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> listingService.getListingForViewer("susp-active", null, null))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> listingService.getListingForViewer("susp-active", "cust-1", Role.CUSTOMER))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> listingService.getListingForViewer("susp-active", OTHER_PROVIDER_ID, Role.PROVIDER))
                    .isInstanceOf(ResourceNotFoundException.class);

            // Ordinary PAUSED listing remains publicly readable as unavailable (WP01/FR-CUST-005 contract)
            ListingResponse publicOrdinaryPaused = listingService.getListingById("ord-paused");
            assertThat(publicOrdinaryPaused.status()).isEqualTo(ListingStatus.PAUSED);
            assertThat(publicOrdinaryPaused.availableForBooking()).isFalse();

            // Batch favourites retrieval filters out suspension-hidden while retaining ordinary PAUSED
            List<ListingResponse> batchResults = listingService.getListingsByIds(List.of("susp-active", "ord-paused"));
            assertThat(batchResults).extracting(ListingResponse::id).containsExactly("ord-paused");
            assertThat(batchResults.get(0).status()).isEqualTo(ListingStatus.PAUSED);
            assertThat(batchResults.get(0).availableForBooking()).isFalse();

            // Owner, MODERATOR, and SUPER_ADMIN retain authorized access to suspension-hidden listings
            ListingResponse ownerView = listingService.getListingForViewer("susp-active", PROVIDER_ID, Role.PROVIDER);
            assertThat(ownerView.status()).isEqualTo(ListingStatus.PAUSED);
            assertThat(ownerView.availableForBooking()).isFalse();

            ListingResponse moderatorView = listingService.getListingForViewer("susp-active", MODERATOR_ID, Role.MODERATOR);
            assertThat(moderatorView.status()).isEqualTo(ListingStatus.PAUSED);
            assertThat(moderatorView.availableForBooking()).isFalse();

            ListingResponse superAdminView = listingService.getListingForViewer("susp-active", "super-1", Role.SUPER_ADMIN);
            assertThat(superAdminView.status()).isEqualTo(ListingStatus.PAUSED);
            assertThat(superAdminView.availableForBooking()).isFalse();

            // Unsuspending restores ACTIVE status and public visibility
            when(listingRepository.findByProviderIdAndHiddenByProviderSuspensionTrue(PROVIDER_ID))
                    .thenReturn(List.of(activeListing));
            listingService.updateProviderSuspensionVisibility(PROVIDER_ID, false);
            assertThat(activeListing.getStatus()).isEqualTo(ListingStatus.ACTIVE);
            assertThat(activeListing.isHiddenByProviderSuspension()).isFalse();

            ListingResponse restoredPublicView = listingService.getListingById("susp-active");
            assertThat(restoredPublicView.status()).isEqualTo(ListingStatus.ACTIVE);
            assertThat(restoredPublicView.availableForBooking()).isTrue();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("Finding #1: unsuspension keeps suspension-hidden listings PAUSED and hidden when provider is unverified, inactive, or verification lookup fails")
    void unsuspensionPreventsReactivationWhenProviderIneligibleAndPreservesVisibilityRules() {
        ServiceListing hiddenPaused = persistedListing("susp-hidden", ListingStatus.PAUSED);
        hiddenPaused.setHiddenByProviderSuspension(true);
        ServiceListing ordinaryPaused = persistedListing("ord-paused", ListingStatus.PAUSED);

        when(listingRepository.findByProviderIdAndHiddenByProviderSuspensionTrue(PROVIDER_ID))
                .thenReturn(List.of(hiddenPaused));
        when(listingRepository.findById("susp-hidden")).thenReturn(Optional.of(hiddenPaused));
        when(listingRepository.findById("ord-paused")).thenReturn(Optional.of(ordinaryPaused));
        when(listingRepository.findAllById(any())).thenReturn(List.of(hiddenPaused, ordinaryPaused));
        stubActiveCategoryHierarchy();

        for (ApiException failure : List.of(
                new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_NOT_VERIFIED", "Verification rejected"),
                new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_ACCOUNT_INACTIVE", "Account inactive"),
                new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_VERIFICATION_UNAVAILABLE", "Facade outage")
        )) {
            doThrow(failure).when(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, true);

            listingService.updateProviderSuspensionVisibility(PROVIDER_ID, false);

            assertThat(hiddenPaused.getStatus()).isEqualTo(ListingStatus.PAUSED);
            assertThat(hiddenPaused.isHiddenByProviderSuspension()).isTrue();
            assertThat(ordinaryPaused.getStatus()).isEqualTo(ListingStatus.PAUSED);
            assertThat(ordinaryPaused.isHiddenByProviderSuspension()).isFalse();
        }
        verify(listingRepository, never()).saveAll(any());

        try {
            SecurityContextHolder.clearContext();
            assertThatThrownBy(() -> listingService.getListingById("susp-hidden"))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThatThrownBy(() -> listingService.getListingForViewer("susp-hidden", "cust-1", Role.CUSTOMER))
                    .isInstanceOf(ResourceNotFoundException.class);
            assertThat(listingService.getListingsByIds(List.of("susp-hidden", "ord-paused")))
                    .extracting(ListingResponse::id)
                    .containsExactly("ord-paused");
            assertThatThrownBy(() -> listingService.getListingPriceSnapshot("susp-hidden", List.of()))
                    .isInstanceOf(ResourceConflictException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("LISTING_NOT_BOOKABLE"));

            ListingResponse ordinaryPublic = listingService.getListingById("ord-paused");
            assertThat(ordinaryPublic.status()).isEqualTo(ListingStatus.PAUSED);
            assertThat(ordinaryPublic.availableForBooking()).isFalse();

            assertThat(listingService.getListingForViewer("susp-hidden", PROVIDER_ID, Role.PROVIDER).status())
                    .isEqualTo(ListingStatus.PAUSED);
            assertThat(listingService.getListingForViewer("susp-hidden", MODERATOR_ID, Role.MODERATOR).status())
                    .isEqualTo(ListingStatus.PAUSED);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    @Test
    @DisplayName("Finding #2: price snapshot rejects ACTIVE listing when provider verification is non-approved, account is inactive, or WP02 lookup fails")
    void priceSnapshotBlocksIneligibleOrUnavailableProviders() {
        ServiceListing active = persistedListing("active-1", ListingStatus.ACTIVE);
        when(listingRepository.findById("active-1")).thenReturn(Optional.of(active));

        doThrow(new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_NOT_VERIFIED", "Verification revoked"))
                .when(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, true);
        assertThatThrownBy(() -> listingService.getListingPriceSnapshot("active-1", List.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("PROVIDER_NOT_VERIFIED");
                });

        doThrow(new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_ACCOUNT_INACTIVE", "Provider suspended"))
                .when(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, true);
        assertThatThrownBy(() -> listingService.getListingPriceSnapshot("active-1", List.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("PROVIDER_ACCOUNT_INACTIVE");
                });

        doThrow(new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_VERIFICATION_UNAVAILABLE", "WP02 lookup failed"))
                .when(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, true);
        assertThatThrownBy(() -> listingService.getListingPriceSnapshot("active-1", List.of()))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(apiEx.getErrorCode()).isEqualTo("PROVIDER_VERIFICATION_UNAVAILABLE");
                });
    }

    @ParameterizedTest
    @EnumSource(
            value = ProviderVerificationStatus.class,
            names = {"NOT_SUBMITTED", "SUBMITTED", "UNDER_REVIEW", "REJECTED", "RESUBMISSION_REQUESTED", "SUSPENDED", "EXPIRED"}
    )
    @DisplayName("End-to-end WP02 facade blocks unsuspension reactivation and price snapshots for non-APPROVED statuses while allowing APPROVED")
    void endToEndWp02FacadeEnforcesEligibilityOnUnsuspensionAndPriceSnapshot(ProviderVerificationStatus nonApprovedStatus) {
        UserInternalService userInternalService = mock(UserInternalService.class);
        ProviderProfileRepository profileRepo = mock(ProviderProfileRepository.class);
        ProviderVerificationRepository verificationRepo = mock(ProviderVerificationRepository.class);

        ProviderVerificationFacadeImpl realFacade = new ProviderVerificationFacadeImpl(profileRepo, verificationRepo);
        ProviderVerificationLookupAdapter realAdapter = new ProviderVerificationLookupAdapter(realFacade);
        @SuppressWarnings("unchecked")
        ObjectProvider<ProviderVerificationPort> verificationPortProvider = mock(ObjectProvider.class);
        when(verificationPortProvider.getIfAvailable()).thenReturn(realAdapter);
        ProviderEligibilityChecker realEligibilityChecker =
                new ProviderEligibilityCheckerImpl(userInternalService, verificationPortProvider);

        ListingServiceImpl realChainListingService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                realEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider
        );

        User activeUser = new User();
        activeUser.setId(PROVIDER_ID);
        activeUser.setRole(Role.PROVIDER);
        activeUser.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById(PROVIDER_ID)).thenReturn(activeUser);

        ProviderProfile profile = mock(ProviderProfile.class);
        when(profile.getId()).thenReturn("profile-1");
        when(profileRepo.findByUserId(PROVIDER_ID)).thenReturn(Optional.of(profile));

        ProviderVerification verification = new ProviderVerification();
        verification.setStatus(nonApprovedStatus);
        when(verificationRepo.findByProviderId("profile-1")).thenReturn(Optional.of(verification));

        ServiceListing hiddenPaused = persistedListing("susp-e2e", ListingStatus.PAUSED);
        hiddenPaused.setHiddenByProviderSuspension(true);
        when(listingRepository.findByProviderIdAndHiddenByProviderSuspensionTrue(PROVIDER_ID))
                .thenReturn(List.of(hiddenPaused));

        ServiceListing activeListing = persistedListing("active-e2e", ListingStatus.ACTIVE);
        activeListing.setPricingModel(PricingModel.HOURLY);
        when(listingRepository.findById("active-e2e")).thenReturn(Optional.of(activeListing));
        stubActiveCategoryHierarchy();

        // 1. Non-APPROVED status blocks unsuspension reactivation and price snapshot
        realChainListingService.updateProviderSuspensionVisibility(PROVIDER_ID, false);
        assertThat(hiddenPaused.getStatus()).isEqualTo(ListingStatus.PAUSED);
        assertThat(hiddenPaused.isHiddenByProviderSuspension()).isTrue();
        verify(listingRepository, never()).saveAll(any());

        assertThatThrownBy(() -> realChainListingService.getListingPriceSnapshot("active-e2e", List.of("addon-rush")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("PROVIDER_NOT_VERIFIED"));

        // 2. Temporary WP02 outage fails closed across both paths
        when(verificationRepo.findByProviderId("profile-1")).thenThrow(new IllegalStateException("WP02 DB outage"));
        realChainListingService.updateProviderSuspensionVisibility(PROVIDER_ID, false);
        assertThat(hiddenPaused.getStatus()).isEqualTo(ListingStatus.PAUSED);
        assertThat(hiddenPaused.isHiddenByProviderSuspension()).isTrue();

        assertThatThrownBy(() -> realChainListingService.getListingPriceSnapshot("active-e2e", List.of("addon-rush")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(apiEx.getErrorCode()).isEqualTo("PROVIDER_VERIFICATION_UNAVAILABLE");
                });

        // 3. Once APPROVED and ACTIVE, unsuspension restores ACTIVE and HOURLY price snapshot succeeds
        verification.setStatus(ProviderVerificationStatus.APPROVED);
        doReturn(Optional.of(verification)).when(verificationRepo).findByProviderId("profile-1");

        realChainListingService.updateProviderSuspensionVisibility(PROVIDER_ID, false);
        assertThat(hiddenPaused.getStatus()).isEqualTo(ListingStatus.ACTIVE);
        assertThat(hiddenPaused.isHiddenByProviderSuspension()).isFalse();
        verify(listingRepository).saveAll(List.of(hiddenPaused));

        PriceSnapshotResponse snapshot = realChainListingService.getListingPriceSnapshot("active-e2e", List.of("addon-rush"));
        assertThat(snapshot.pricingModel()).isEqualTo(PricingModel.HOURLY);
        assertThat(snapshot.totalPrice()).isEqualByComparingTo("4500.00");
        assertThat(snapshot.totalDurationMin()).isEqualTo(120);
        assertThat(snapshot.commissionRate()).isEqualByComparingTo("0.12");
    }

    @Test
    @DisplayName("Public search builds all supported filters and server-side pagination in MongoDB")
    void searchPublicListingsAppliesServerSideFiltersAndPagination() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10")),
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        ServiceListing listing = persistedListing("search-1", ListingStatus.ACTIVE);
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of(listing));
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(9L);

        Pageable pageable = PageRequest.of(1, 2,
                Sort.by(Sort.Order.desc("basePrice"), Sort.Order.asc("id")));

        Page<ListingResponse> page = searchService.searchPublicListings(
                "wiring",
                "Colombo",
                SUB_CAT_ID,
                new BigDecimal("5000.00"),
                Set.of(PROVIDER_ID),
                pageable
        );

        assertThat(page.getTotalElements()).isEqualTo(9L);
        assertThat(page.getNumber()).isEqualTo(1);
        assertThat(page.getSize()).isEqualTo(2);
        assertThat(page.getContent()).extracting(ListingResponse::id).containsExactly("search-1");

        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(findCaptor.capture(), eq(ServiceListing.class));
        Document findQuery = findCaptor.getValue().getQueryObject();
        assertThat(findQuery.toString()).contains(
                "status", "hiddenByProviderSuspension", "title", "description",
                "district", "baseCity", "serviceAreas", "categoryId", "basePrice", "providerId");
        @SuppressWarnings("unchecked")
        List<Document> andFilters = (List<Document>) findQuery.get("$and");
        Document basePriceFilter = andFilters.stream()
                .map(filter -> (Document) filter.get("basePrice"))
                .filter(filter -> filter != null)
                .findFirst()
                .orElseThrow();
        assertThat(basePriceFilter.get("$lte")).isInstanceOf(Decimal128.class);
        assertThat(findCaptor.getValue().getSkip()).isEqualTo(2);
        assertThat(findCaptor.getValue().getLimit()).isEqualTo(2);
        assertThat(page.getSort().getOrderFor("basePrice").getDirection())
                .isEqualTo(Sort.Direction.DESC);

        ArgumentCaptor<Query> countCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).count(countCaptor.capture(), eq(ServiceListing.class));
        assertThat(countCaptor.getValue().getSkip()).isZero();
        assertThat(countCaptor.getValue().getLimit()).isZero();
    }

    @Test
    @DisplayName("Public keyword search matches active category names partially and case-insensitively")
    void searchPublicListingsMatchesActiveCategoryNamePartiallyCaseInsensitive() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10")),
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class)))
                .thenReturn(List.of(persistedListing("search-wiring", ListingStatus.ACTIVE)));
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(2L);

        Page<ListingResponse> page = searchService.searchPublicListings(
                "wIrInG", null, null, null, null, PageRequest.of(0, 1));

        assertThat(page.getTotalElements()).isEqualTo(2L);
        assertThat(page.getContent()).extracting(ListingResponse::id).containsExactly("search-wiring");
        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(findCaptor.capture(), eq(ServiceListing.class));
        assertThat(keywordCategoryIds(findCaptor.getValue().getQueryObject())).containsExactly(SUB_CAT_ID);
    }

    @Test
    @DisplayName("Public keyword search matches only listings directly in the matched category")
    void searchPublicListingsDoesNotExpandMatchedParentCategoryToDescendants() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10")),
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(0L);

        searchService.searchPublicListings(
                "Electrical", null, null, null, null, PageRequest.of(0, 10));

        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(findCaptor.capture(), eq(ServiceListing.class));
        assertThat(keywordCategoryIds(findCaptor.getValue().getQueryObject()))
                .containsExactly(ROOT_CAT_ID)
                .doesNotContain(SUB_CAT_ID);
    }

    @Test
    @DisplayName("Public keyword search excludes inactive categories from category-name matching")
    void searchPublicListingsExcludesInactiveCategoriesFromKeywordMatching() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10")),
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, false, new BigDecimal("0.12"))));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(0L);

        searchService.searchPublicListings(
                "Wiring", null, null, null, null, PageRequest.of(0, 10));

        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(findCaptor.capture(), eq(ServiceListing.class));
        assertThat(keywordCategoryIds(findCaptor.getValue().getQueryObject())).isEmpty();
    }

    @Test
    @DisplayName("Public keyword search treats category regex metacharacters literally")
    void searchPublicListingsTreatsRegexMetacharactersInCategoryNamesLiterally() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10")),
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(0L);

        searchService.searchPublicListings(
                ".*", null, null, null, null, PageRequest.of(0, 10));

        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(findCaptor.capture(), eq(ServiceListing.class));
        Document findQuery = findCaptor.getValue().getQueryObject();
        assertThat(keywordCategoryIds(findQuery)).isEmpty();
        assertThat(keywordTitleRegex(findQuery)).isEqualTo(Pattern.quote(".*"));
    }

    @Test
    @DisplayName("Public category keyword search keeps total count and pagination consistent")
    void searchPublicListingsCategoryKeywordUsesConsistentCountAndPagination() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Plumbing", null, true, new BigDecimal("0.10"))));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class)))
                .thenReturn(List.of(persistedListing("search-plumbing", ListingStatus.ACTIVE)));
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(3L);

        Page<ListingResponse> page = searchService.searchPublicListings(
                "Plumbing", null, null, null, null, PageRequest.of(1, 1));

        assertThat(page.getTotalElements()).isEqualTo(3L);
        assertThat(page.getNumber()).isEqualTo(1);
        assertThat(page.getSize()).isEqualTo(1);
        ArgumentCaptor<Query> findCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(findCaptor.capture(), eq(ServiceListing.class));
        assertThat(findCaptor.getValue().getSkip()).isEqualTo(1);
        assertThat(findCaptor.getValue().getLimit()).isEqualTo(1);
        assertThat(keywordCategoryIds(findCaptor.getValue().getQueryObject())).containsExactly(ROOT_CAT_ID);
        ArgumentCaptor<Query> countCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).count(countCaptor.capture(), eq(ServiceListing.class));
        assertThat(countCaptor.getValue().getSkip()).isZero();
        assertThat(countCaptor.getValue().getLimit()).isZero();
    }

    @SuppressWarnings("unchecked")
    private static Set<String> keywordCategoryIds(Document findQuery) {
        List<Document> andFilters = (List<Document>) findQuery.get("$and");
        if (andFilters == null) {
            return Set.of();
        }
        for (Document filter : andFilters) {
            List<Document> orFilters = (List<Document>) filter.get("$or");
            if (orFilters == null) {
                continue;
            }
            for (Document orFilter : orFilters) {
                Document categoryFilter = (Document) orFilter.get("categoryId");
                if (categoryFilter != null) {
                    Collection<?> inIds = (Collection<?>) categoryFilter.get("$in");
                    Set<String> ids = new LinkedHashSet<>();
                    for (Object id : inIds) {
                        ids.add((String) id);
                    }
                    return ids;
                }
            }
        }
        return Set.of();
    }

    @SuppressWarnings("unchecked")
    private static String keywordTitleRegex(Document findQuery) {
        List<Document> andFilters = (List<Document>) findQuery.get("$and");
        for (Document filter : andFilters) {
            List<Document> orFilters = (List<Document>) filter.get("$or");
            if (orFilters == null) {
                continue;
            }
            for (Document orFilter : orFilters) {
                Object titleFilter = orFilter.get("title");
                if (titleFilter instanceof Pattern pattern) {
                    return pattern.pattern();
                }
                if (titleFilter instanceof Document document) {
                    return (String) document.get("$regex");
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("Public search fails closed when the active catalog is empty")
    void searchPublicListingsFailsClosedWithoutActiveCategories() {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of());
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(0L);


        Page<ListingResponse> page = searchService.searchPublicListings(
                null, null, null, null, null, PageRequest.of(0, 12));

        assertThat(page.getContent()).isEmpty();
        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).find(queryCaptor.capture(), eq(ServiceListing.class));
        assertThat(queryCaptor.getValue().getQueryObject().toString()).contains("categoryId");
    }

    @Test
    @DisplayName("Public search fails closed and returns empty page when providerIds filter is empty")
    void searchPublicListingsReturnsEmptyPageWhenProviderIdsEmpty() {

        Page<ListingResponse> page = searchService.searchPublicListings(
                null, null, null, null, Set.of(), PageRequest.of(0, 12));

        assertThat(page.getContent()).isEmpty();
        assertThat(page.getTotalElements()).isZero();
        verify(mongoTemplate, never()).find(any(Query.class), eq(ServiceListing.class));
    }

    @Test
    @DisplayName("Public search fails clearly when MongoTemplate was not injected")
    void searchPublicListingsRequiresMongoTemplate() {
        assertThatThrownBy(() -> listingService.searchPublicListings(
                null, null, null, null, PageRequest.of(0, 12)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MongoTemplate");
    }

    @ParameterizedTest(name = "excludes {0} from public discovery")
    @EnumSource(value = ListingStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "ACTIVE")
    @DisplayName("Public search and provider listings restrict discovery to ACTIVE")
    void publicDiscoveryQueriesOnlyAllowActiveStatuses(ListingStatus excludedStatus) {
        when(categoryLookupPortProvider.getIfAvailable()).thenReturn(categoryLookupPort);
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10"))));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of());
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(0L);


        searchService.searchPublicListings(null, null, null, null, null, PageRequest.of(0, 12));
        searchService.getPublicListingsByProviderId(PROVIDER_ID);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate, times(2)).find(queryCaptor.capture(), eq(ServiceListing.class));
        for (Query query : queryCaptor.getAllValues()) {
            String queryText = query.getQueryObject().toString();
            assertThat(queryText).contains("status", "ACTIVE");
            assertThat(queryText).doesNotContain(excludedStatus.name());
        }
    }

    @Test
    @DisplayName("WP08 PR #41: reads live published rating aggregates from ListingRatingPort across listing responses")
    void liveRatingsFromReviewFacadeOverrideStoredListingStats() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingRatingPort> ratingPortProvider = mock(ObjectProvider.class);
        ListingRatingPort ratingPort = mock(ListingRatingPort.class);
        when(ratingPortProvider.getIfAvailable()).thenReturn(ratingPort);
        when(ratingPort.findListingRating("lst-rated"))
                .thenReturn(Optional.of(new ListingRatingSnapshot(4.8, 27)));

        ListingServiceImpl ratedService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                ratingPortProvider
        );

        ServiceListing active = persistedListing("lst-rated", ListingStatus.ACTIVE);
        active.setRatingAvg(0.0);
        active.setRatingCount(0);

        stubActiveCategoryHierarchy();
        when(categoryLookupPort.findActiveCategories()).thenReturn(List.of(
                new CategorySnapshot(ROOT_CAT_ID, "Electrical", null, true, new BigDecimal("0.10")),
                new CategorySnapshot(SUB_CAT_ID, "Wiring Repair", ROOT_CAT_ID, true, new BigDecimal("0.12"))));
        when(listingRepository.findById("lst-rated")).thenReturn(Optional.of(active));
        when(listingRepository.findAllById(any())).thenReturn(List.of(active));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(active)));
        when(listingRepository.findByStatusOrderByCreatedAtAsc(ListingStatus.ACTIVE, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(active)));
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));
        when(mongoTemplate.find(any(Query.class), eq(ServiceListing.class))).thenReturn(List.of(active));
        when(mongoTemplate.count(any(Query.class), eq(ServiceListing.class))).thenReturn(1L);

        ListingResponse detail = ratedService.getListingForViewer("lst-rated", null, null);
        assertThat(detail.ratingAvg()).isEqualTo(4.8);
        assertThat(detail.ratingCount()).isEqualTo(27);

        Page<ListingSummaryResponse> myListings = ratedService.getMyListings(
                PROVIDER_ID, null, null, PageRequest.of(0, 20));
        assertThat(myListings.getContent().get(0).ratingAvg()).isEqualTo(4.8);
        assertThat(myListings.getContent().get(0).ratingCount()).isEqualTo(27);

        List<ListingResponse> byIds = ratedService.getListingsByIds(List.of("lst-rated"));
        assertThat(byIds.get(0).ratingAvg()).isEqualTo(4.8);
        assertThat(byIds.get(0).ratingCount()).isEqualTo(27);

        Page<ListingResponse> searched = ratedService.searchPublicListings(
                null, null, null, null, null, PageRequest.of(0, 12));
        assertThat(searched.getContent().get(0).ratingAvg()).isEqualTo(4.8);
        assertThat(searched.getContent().get(0).ratingCount()).isEqualTo(27);

        List<ListingResponse> providerPublic = ratedService.getPublicListingsByProviderId(PROVIDER_ID);
        assertThat(providerPublic.get(0).ratingAvg()).isEqualTo(4.8);
        assertThat(providerPublic.get(0).ratingCount()).isEqualTo(27);

        ListingResponse moderationDetail = ratedService.getListingForModeration("lst-rated");
        assertThat(moderationDetail.ratingAvg()).isEqualTo(4.8);
        assertThat(moderationDetail.ratingCount()).isEqualTo(27);

        Page<ListingSummaryResponse> moderationQueue = ratedService.getModerationQueue(
                ListingStatus.ACTIVE, PageRequest.of(0, 20));
        assertThat(moderationQueue.getContent().get(0).ratingAvg()).isEqualTo(4.8);
        assertThat(moderationQueue.getContent().get(0).ratingCount()).isEqualTo(27);

        ListingResponse paused = ratedService.updateListingStatus(
                PROVIDER_ID, "lst-rated", new UpdateListingStatusRequest(ListingStatus.PAUSED, null));
        assertThat(paused.ratingAvg()).isEqualTo(4.8);
        assertThat(paused.ratingCount()).isEqualTo(27);
    }

    @Test
    @DisplayName("WP08 PR #41: falls back to stored rating stats when port returns empty, and honors live 0.0/0 when reviews are cleared")
    void ratingLookupFallsBackGracefullyOnEmptyAndHonorsZeroLiveAggregate() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingRatingPort> ratingPortProvider = mock(ObjectProvider.class);
        ListingRatingPort ratingPort = mock(ListingRatingPort.class);
        when(ratingPortProvider.getIfAvailable()).thenReturn(ratingPort);

        ListingServiceImpl ratedService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                ratingPortProvider
        );

        ServiceListing listing = persistedListing("lst-fallback", ListingStatus.ACTIVE);
        listing.setRatingAvg(4.3);
        listing.setRatingCount(12);
        stubActiveCategoryHierarchy();
        when(listingRepository.findById("lst-fallback")).thenReturn(Optional.of(listing));

        when(ratingPort.findListingRating("lst-fallback")).thenReturn(Optional.empty());
        ListingResponse fallbackResponse = ratedService.getListingForViewer("lst-fallback", null, null);
        assertThat(fallbackResponse.ratingAvg()).isEqualTo(4.3);
        assertThat(fallbackResponse.ratingCount()).isEqualTo(12);

        when(ratingPort.findListingRating("lst-fallback"))
                .thenReturn(Optional.of(new ListingRatingSnapshot(0.0, 0)));
        ListingResponse clearedLiveResponse = ratedService.getListingForViewer("lst-fallback", null, null);
        assertThat(clearedLiveResponse.ratingAvg()).isEqualTo(0.0);
        assertThat(clearedLiveResponse.ratingCount()).isZero();
    }

    @Test
    @DisplayName("Option A cloud cleanup: destroys removed Cloudinary URLs on save (preserving shared URLs) and blocks deleting in-use media")
    void cloudMediaCleanupOnUpdateAndUnusedMediaDeletion() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingMediaUploadService> mediaProvider = mock(ObjectProvider.class);
        ListingMediaUploadService mediaService = mock(ListingMediaUploadService.class);
        when(mediaProvider.getIfAvailable()).thenReturn(mediaService);

        ListingServiceImpl mediaAwareService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider
        );

        String keptUrl = "https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/provider-1/kept.jpg";
        String removedUniqueUrl = "https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/provider-1/removed.jpg";
        String sharedAcrossListingUrl = "https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/provider-1/shared.jpg";

        ServiceListing existing = persistedListing("lst-edit", ListingStatus.ACTIVE);
        existing.setImages(List.of(keptUrl, removedUniqueUrl, sharedAcrossListingUrl));
        existing.setCoverImageUrl(keptUrl);

        ServiceListing otherListing = persistedListing("lst-other", ListingStatus.ACTIVE);
        otherListing.setImages(List.of(sharedAcrossListingUrl));
        otherListing.setCoverImageUrl(sharedAcrossListingUrl);

        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.findById("lst-edit")).thenReturn(Optional.of(existing));
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID))
                .thenReturn(List.of(existing, otherListing));

        UpdateListingRequest updateReq = new UpdateListingRequest(
                SUB_CAT_ID,
                "Updated Electrical Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("4000.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(keptUrl),
                keptUrl,
                List.of(),
                false
        );

        mediaAwareService.updateListing(PROVIDER_ID, "lst-edit", updateReq);

        verify(mediaService).deletePortfolioImageByUrlBestEffort(PROVIDER_ID, removedUniqueUrl);
        verify(mediaService, never()).deletePortfolioImageByUrlBestEffort(PROVIDER_ID, keptUrl);
        verify(mediaService, never()).deletePortfolioImageByUrlBestEffort(PROVIDER_ID, sharedAcrossListingUrl);

        assertThatThrownBy(() -> mediaAwareService.deleteUnusedListingMedia(
                PROVIDER_ID, "localserve/service-listings/provider-1/kept"))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MEDIA_IN_USE"));

        mediaAwareService.deleteUnusedListingMedia(
                PROVIDER_ID, "localserve/service-listings/provider-1/unsaved-temp");
        verify(mediaService).deletePortfolioImageByPublicId(
                PROVIDER_ID, "localserve/service-listings/provider-1/unsaved-temp");
    }

    @Test
    @DisplayName("CR-1: filters categoryInactive across all provider listings and sorts by basePrice and live WP08 ratingAvg")
    void filtersCategoryInactiveAndSortsAcrossFullProviderSet() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingRatingPort> ratingPortProvider = mock(ObjectProvider.class);
        ListingRatingPort ratingPort = mock(ListingRatingPort.class);
        when(ratingPortProvider.getIfAvailable()).thenReturn(ratingPort);

        ListingServiceImpl ratedService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                ratingPortProvider
        );

        ServiceListing lowRatedExpensive = persistedListing("lst-1", ListingStatus.ACTIVE);
        lowRatedExpensive.setCategoryId(SUB_CAT_ID);
        lowRatedExpensive.setBasePrice(new BigDecimal("5000.00"));
        lowRatedExpensive.setRatingAvg(0.0);

        ServiceListing highRatedCheap = persistedListing("lst-2", ListingStatus.ACTIVE);
        highRatedCheap.setCategoryId(SUB_CAT_ID);
        highRatedCheap.setBasePrice(new BigDecimal("1800.00"));
        highRatedCheap.setRatingAvg(0.0);

        ServiceListing inactiveCategoryListing = persistedListing("lst-3", ListingStatus.ACTIVE);
        inactiveCategoryListing.setCategoryId("cat-inactive");
        inactiveCategoryListing.setBasePrice(new BigDecimal("3200.00"));
        inactiveCategoryListing.setRatingAvg(0.0);

        stubActiveCategoryHierarchy();
        when(categoryLookupPort.findById("cat-inactive"))
                .thenReturn(Optional.of(new CategorySnapshot("cat-inactive", "Retired Trade", null, false, new BigDecimal("0.10"))));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID))
                .thenReturn(List.of(lowRatedExpensive, highRatedCheap, inactiveCategoryListing));
        when(ratingPort.findListingRating("lst-1")).thenReturn(Optional.of(new ListingRatingSnapshot(3.5, 4)));
        when(ratingPort.findListingRating("lst-2")).thenReturn(Optional.of(new ListingRatingSnapshot(4.9, 22)));
        when(ratingPort.findListingRating("lst-3")).thenReturn(Optional.of(new ListingRatingSnapshot(4.2, 8)));

        // categoryInactive=true finds lst-3 even when page size is 1 (would have been missed by page-0 client filtering)
        Page<ListingSummaryResponse> inactivePage = ratedService.getMyListings(
                PROVIDER_ID, null, null, true, PageRequest.of(0, 1));
        assertThat(inactivePage.getTotalElements()).isEqualTo(1);
        assertThat(inactivePage.getContent()).extracting(ListingSummaryResponse::id).containsExactly("lst-3");
        assertThat(inactivePage.getContent().get(0).categoryActive()).isFalse();

        // basePrice ASC sorts across the full provider set
        Page<ListingSummaryResponse> byPriceAsc = ratedService.getMyListings(
                PROVIDER_ID,
                null,
                null,
                null,
                PageRequest.of(0, 3, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.ASC, "basePrice"))
        );
        assertThat(byPriceAsc.getContent()).extracting(ListingSummaryResponse::id)
                .containsExactly("lst-2", "lst-3", "lst-1");

        // ratingAvg DESC sorts using live WP08 ReviewRatingFacade scores even though stored ServiceListing.ratingAvg is 0.0
        Page<ListingSummaryResponse> byLiveRating = ratedService.getMyListings(
                PROVIDER_ID,
                null,
                null,
                null,
                PageRequest.of(0, 3, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.DESC, "ratingAvg"))
        );
        assertThat(byLiveRating.getContent()).extracting(ListingSummaryResponse::id)
                .containsExactly("lst-2", "lst-3", "lst-1");
        assertThat(byLiveRating.getContent().get(0).ratingAvg()).isEqualTo(4.9);
    }

    @Test
    @DisplayName("CR-3: uploadListingMedia enforces active provider eligibility, rate limit, and delegates to storage service")
    void uploadListingMediaEnforcesEligibilityAndRateLimit() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingMediaUploadService> mediaProvider = mock(ObjectProvider.class);
        ListingMediaUploadService mediaService = mock(ListingMediaUploadService.class);
        when(mediaProvider.getIfAvailable()).thenReturn(mediaService);

        ListingServiceImpl mediaAwareService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider
        );

        org.springframework.mock.web.MockMultipartFile photo = new org.springframework.mock.web.MockMultipartFile(
                "file", "work.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0});
        com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse expected =
                new com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse(
                        "localserve/service-listings/provider-1/img-1",
                        "https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/provider-1/img-1.jpg",
                        "work.jpg",
                        "image/jpeg",
                        4L
                );
        when(mediaService.uploadPortfolioImage(PROVIDER_ID, photo)).thenReturn(expected);

        com.gamagerecruiters.marketplace.modules.listing.dto.ListingMediaUploadResponse actual =
                mediaAwareService.uploadListingMedia(PROVIDER_ID, photo);
        assertThat(actual).isEqualTo(expected);
        verify(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, false);
        verify(mediaService).uploadPortfolioImage(PROVIDER_ID, photo);
    }

    @Test
    @DisplayName("SR-03: blocks percent-encoded MEDIA_IN_USE bypass, preserves query/case variants on update, and enforces delete eligibility")
    void mediaDeleteAndCleanupUseCanonicalKeysAndEnforceEligibility() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingMediaUploadService> mediaProvider = mock(ObjectProvider.class);
        ListingMediaUploadService mediaService = mock(ListingMediaUploadService.class);
        when(mediaProvider.getIfAvailable()).thenReturn(mediaService);

        ListingServiceImpl mediaAwareService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider
        );

        String encodedUrl = "https://res.cloudinary.com/demo/image/upload/v1/localserve/service-listings/provider-1/img%2D1.jpg";
        String queryVariantUrl = "https://res.cloudinary.com/demo/image/upload/v2/localserve/service-listings/provider-1/img-1.JPG?v=9";

        ServiceListing existing = persistedListing("lst-canonical", ListingStatus.ACTIVE);
        existing.setImages(List.of(encodedUrl));
        existing.setCoverImageUrl(encodedUrl);
        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.findById("lst-canonical")).thenReturn(Optional.of(existing));
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID)).thenReturn(List.of(existing));

        // 1. Percent-encoded URL must still trigger 409 MEDIA_IN_USE for decoded publicId
        assertThatThrownBy(() -> mediaAwareService.deleteUnusedListingMedia(
                PROVIDER_ID, "localserve/service-listings/provider-1/img-1"))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MEDIA_IN_USE"));
        verify(providerEligibilityChecker).assertEligibleToManageListing(PROVIDER_ID, false);

        // 2. Updating URL to a query/case variant of the same asset must NOT destroy the Cloudinary asset
        UpdateListingRequest updateReq = new UpdateListingRequest(
                SUB_CAT_ID,
                "Updated Electrical Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("4000.00"),
                90,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(queryVariantUrl),
                queryVariantUrl,
                List.of(),
                false
        );
        mediaAwareService.updateListing(PROVIDER_ID, "lst-canonical", updateReq);
        verify(mediaService, never()).deletePortfolioImageByUrlBestEffort(any(), any());
    }

    @Test
    @DisplayName("SR-04/SR-05/SR-06: rejects sub-cent prices & trimmed 1-char add-ons, bounds Pageable & avoids N+1 ratings, maps @Version conflict to 409")
    void enforcesMonetaryScaleBoundsPageableAvoidsNPlusOneRatingsAndMapsOptimisticLock() {
        @SuppressWarnings("unchecked")
        ObjectProvider<ListingRatingPort> ratingPortProvider = mock(ObjectProvider.class);
        ListingRatingPort ratingPort = mock(ListingRatingPort.class);
        when(ratingPortProvider.getIfAvailable()).thenReturn(ratingPort);

        ListingServiceImpl hardenedService = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                ratingPortProvider
        );

        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);

        // 1. Sub-cent basePrice rejected (WP07 checkout safety)
        CreateListingRequest subCentReq = new CreateListingRequest(
                SUB_CAT_ID,
                "Certified Electrical Panel Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("1500.125"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/work.jpg"),
                "https://cdn.example.com/work.jpg",
                List.of(),
                false
        );
        assertThatThrownBy(() -> hardenedService.createListing(PROVIDER_ID, subCentReq))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("VALIDATION_FAILED"));

        // 2. Whitespace-padded 1-char add-on title rejected
        CreateListingRequest shortAddOnReq = new CreateListingRequest(
                SUB_CAT_ID,
                "Certified Electrical Panel Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("1500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of("https://cdn.example.com/work.jpg"),
                "https://cdn.example.com/work.jpg",
                List.of(new AddOnItemRequest("ao-1", " A ", null, new BigDecimal("500.00"), 15, true)),
                false
        );
        assertThatThrownBy(() -> hardenedService.createListing(PROVIDER_ID, shortAddOnReq))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("VALIDATION_FAILED"));

        // 3. SR-05: basePrice sort only resolves WP08 ratings for the sliced page (1 item, not all 3) and handles Pageable.unpaged() + size>100
        ServiceListing l1 = persistedListing("lst-a", ListingStatus.ACTIVE);
        l1.setBasePrice(new BigDecimal("5000.00"));
        ServiceListing l2 = persistedListing("lst-b", ListingStatus.ACTIVE);
        l2.setBasePrice(new BigDecimal("1500.00"));
        ServiceListing l3 = persistedListing("lst-c", ListingStatus.ACTIVE);
        l3.setBasePrice(new BigDecimal("3000.00"));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID)).thenReturn(List.of(l1, l2, l3));
        when(ratingPort.findListingRating("lst-b")).thenReturn(Optional.of(new ListingRatingSnapshot(4.7, 11)));

        Page<ListingSummaryResponse> singleCheapest = hardenedService.getMyListings(
                PROVIDER_ID,
                null,
                null,
                null,
                PageRequest.of(0, 1, org.springframework.data.domain.Sort.by(org.springframework.data.domain.Sort.Direction.ASC, "basePrice"))
        );
        assertThat(singleCheapest.getContent()).extracting(ListingSummaryResponse::id).containsExactly("lst-b");
        verify(ratingPort, times(1)).findListingRating("lst-b");
        verify(ratingPort, never()).findListingRating("lst-a");
        verify(ratingPort, never()).findListingRating("lst-c");

        Page<ListingSummaryResponse> clampedHugePage = hardenedService.getMyListings(
                PROVIDER_ID, null, null, false, PageRequest.of(0, 2000));
        assertThat(clampedHugePage.getSize()).isEqualTo(100);

        Page<ListingSummaryResponse> unpagedSafe = hardenedService.getMyListings(
                PROVIDER_ID, null, null, false, Pageable.unpaged());
        assertThat(unpagedSafe.getSize()).isEqualTo(20);

        // 4. SR-06: OptimisticLockingFailureException maps to 409 LISTING_CONCURRENT_MODIFICATION, and 404 uses uniform message
        when(listingRepository.findById("lst-a")).thenReturn(Optional.of(l1));
        when(listingRepository.save(any(ServiceListing.class)))
                .thenThrow(new org.springframework.dao.OptimisticLockingFailureException("stale version"));
        assertThatThrownBy(() -> hardenedService.updateListingStatus(
                PROVIDER_ID, "lst-a", new UpdateListingStatusRequest(ListingStatus.PAUSED, null)))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("LISTING_CONCURRENT_MODIFICATION"));

        when(listingRepository.findById("missing-id")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> hardenedService.getListingForViewer("missing-id", null, null))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessage("Listing not found");
    }

    @Test
    @DisplayName("F1: blocks cross-provider managed Cloudinary references on create/update while preserving external HTTPS URLs and guarding deletion/cleanup across all providers")
    void crossProviderManagedMediaOwnershipAndGlobalReferenceProtection() throws Exception {
        com.cloudinary.Uploader uploader = mock(com.cloudinary.Uploader.class);
        com.cloudinary.Cloudinary cloudinary = org.mockito.Mockito.spy(new com.cloudinary.Cloudinary(Map.of(
                "cloud_name", "demo-cloud",
                "api_key", "demo-key",
                "api_secret", "demo-secret",
                "secure", "true"
        )));
        org.mockito.Mockito.lenient().when(cloudinary.uploader()).thenReturn(uploader);
        CloudinaryListingMediaStorageService realMediaService = new CloudinaryListingMediaStorageService(cloudinary);

        @SuppressWarnings("unchecked")
        ObjectProvider<ListingMediaUploadService> mediaProvider = mock(ObjectProvider.class);
        when(mediaProvider.getIfAvailable()).thenReturn(realMediaService);

        ListingServiceImpl service = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider,
                new ListingMediaLifecycleCoordinator()
        );

        String provider1AssetPid = "localserve/service-listings/provider-1/asset-1";
        String provider1AssetUrl = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + provider1AssetPid + ".jpg";
        String provider1TransformedUrl = "https://res.cloudinary.com/demo-cloud/image/upload/c_fill,w_600/v2/" + provider1AssetPid + ".jpg";
        String externalUrl = "https://cdn.example.com/legit-external-photo.jpg";

        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));

        // 1. Provider 2 cannot create or update a listing referencing Provider 1's managed Cloudinary asset
        CreateListingRequest crossProviderCreate = new CreateListingRequest(
                SUB_CAT_ID,
                "Certified Electrical Panel Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(provider1AssetUrl),
                provider1AssetUrl,
                List.of(),
                false
        );
        assertThatThrownBy(() -> service.createListing("provider-2", crossProviderCreate))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                });

        ServiceListing provider2Listing = persistedListing("lst-p2", ListingStatus.ACTIVE);
        provider2Listing.setProviderId("provider-2");
        when(listingRepository.findById("lst-p2")).thenReturn(Optional.of(provider2Listing));

        UpdateListingRequest crossProviderUpdate = new UpdateListingRequest(
                SUB_CAT_ID,
                "Certified Electrical Panel Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(provider1TransformedUrl),
                provider1TransformedUrl,
                List.of(),
                false
        );
        assertThatThrownBy(() -> service.updateListing("provider-2", "lst-p2", crossProviderUpdate))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                });

        // 2. Legitimate external HTTPS images remain accepted on createListing
        CreateListingRequest externalCreate = new CreateListingRequest(
                SUB_CAT_ID,
                "Certified Electrical Panel Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(externalUrl),
                externalUrl,
                List.of(),
                false
        );
        ListingResponse externalCreated = service.createListing("provider-2", externalCreate);
        assertThat(externalCreated.images()).containsExactly(externalUrl);

        // 3. Even if another provider's legacy listing in DB still references Provider 1's managed asset,
        //    both explicit deletion (409 MEDIA_IN_USE) AND automatic cleanup on update MUST NOT destroy it.
        ServiceListing legacyForeignListing = persistedListing("lst-foreign-ref", ListingStatus.ACTIVE);
        legacyForeignListing.setProviderId("provider-2");
        legacyForeignListing.setImages(List.of(provider1AssetUrl));
        legacyForeignListing.setCoverImageUrl(provider1AssetUrl);

        ServiceListing provider1Listing = persistedListing("lst-p1", ListingStatus.ACTIVE);
        provider1Listing.setProviderId(PROVIDER_ID);
        provider1Listing.setImages(List.of(provider1AssetUrl));
        provider1Listing.setCoverImageUrl(provider1AssetUrl);

        when(listingRepository.findById("lst-p1")).thenReturn(Optional.of(provider1Listing));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID)).thenReturn(List.of());
        when(listingRepository.findOtherProviderListingsWithMediaMatching(eq(PROVIDER_ID), any()))
                .thenReturn(List.of(legacyForeignListing));

        // Explicit deletion by Provider 1 is blocked with 409 MEDIA_IN_USE
        assertThatThrownBy(() -> service.deleteUnusedListingMedia(PROVIDER_ID, provider1AssetPid))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MEDIA_IN_USE"));

        // Explicit deletion attempt by Provider 2 on Provider 1's asset fails with 403 (not 409 existence leak)
        assertThatThrownBy(() -> service.deleteUnusedListingMedia("provider-2", provider1AssetPid))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                });

        // Automatic cleanup when Provider 1 removes the image from their listing skips destroying the shared asset
        UpdateListingRequest p1RemoveAsset = new UpdateListingRequest(
                SUB_CAT_ID,
                "Certified Electrical Panel Repair",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(externalUrl),
                externalUrl,
                List.of(),
                false
        );
        service.updateListing(PROVIDER_ID, "lst-p1", p1RemoveAsset);
        verify(uploader, never()).destroy(eq(provider1AssetPid), any());
    }

    @Test
    @DisplayName("F2: concurrent media attachment and explicit/automatic deletion never leaves a persisted broken media reference")
    void concurrentAttachmentAndDeletionNeverProducesBrokenMediaReference() throws Exception {
        java.util.List<ServiceListing> persistedStore = new java.util.concurrent.CopyOnWriteArrayList<>();
        java.util.Set<String> destroyedPublicIds = java.util.concurrent.ConcurrentHashMap.newKeySet();

        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> destroyEnteredLatch =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> destroyReleaseLatch =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> saveEnteredLatch =
                new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<java.util.concurrent.CountDownLatch> saveReleaseLatch =
                new java.util.concurrent.atomic.AtomicReference<>();

        com.cloudinary.Uploader uploader = mock(com.cloudinary.Uploader.class);
        when(uploader.destroy(any(String.class), any())).thenAnswer(inv -> {
            String pid = inv.getArgument(0);
            java.util.concurrent.CountDownLatch entered = destroyEnteredLatch.get();
            if (entered != null) {
                entered.countDown();
            }
            java.util.concurrent.CountDownLatch release = destroyReleaseLatch.get();
            if (release != null) {
                release.await(3, java.util.concurrent.TimeUnit.SECONDS);
            }
            destroyedPublicIds.add(pid.toLowerCase(java.util.Locale.ROOT));
            return Map.of("result", "ok");
        });

        com.cloudinary.Cloudinary cloudinary = org.mockito.Mockito.spy(new com.cloudinary.Cloudinary(Map.of(
                "cloud_name", "demo-cloud",
                "api_key", "demo-key",
                "api_secret", "demo-secret",
                "secure", "true"
        )));
        org.mockito.Mockito.lenient().when(cloudinary.uploader()).thenReturn(uploader);
        CloudinaryListingMediaStorageService realMediaService = new CloudinaryListingMediaStorageService(cloudinary);

        @SuppressWarnings("unchecked")
        ObjectProvider<ListingMediaUploadService> mediaProvider = mock(ObjectProvider.class);
        when(mediaProvider.getIfAvailable()).thenReturn(realMediaService);

        ListingRepository concurrentRepo = mock(ListingRepository.class);
        when(concurrentRepo.save(any(ServiceListing.class))).thenAnswer(inv -> {
            ServiceListing toSave = inv.getArgument(0);
            java.util.concurrent.CountDownLatch entered = saveEnteredLatch.get();
            if (entered != null) {
                entered.countDown();
            }
            java.util.concurrent.CountDownLatch release = saveReleaseLatch.get();
            if (release != null) {
                release.await(3, java.util.concurrent.TimeUnit.SECONDS);
            }
            if (toSave.getId() == null) {
                toSave.setId("lst-" + java.util.UUID.randomUUID());
            }
            persistedStore.removeIf(item -> toSave.getId().equals(item.getId()));
            persistedStore.add(toSave);
            return toSave;
        });
        when(concurrentRepo.findById(any(String.class))).thenAnswer(inv -> {
            String id = inv.getArgument(0);
            return persistedStore.stream().filter(item -> id.equals(item.getId())).findFirst();
        });
        when(concurrentRepo.findByProviderIdOrderByUpdatedAtDesc(any(String.class))).thenAnswer(inv -> {
            String provider = inv.getArgument(0);
            return persistedStore.stream().filter(item -> provider.equals(item.getProviderId())).toList();
        });
        when(concurrentRepo.findOtherProviderListingsWithMediaMatching(any(String.class), any(String.class)))
                .thenAnswer(inv -> {
                    String provider = inv.getArgument(0);
                    return persistedStore.stream().filter(item -> !provider.equals(item.getProviderId())).toList();
                });

        ListingServiceImpl concurrentService = new ListingServiceImpl(
                concurrentRepo,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider,
                new ListingMediaLifecycleCoordinator()
        );

        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);

        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            // Scenario A: Explicit delete enters first; concurrent create tries to attach the same asset -> create MUST fail with 409 MEDIA_DELETED
            String pidA = "localserve/service-listings/provider-1/race-delete-first";
            String urlA = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + pidA + ".jpg";
            java.util.concurrent.CountDownLatch dEnteredA = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch dReleaseA = new java.util.concurrent.CountDownLatch(1);
            destroyEnteredLatch.set(dEnteredA);
            destroyReleaseLatch.set(dReleaseA);

            java.util.concurrent.Future<?> deleteFutureA = executor.submit(
                    () -> concurrentService.deleteUnusedListingMedia(PROVIDER_ID, pidA));
            assertThat(dEnteredA.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

            CreateListingRequest createReqA = new CreateListingRequest(
                    SUB_CAT_ID,
                    "Concurrent Attachment Race Test Listing",
                    "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                    PricingModel.FIXED,
                    new BigDecimal("3500.00"),
                    60,
                    ExecutionModel.ON_SITE,
                    "Colombo",
                    "Dehiwala",
                    new GeoPointDto(79.8612, 6.9271),
                    15,
                    List.of("Dehiwala"),
                    List.of(urlA),
                    urlA,
                    List.of(),
                    false
            );
            java.util.concurrent.Future<ListingResponse> createFutureA = executor.submit(
                    () -> concurrentService.createListing(PROVIDER_ID, createReqA));
            Thread.sleep(60);
            dReleaseA.countDown();

            deleteFutureA.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThatThrownBy(() -> createFutureA.get(5, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(ResourceConflictException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex.getCause()).getErrorCode()).isEqualTo("MEDIA_DELETED"));
            assertThat(destroyedPublicIds).contains(pidA);
            assertThat(persistedStore).noneMatch(item -> item.getImages().contains(urlA));

            // Scenario B: Create enters first; concurrent explicit delete tries to destroy the same asset -> delete MUST fail with 409 MEDIA_IN_USE
            destroyEnteredLatch.set(null);
            destroyReleaseLatch.set(null);
            String pidB = "localserve/service-listings/provider-1/race-create-first";
            String urlB = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + pidB + ".jpg";
            java.util.concurrent.CountDownLatch sEnteredB = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.CountDownLatch sReleaseB = new java.util.concurrent.CountDownLatch(1);
            saveEnteredLatch.set(sEnteredB);
            saveReleaseLatch.set(sReleaseB);

            CreateListingRequest createReqB = new CreateListingRequest(
                    SUB_CAT_ID,
                    "Concurrent Create First Race Test Listing",
                    "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                    PricingModel.FIXED,
                    new BigDecimal("3500.00"),
                    60,
                    ExecutionModel.ON_SITE,
                    "Colombo",
                    "Dehiwala",
                    new GeoPointDto(79.8612, 6.9271),
                    15,
                    List.of("Dehiwala"),
                    List.of(urlB),
                    urlB,
                    List.of(),
                    false
            );
            java.util.concurrent.Future<ListingResponse> createFutureB = executor.submit(
                    () -> concurrentService.createListing(PROVIDER_ID, createReqB));
            assertThat(sEnteredB.await(3, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

            java.util.concurrent.Future<?> deleteFutureB = executor.submit(
                    () -> concurrentService.deleteUnusedListingMedia(PROVIDER_ID, pidB));
            Thread.sleep(60);
            sReleaseB.countDown();

            ListingResponse createdB = createFutureB.get(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(createdB.images()).containsExactly(urlB);
            assertThatThrownBy(() -> deleteFutureB.get(5, java.util.concurrent.TimeUnit.SECONDS))
                    .isInstanceOf(java.util.concurrent.ExecutionException.class)
                    .hasCauseInstanceOf(ResourceConflictException.class)
                    .satisfies(ex -> assertThat(((ApiException) ex.getCause()).getErrorCode()).isEqualTo("MEDIA_IN_USE"));
            assertThat(destroyedPublicIds).doesNotContain(pidB);

            // Scenario C: Automatic removed-media cleanup on updateListing vs concurrent createListing attaching the same asset
            saveEnteredLatch.set(null);
            saveReleaseLatch.set(null);
            String pidC = "localserve/service-listings/provider-1/race-auto-cleanup";
            String urlC = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + pidC + ".jpg";
            String replacementUrl = "https://cdn.example.com/replacement.jpg";

            ServiceListing existingForUpdate = persistedListing("lst-update-c", ListingStatus.ACTIVE);
            existingForUpdate.setImages(List.of(urlC));
            existingForUpdate.setCoverImageUrl(urlC);
            persistedStore.add(existingForUpdate);

            java.util.concurrent.CountDownLatch startGate = new java.util.concurrent.CountDownLatch(1);
            UpdateListingRequest removeAssetUpdate = new UpdateListingRequest(
                    SUB_CAT_ID,
                    "Updated Listing Removing Managed Asset",
                    "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                    PricingModel.FIXED,
                    new BigDecimal("3500.00"),
                    60,
                    ExecutionModel.ON_SITE,
                    "Colombo",
                    "Dehiwala",
                    new GeoPointDto(79.8612, 6.9271),
                    15,
                    List.of("Dehiwala"),
                    List.of(replacementUrl),
                    replacementUrl,
                    List.of(),
                    false
            );
            CreateListingRequest attachSameAssetCreate = new CreateListingRequest(
                    SUB_CAT_ID,
                    "Second Listing Attaching Same Asset",
                    "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                    PricingModel.FIXED,
                    new BigDecimal("3500.00"),
                    60,
                    ExecutionModel.ON_SITE,
                    "Colombo",
                    "Dehiwala",
                    new GeoPointDto(79.8612, 6.9271),
                    15,
                    List.of("Dehiwala"),
                    List.of(urlC),
                    urlC,
                    List.of(),
                    false
            );

            java.util.concurrent.Future<ListingResponse> updateFutureC = executor.submit(() -> {
                startGate.await(3, java.util.concurrent.TimeUnit.SECONDS);
                return concurrentService.updateListing(PROVIDER_ID, "lst-update-c", removeAssetUpdate);
            });
            java.util.concurrent.Future<ListingResponse> createFutureC = executor.submit(() -> {
                startGate.await(3, java.util.concurrent.TimeUnit.SECONDS);
                return concurrentService.createListing(PROVIDER_ID, attachSameAssetCreate);
            });
            startGate.countDown();

            updateFutureC.get(5, java.util.concurrent.TimeUnit.SECONDS);
            boolean secondCreateSucceeded = false;
            try {
                createFutureC.get(5, java.util.concurrent.TimeUnit.SECONDS);
                secondCreateSucceeded = true;
            } catch (java.util.concurrent.ExecutionException ex) {
                assertThat(ex.getCause()).isInstanceOf(ResourceConflictException.class);
                assertThat(((ApiException) ex.getCause()).getErrorCode()).isEqualTo("MEDIA_DELETED");
            }

            // Universal F2 invariant: zero persisted listings may ever reference a destroyed asset
            for (ServiceListing persisted : persistedStore) {
                for (String img : persisted.getImages()) {
                    Optional<String> managedPid = realMediaService.extractManagedPublicIdFromUrl(img);
                    if (managedPid.isPresent()) {
                        assertThat(destroyedPublicIds)
                                .as("Persisted listing %s must not reference destroyed asset %s", persisted.getId(), managedPid.get())
                                .doesNotContain(managedPid.get().toLowerCase(java.util.Locale.ROOT));
                    }
                }
            }
            if (secondCreateSucceeded) {
                assertThat(destroyedPublicIds).doesNotContain(pidC);
            } else {
                assertThat(destroyedPublicIds).contains(pidC);
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    @DisplayName("F3: dashboard summary distinguishes lifecycle ACTIVE count from authoritative bookableCount when categories are inactive")
    void dashboardSummaryComputesAuthoritativeBookableCountExcludingInactiveCategories() {
        ServiceListing bookable1 = persistedListing("l-bookable-1", ListingStatus.ACTIVE);
        ServiceListing bookable2 = persistedListing("l-bookable-2", ListingStatus.ACTIVE);
        ServiceListing activeInactiveCat = persistedListing("l-active-inactive-cat", ListingStatus.ACTIVE);
        activeInactiveCat.setCategoryId("cat-inactive");
        ServiceListing activeInactiveParent = persistedListing("l-active-inactive-parent", ListingStatus.ACTIVE);
        activeInactiveParent.setCategoryId("cat-child-of-inactive");
        ServiceListing activeHiddenBySuspension = persistedListing("l-active-suspended", ListingStatus.ACTIVE);
        activeHiddenBySuspension.setHiddenByProviderSuspension(true);
        ServiceListing pausedActiveCat = persistedListing("l-paused", ListingStatus.PAUSED);

        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID)).thenReturn(List.of(
                bookable1, bookable2, activeInactiveCat, activeInactiveParent, activeHiddenBySuspension, pausedActiveCat
        ));
        stubActiveCategoryHierarchy();
        when(categoryLookupPort.findById("cat-inactive")).thenReturn(Optional.of(
                new CategorySnapshot("cat-inactive", "Retired Service", null, false, new BigDecimal("0.10"))));
        when(categoryLookupPort.findById("cat-child-of-inactive")).thenReturn(Optional.of(
                new CategorySnapshot("cat-child-of-inactive", "Sub Service", "cat-parent-off", true, new BigDecimal("0.10"))));
        when(categoryLookupPort.findById("cat-parent-off")).thenReturn(Optional.of(
                new CategorySnapshot("cat-parent-off", "Disabled Root", null, false, new BigDecimal("0.10"))));

        ProviderListingDashboardSummaryResponse summary = listingService.getMyListingsSummary(PROVIDER_ID);
        assertThat(summary.totalListings()).isEqualTo(6);
        assertThat(summary.activeCount()).isEqualTo(5);
        assertThat(summary.bookableCount()).isEqualTo(2);
        assertThat(summary.categoryInactiveCount()).isEqualTo(2);
        assertThat(summary.pausedCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("F2 persistent lifecycle: deleted and auto-cleaned managed assets remain blocked after coordinator recreation while active/external URLs succeed")
    void deletedManagedAssetsRemainBlockedAfterCoordinatorRecreation() throws Exception {
        java.util.concurrent.ConcurrentHashMap<String, com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset> assetStore =
                new java.util.concurrent.ConcurrentHashMap<>();
        com.gamagerecruiters.marketplace.modules.listing.repository.ListingMediaAssetRepository persistentAssetRepo =
                mock(com.gamagerecruiters.marketplace.modules.listing.repository.ListingMediaAssetRepository.class);
        when(persistentAssetRepo.save(any(com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset.class)))
                .thenAnswer(inv -> {
                    com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset asset = inv.getArgument(0);
                    assetStore.put(asset.getCanonicalPublicId(), asset);
                    return asset;
                });
        when(persistentAssetRepo.findById(any(String.class)))
                .thenAnswer(inv -> Optional.ofNullable(assetStore.get(inv.getArgument(0))));
        when(persistentAssetRepo.findAllById(any()))
                .thenAnswer(inv -> {
                    Iterable<String> ids = inv.getArgument(0);
                    java.util.List<com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset> found = new java.util.ArrayList<>();
                    for (String id : ids) {
                        com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAsset a = assetStore.get(id);
                        if (a != null) {
                            found.add(a);
                        }
                    }
                    return found;
                });

        com.cloudinary.Uploader uploader = mock(com.cloudinary.Uploader.class);
        when(uploader.destroy(any(String.class), any())).thenReturn(Map.of("result", "ok"));
        com.cloudinary.Cloudinary cloudinary = org.mockito.Mockito.spy(new com.cloudinary.Cloudinary(Map.of(
                "cloud_name", "demo-cloud",
                "api_key", "demo-key",
                "api_secret", "demo-secret",
                "secure", "true"
        )));
        org.mockito.Mockito.lenient().when(cloudinary.uploader()).thenReturn(uploader);
        CloudinaryListingMediaStorageService realMediaService = new CloudinaryListingMediaStorageService(cloudinary);

        @SuppressWarnings("unchecked")
        ObjectProvider<ListingMediaUploadService> mediaProvider = mock(ObjectProvider.class);
        when(mediaProvider.getIfAvailable()).thenReturn(realMediaService);

        // Instance 1 (before simulated restart): delete one asset explicitly and one via updateListing automatic cleanup
        ListingMediaLifecycleCoordinator coordinatorBeforeRestart = new ListingMediaLifecycleCoordinator(persistentAssetRepo);
        ListingServiceImpl serviceBeforeRestart = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider,
                coordinatorBeforeRestart
        );

        String explicitDeletedPid = "localserve/service-listings/provider-1/explicit-deleted";
        String explicitDeletedUrl = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + explicitDeletedPid + ".jpg";
        String autoCleanedPid = "localserve/service-listings/provider-1/auto-cleaned";
        String autoCleanedUrl = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + autoCleanedPid + ".jpg";
        String activeOwnPid = "localserve/service-listings/provider-1/still-active";
        String activeOwnUrl = "https://res.cloudinary.com/demo-cloud/image/upload/v1/" + activeOwnPid + ".jpg";
        String otherProviderUrl = "https://res.cloudinary.com/demo-cloud/image/upload/v1/localserve/service-listings/provider-2/foreign.jpg";
        String externalUrl = "https://cdn.example.com/external-legit.jpg";

        coordinatorBeforeRestart.recordUploaded(PROVIDER_ID, explicitDeletedPid);
        coordinatorBeforeRestart.recordUploaded(PROVIDER_ID, autoCleanedPid);
        coordinatorBeforeRestart.recordUploaded(PROVIDER_ID, activeOwnPid);

        stubActiveCategoryHierarchy();
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(listingRepository.save(any(ServiceListing.class))).thenAnswer(inv -> inv.getArgument(0));
        when(listingRepository.findByProviderIdOrderByUpdatedAtDesc(PROVIDER_ID)).thenReturn(List.of());
        when(listingRepository.findOtherProviderListingsWithMediaMatching(eq(PROVIDER_ID), any())).thenReturn(List.of());

        // 1. Explicit deletion persists DELETED into ListingMediaAssetRepository
        serviceBeforeRestart.deleteUnusedListingMedia(PROVIDER_ID, explicitDeletedPid);
        assertThat(assetStore.get(explicitDeletedPid).getStatus())
                .isEqualTo(com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAssetStatus.DELETED);

        // 2. Automatic removed-media cleanup persists DELETED into ListingMediaAssetRepository
        ServiceListing existingListing = persistedListing("lst-clean-1", ListingStatus.ACTIVE);
        existingListing.setImages(List.of(autoCleanedUrl));
        existingListing.setCoverImageUrl(autoCleanedUrl);
        when(listingRepository.findById("lst-clean-1")).thenReturn(Optional.of(existingListing));

        UpdateListingRequest removeImgUpdate = new UpdateListingRequest(
                SUB_CAT_ID,
                "Updated Listing Replacing Image",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(activeOwnUrl),
                activeOwnUrl,
                List.of(),
                false
        );
        serviceBeforeRestart.updateListing(PROVIDER_ID, "lst-clean-1", removeImgUpdate);
        assertThat(assetStore.get(autoCleanedPid).getStatus())
                .isEqualTo(com.gamagerecruiters.marketplace.modules.listing.domain.ListingMediaAssetStatus.DELETED);

        // 3. Simulate full application restart: brand-new coordinator & service instances (zero shared in-memory state!)
        ListingMediaLifecycleCoordinator coordinatorAfterRestart = new ListingMediaLifecycleCoordinator(persistentAssetRepo);
        ListingServiceImpl serviceAfterRestart = new ListingServiceImpl(
                listingRepository,
                new ListingMapper(),
                new ListingMediaValidator(),
                new ListingContentScreeningService(),
                providerEligibilityChecker,
                new SriLankaDistrictGeoService(districtCatalog),
                categoryLookupPortProvider,
                rateLimitServiceProvider,
                mongoTemplate,
                null,
                mediaProvider,
                coordinatorAfterRestart
        );

        // Explicitly deleted asset MUST remain rejected on createListing & updateListing after restart
        CreateListingRequest attachExplicitDeleted = new CreateListingRequest(
                SUB_CAT_ID,
                "Reattach Deleted Asset Test Listing",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(explicitDeletedUrl),
                explicitDeletedUrl,
                List.of(),
                false
        );
        assertThatThrownBy(() -> serviceAfterRestart.createListing(PROVIDER_ID, attachExplicitDeleted))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MEDIA_DELETED"));

        UpdateListingRequest updateWithExplicitDeleted = new UpdateListingRequest(
                SUB_CAT_ID,
                "Update With Deleted Asset Test",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(explicitDeletedUrl),
                explicitDeletedUrl,
                List.of(),
                false
        );
        assertThatThrownBy(() -> serviceAfterRestart.updateListing(PROVIDER_ID, "lst-clean-1", updateWithExplicitDeleted))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MEDIA_DELETED"));

        // Auto-cleaned asset MUST also remain rejected after restart
        CreateListingRequest attachAutoCleaned = new CreateListingRequest(
                SUB_CAT_ID,
                "Reattach Auto Cleaned Asset Test",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(autoCleanedUrl),
                autoCleanedUrl,
                List.of(),
                false
        );
        assertThatThrownBy(() -> serviceAfterRestart.createListing(PROVIDER_ID, attachAutoCleaned))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("MEDIA_DELETED"));

        // Active own asset + external HTTPS URL remain allowed; cross-provider managed asset remains blocked (403)
        CreateListingRequest attachActiveAndExternal = new CreateListingRequest(
                SUB_CAT_ID,
                "Valid Active And External Asset Listing",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(activeOwnUrl, externalUrl),
                activeOwnUrl,
                List.of(),
                false
        );
        ListingResponse validCreated = serviceAfterRestart.createListing(PROVIDER_ID, attachActiveAndExternal);
        assertThat(validCreated.images()).containsExactly(activeOwnUrl, externalUrl);

        CreateListingRequest attachForeign = new CreateListingRequest(
                SUB_CAT_ID,
                "Cross Provider Managed Asset Blocked Test",
                "Complete home breaker panel fault diagnosis, earthing test, and certified wiring maintenance.",
                PricingModel.FIXED,
                new BigDecimal("3500.00"),
                60,
                ExecutionModel.ON_SITE,
                "Colombo",
                "Dehiwala",
                new GeoPointDto(79.8612, 6.9271),
                15,
                List.of("Dehiwala"),
                List.of(otherProviderUrl),
                otherProviderUrl,
                List.of(),
                false
        );
        assertThatThrownBy(() -> serviceAfterRestart.createListing(PROVIDER_ID, attachForeign))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException apiEx = (ApiException) ex;
                    assertThat(apiEx.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(apiEx.getErrorCode()).isEqualTo("MEDIA_OWNERSHIP_DENIED");
                });
    }
}
