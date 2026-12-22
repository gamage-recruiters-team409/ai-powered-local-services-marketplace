package com.gamagerecruiters.marketplace.modules.admin.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;

import com.gamagerecruiters.marketplace.modules.admin.dto.AdminProviderAnalyticsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingUserStats;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.FulfillmentRates;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.MonthlyCompletion;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.ProviderCompletion;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
import com.gamagerecruiters.marketplace.modules.catalog.dto.CategoryTreeResponse;
import com.gamagerecruiters.marketplace.modules.catalog.service.CategoryService;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.port.UserDirectoryPort;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.review.dto.RatingAggregate;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

class AdminProviderAnalyticsServiceTest {

    private MongoTemplate mongoTemplate;
    private ProviderVerificationFacade verificationFacade;
    private ReviewRatingFacade ratingFacade;
    private BookingStatsFacade bookingStatsFacade;
    private UserDirectoryPort userDirectory;
    private CategoryService categoryService;
    private Clock fixedClock;
    private AdminProviderAnalyticsService service;

    private static final Instant NOW = Instant.parse("2026-11-30T10:00:00Z");
    private static final ZoneId COLOMBO_ZONE = ZoneId.of("Asia/Colombo");

    @BeforeEach
    void setUp() {
        mongoTemplate = mock(MongoTemplate.class);
        verificationFacade = mock(ProviderVerificationFacade.class);
        ratingFacade = mock(ReviewRatingFacade.class);
        bookingStatsFacade = mock(BookingStatsFacade.class);
        userDirectory = mock(UserDirectoryPort.class);
        categoryService = mock(CategoryService.class);
        fixedClock = Clock.fixed(NOW, COLOMBO_ZONE);

        service = new AdminProviderAnalyticsService(
                mongoTemplate,
                Optional.of(verificationFacade),
                Optional.of(ratingFacade),
                Optional.of(bookingStatsFacade),
                Optional.of(userDirectory),
                Optional.of(categoryService),
                fixedClock
        );
    }

    @Test
    @DisplayName("Wires WP05, WP08, WP03, WP02 facades and real dispute data for providers")
    void providerAnalyticsResponseStructure() {
        ProviderProfile profile = new ProviderProfile();
        profile.setUserId("prov-123");
        profile.setDisplayName("CoolAir Experts");
        profile.setCategoryIds(List.of("cat-hvac"));

        when(mongoTemplate.count(any(Query.class), eq(ProviderProfile.class))).thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), eq(ProviderProfile.class))).thenReturn(List.of(profile));

        when(categoryService.getAllCategoriesForAdmin()).thenReturn(List.of(
                new CategoryTreeResponse("cat-hvac", "HVAC", "hvac", "desc", "icon",
                        java.math.BigDecimal.TEN, true, List.of())));
        when(verificationFacade.countApprovedProviders()).thenReturn(4L);
        when(verificationFacade.isApprovedProvider("prov-123")).thenReturn(true);
        when(ratingFacade.getMarketplaceAverageRating()).thenReturn(new RatingAggregate("MARKETPLACE", 4.7, 250L));
        when(ratingFacade.getProviderRating("prov-123")).thenReturn(new RatingAggregate("prov-123", 4.9, 118L));

        when(bookingStatsFacade.getPlatformFulfillmentRates(any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(new FulfillmentRates(
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
                        20L, 17L, 1L, 1L, 0L, 0L, 0L, 1L, 0L, 89.5));
        when(bookingStatsFacade.getTopProvidersByCompletedBookings(eq(5), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(List.of(new ProviderCompletion("prov-123", 17L, 1L, 0L, 94.4)));
        when(bookingStatsFacade.getSixMonthCompletionHistory())
                .thenReturn(List.of(
                        new MonthlyCompletion(YearMonth.of(2026, 6), 5L, 0L, 0L, 100.0),
                        new MonthlyCompletion(YearMonth.of(2026, 7), 8L, 1L, 0L, 88.9),
                        new MonthlyCompletion(YearMonth.of(2026, 8), 0L, 0L, 0L, null),
                        new MonthlyCompletion(YearMonth.of(2026, 9), 10L, 1L, 0L, 90.9),
                        new MonthlyCompletion(YearMonth.of(2026, 10), 12L, 0L, 1L, 92.3),
                        new MonthlyCompletion(YearMonth.of(2026, 11), 17L, 1L, 1L, 89.5)));
        when(bookingStatsFacade.getUserStats("prov-123"))
                .thenReturn(new BookingUserStats("prov-123", 20L, 17L, 1L, 1L, List.of(), List.of()));

        // Mock dispute counts for provider: total=2, open=1, resolved=1
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class)))
                .thenReturn(2L)  // total
                .thenReturn(1L)  // open
                .thenReturn(1L); // resolved

        AdminProviderAnalyticsResponse response = service.getAnalytics("30d", null, null, 0, 20);

        assertThat(response).isNotNull();

        // Marketplace aggregate cards are wired to WP02/WP08/WP05 facades
        assertThat(response.activeProviders().available()).isTrue();
        assertThat(response.activeProviders().value()).isEqualTo(4L);

        assertThat(response.averageRating().available()).isTrue();
        assertThat(response.averageRating().value()).isEqualTo(4.7);

        assertThat(response.completionRate().available()).isTrue();
        assertThat(response.completionRate().value()).isEqualTo("89.5%");

        assertThat(response.cancellationRate().available()).isTrue();
        assertThat(response.cancellationRate().value()).isEqualTo("5.0%");

        // Top providers and history sections
        assertThat(response.topProvidersByBookings().available()).isTrue();
        assertThat(response.topProvidersByBookings().items()).hasSize(1);
        assertThat(response.topProvidersByBookings().items().get(0).bookings()).isEqualTo(17L);

        assertThat(response.completionRateHistory().available()).isTrue();
        assertThat(response.completionRateHistory().points()).hasSize(6);
        assertThat(response.completionRateHistory().points().get(2).actualPct()).isNull();

        // Directory rows
        assertThat(response.providerDirectory().rows()).hasSize(1);
        var row = response.providerDirectory().rows().get(0);
        assertThat(row.providerId()).isEqualTo("prov-123");
        assertThat(row.name()).isEqualTo("CoolAir Experts");
        assertThat(row.category()).isEqualTo("HVAC");
        assertThat(row.verified()).isTrue();
        assertThat(row.rating().available()).isTrue();
        assertThat(row.rating().average()).isEqualTo(4.9);
        assertThat(row.rating().reviewCount()).isEqualTo(118);
        assertThat(row.bookings().available()).isTrue();
        assertThat(row.bookings().value()).isEqualTo(20L);
        assertThat(row.cancellationRate().available()).isTrue();
        assertThat(row.cancellationRate().value()).isEqualTo(5.0);

        // Real dispute counts
        assertThat(row.disputes().available()).isTrue();
        assertThat(row.disputes().total()).isEqualTo(2L);
        assertThat(row.disputes().underReview()).isEqualTo(1L);
        assertThat(row.disputes().resolved()).isEqualTo(1L);
    }

    @Test
    @DisplayName("Empty provider list renders cleanly without throwing")
    void emptyProvidersRendersCleanly() {
        when(mongoTemplate.count(any(Query.class), eq(ProviderProfile.class))).thenReturn(0L);
        when(mongoTemplate.find(any(Query.class), eq(ProviderProfile.class))).thenReturn(List.of());
        when(verificationFacade.countApprovedProviders()).thenReturn(0L);
        when(ratingFacade.getMarketplaceAverageRating()).thenReturn(new RatingAggregate("MARKETPLACE", 0.0, 0L));
        when(bookingStatsFacade.getPlatformFulfillmentRates(any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(new FulfillmentRates(
                        LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30),
                        0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, null));
        when(bookingStatsFacade.getTopProvidersByCompletedBookings(eq(5), any(LocalDate.class), any(LocalDate.class)))
                .thenReturn(List.of());
        when(bookingStatsFacade.getSixMonthCompletionHistory()).thenReturn(List.of());

        AdminProviderAnalyticsResponse response = service.getAnalytics("30d", null, null, 0, 20);
        assertThat(response.providerDirectory().rows()).isEmpty();
        assertThat(response.providerDirectory().totalElements()).isZero();
        assertThat(response.completionRate().value()).isNull();
        assertThat(response.topProvidersByBookings().items()).isEmpty();
    }

    @Test
    @DisplayName("CSV export escapes formula injection characters and prefixes BOM")
    void csvExportEscapesFormulas() {
        ProviderProfile profile = new ProviderProfile();
        profile.setUserId("prov-hack");
        profile.setDisplayName("=cmd|'/C calc'!A0");
        profile.setCategoryIds(List.of("@Dangerous"));

        when(mongoTemplate.count(any(Query.class), eq(ProviderProfile.class))).thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), eq(ProviderProfile.class))).thenReturn(List.of(profile));
        when(verificationFacade.isApprovedProvider(any())).thenReturn(false);
        when(ratingFacade.getProviderRating(any())).thenReturn(new RatingAggregate("prov-hack", 0.0, 0L));
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(0L);

        AdminProviderAnalyticsService.CsvExport export = service.exportDirectoryCsv("30d", null, null);

        assertThat(export).isNotNull();
        assertThat(export.rows()).isEqualTo(1);
        String csv = new String(export.bytes(), StandardCharsets.UTF_8);

        // Contains BOM
        assertThat(csv).startsWith("\uFEFF");
        // Formula injection in displayName is escaped with single quote
        assertThat(csv).contains("'=cmd|'/C calc'!A0");
        // Formula injection in category is escaped with single quote
        assertThat(csv).contains("'@Dangerous");
    }

    @Test
    @DisplayName("F6: Category filter with no matches returns empty directory, not unrelated providers from User fallback")
    void categoryFilterWithNoMatchesReturnsEmpty() {
        // No ProviderProfiles match the category filter
        when(mongoTemplate.count(any(Query.class), eq(ProviderProfile.class))).thenReturn(0L);
        when(mongoTemplate.find(any(Query.class), eq(ProviderProfile.class))).thenReturn(List.of());

        // The User collection has providers but the fallback should NOT be triggered with category filter
        AdminProviderAnalyticsResponse response = service.getAnalytics("30d", "Plumbing", null, 0, 20);

        assertThat(response.providerDirectory().rows()).isEmpty();
        assertThat(response.providerDirectory().totalElements()).isEqualTo(0L);
    }

    @Test
    @DisplayName("F6: Provider with no categoryIds gets null category, not fake 'General Services'")
    void providerWithNoCategoryIdsGetsNull() {
        ProviderProfile profile = new ProviderProfile();
        profile.setUserId("prov-no-cat");
        profile.setDisplayName("No Category Provider");
        profile.setCategoryIds(List.of()); // empty

        when(mongoTemplate.count(any(Query.class), eq(ProviderProfile.class))).thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), eq(ProviderProfile.class))).thenReturn(List.of(profile));
        when(verificationFacade.isApprovedProvider(any())).thenReturn(false);
        when(ratingFacade.getProviderRating(any())).thenReturn(new RatingAggregate("prov-no-cat", 0.0, 0L));
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class))).thenReturn(0L);

        AdminProviderAnalyticsResponse response = service.getAnalytics("30d", null, null, 0, 20);

        assertThat(response.providerDirectory().rows()).hasSize(1);
        // Category should be null, NOT "General Services"
        assertThat(response.providerDirectory().rows().get(0).category()).isNull();
    }
}
