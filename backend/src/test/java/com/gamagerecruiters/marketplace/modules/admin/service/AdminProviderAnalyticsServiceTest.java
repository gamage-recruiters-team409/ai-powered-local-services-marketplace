package com.gamagerecruiters.marketplace.modules.admin.service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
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
import com.gamagerecruiters.marketplace.modules.booking.service.BookingStatsFacade;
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
        fixedClock = Clock.fixed(NOW, COLOMBO_ZONE);

        service = new AdminProviderAnalyticsService(
                mongoTemplate,
                Optional.of(verificationFacade),
                Optional.of(ratingFacade),
                Optional.of(bookingStatsFacade),
                Optional.of(userDirectory),
                fixedClock
        );
    }

    @Test
    @DisplayName("Returns unavailable for whole-marketplace aggregates and real dispute data for providers")
    void providerAnalyticsResponseStructure() {
        ProviderProfile profile = new ProviderProfile();
        profile.setUserId("prov-123");
        profile.setDisplayName("CoolAir Experts");
        profile.setCategoryIds(List.of("HVAC"));

        when(mongoTemplate.count(any(Query.class), eq(ProviderProfile.class))).thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), eq(ProviderProfile.class))).thenReturn(List.of(profile));

        when(verificationFacade.isApprovedProvider("prov-123")).thenReturn(true);
        when(ratingFacade.getProviderRating("prov-123")).thenReturn(new RatingAggregate("prov-123", 4.9, 118L));

        // Mock dispute counts for provider: total=2, open=1, resolved=1
        when(mongoTemplate.count(any(Query.class), eq(Dispute.class)))
                .thenReturn(2L)  // total
                .thenReturn(1L)  // open
                .thenReturn(1L); // resolved

        AdminProviderAnalyticsResponse response = service.getAnalytics("30d", null, null, 0, 20);

        assertThat(response).isNotNull();

        // Marketplace aggregate cards are unavailable
        assertThat(response.activeProviders().available()).isFalse();
        assertThat(response.activeProviders().source()).isEqualTo("WP02 Provider Verification");

        assertThat(response.averageRating().available()).isFalse();
        assertThat(response.averageRating().source()).isEqualTo("WP08 Reviews");

        assertThat(response.completionRate().available()).isFalse();
        assertThat(response.completionRate().source()).isEqualTo("WP05 Booking System");

        assertThat(response.cancellationRate().available()).isFalse();
        assertThat(response.cancellationRate().source()).isEqualTo("WP05 Booking System");

        // Top providers and history sections
        assertThat(response.topProvidersByBookings().available()).isFalse();
        assertThat(response.completionRateHistory().available()).isFalse();

        // Directory rows
        assertThat(response.providerDirectory().rows()).hasSize(1);
        var row = response.providerDirectory().rows().get(0);
        assertThat(row.providerId()).isEqualTo("prov-123");
        assertThat(row.name()).isEqualTo("CoolAir Experts");
        assertThat(row.verified()).isTrue();
        assertThat(row.rating().available()).isTrue();
        assertThat(row.rating().average()).isEqualTo(4.9);
        assertThat(row.rating().reviewCount()).isEqualTo(118);
        assertThat(row.bookings().available()).isFalse();
        assertThat(row.cancellationRate().available()).isFalse();

        // Real dispute counts
        assertThat(row.disputes().available()).isTrue();
        assertThat(row.disputes().total()).isEqualTo(2L);
        assertThat(row.disputes().underReview()).isEqualTo(1L);
        assertThat(row.disputes().resolved()).isEqualTo(1L);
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
