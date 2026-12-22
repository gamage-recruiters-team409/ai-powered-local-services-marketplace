package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingListItem;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPageResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingListService.Viewer;

/**
 * My Bookings list order, filters and chip counts against a real MongoDB (Testcontainers).
 * Requires Docker; skip with -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class BookingListServiceMongoIntegrationTest {

    /** 2026-12-07 11:30 Asia/Colombo. */
    private static final Instant NOW = Instant.parse("2026-12-07T06:00:00Z");

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl();
        });
    }

    @BeforeAll
    static void startContainer() {
        if (!mongoDBContainer.isRunning()) {
            mongoDBContainer.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (mongoDBContainer.isRunning()) {
            mongoDBContainer.stop();
        }
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    private BookingListService service;

    @BeforeEach
    void setUp() {
        RequestContextHolder.resetRequestAttributes();
        mongoTemplate.remove(new Query(), Booking.class);
        service = new BookingListService(mongoTemplate, Clock.fixed(NOW, ZoneOffset.UTC));
        loginAs("cust-1", Role.CUSTOMER);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    private Booking save(String customerId, BookingStatus status, Instant slotStart, String title) {
        Booking b = new Booking();
        b.setRef("BK-LIST-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase());
        b.setCustomerId(customerId);
        b.setProviderId("prov-1");
        b.setListingId("lst-1");
        b.setSlotStart(slotStart);
        b.setSlotEnd(slotStart.plus(Duration.ofHours(2)));
        b.setDurationMinutes(120);
        b.setStatus(status);
        b.setCreatedAt(NOW.minus(Duration.ofDays(1)));
        b.setUpdatedAt(NOW.minus(Duration.ofDays(1)));
        b.setTimeline(new ArrayList<>());
        b.setPriceSnapshot(new BookingPriceSnapshot(title, "cat-clean", "FIXED", new BigDecimal("1000.00"),
                List.of(), new BigDecimal("1000.00"), "LKR", new BigDecimal("0.10"), 120, NOW));
        return mongoTemplate.insert(b);
    }

    private static Instant days(long days) {
        return NOW.plus(Duration.ofDays(days));
    }

    private static List<String> ids(BookingPageResponse<BookingListItem> page) {
        return page.content().stream().map(BookingListItem::id).toList();
    }

    @Test
    @DisplayName("Priority: payment due soonest, then pending, then started/overdue, then upcoming soonest, then closed newest")
    void priorityOrder() {
        Booking completedOld = save("cust-1", BookingStatus.COMPLETED, days(-20), "Cleaning");
        Booking upcomingLater = save("cust-1", BookingStatus.CONFIRMED, days(10), "Cleaning");
        Booking pending = save("cust-1", BookingStatus.PENDING_PROVIDER, days(5), "Cleaning");
        pending.setResponseDeadline(NOW.plus(Duration.ofHours(6)));
        mongoTemplate.save(pending);
        Booking payLater = save("cust-1", BookingStatus.AWAITING_PAYMENT, days(3), "Cleaning");
        payLater.setPaymentDueAt(NOW.plus(Duration.ofHours(20)));
        mongoTemplate.save(payLater);
        Booking paySoon = save("cust-1", BookingStatus.AWAITING_PAYMENT, days(8), "Cleaning");
        paySoon.setPaymentDueAt(NOW.plus(Duration.ofHours(2)));
        mongoTemplate.save(paySoon);
        Booking startPassed = save("cust-1", BookingStatus.CONFIRMED, days(-3), "Cleaning");
        Booking upcomingSoon = save("cust-1", BookingStatus.CONFIRMED, days(1), "Cleaning");
        Booking expiredRecent = save("cust-1", BookingStatus.EXPIRED, days(-1), "Cleaning");
        save("someone-else", BookingStatus.AWAITING_PAYMENT, days(1), "Cleaning");

        BookingPageResponse<BookingListItem> page = service.list(Viewer.CUSTOMER, null, null, null, null, null, 0, 20);

        assertThat(ids(page)).containsExactly(paySoon.getId(), payLater.getId(), pending.getId(),
                startPassed.getId(), upcomingSoon.getId(), upcomingLater.getId(), expiredRecent.getId(),
                completedOld.getId());
        assertThat(page.totalElements()).isEqualTo(8);
        assertThat(page.content().get(0).categoryId()).isEqualTo("cat-clean");

        BookingPageResponse<BookingListItem> second = service.list(Viewer.CUSTOMER, null, "priority", null, null,
                null, 1, 3);
        assertThat(ids(second)).containsExactly(startPassed.getId(), upcomingSoon.getId(), upcomingLater.getId());
        assertThat(second.totalPages()).isEqualTo(3);
    }

    @Test
    @DisplayName("Date sorts, status filter, date range (Colombo days) and search by reference or service")
    void sortsFiltersAndSearch() {
        Booking a = save("cust-1", BookingStatus.CONFIRMED, Instant.parse("2026-12-10T03:30:00Z"), "Deep Cleaning");
        Booking b = save("cust-1", BookingStatus.COMPLETED, Instant.parse("2026-12-01T03:30:00Z"), "Plumbing");
        // 2026-12-15 00:30 in Colombo is still 2026-12-14 in UTC.
        Booking c = save("cust-1", BookingStatus.EXPIRED, Instant.parse("2026-12-14T19:00:00Z"), "Garden care");

        assertThat(ids(service.list(Viewer.CUSTOMER, null, "date_asc", null, null, null, 0, 10)))
                .containsExactly(b.getId(), a.getId(), c.getId());
        assertThat(ids(service.list(Viewer.CUSTOMER, null, "DATE_DESC", null, null, null, 0, 10)))
                .containsExactly(c.getId(), a.getId(), b.getId());
        assertThat(ids(service.list(Viewer.CUSTOMER, EnumSet.of(BookingStatus.EXPIRED, BookingStatus.COMPLETED),
                "date_asc", null, null, null, 0, 10))).containsExactly(b.getId(), c.getId());
        assertThat(ids(service.list(Viewer.CUSTOMER, null, "date_asc", "2026-12-10", "2026-12-14", null, 0, 10)))
                .containsExactly(a.getId());
        assertThat(ids(service.list(Viewer.CUSTOMER, null, "date_asc", "2026-12-15", null, null, 0, 10)))
                .containsExactly(c.getId());
        assertThat(ids(service.list(Viewer.CUSTOMER, null, null, null, null, "clean", 0, 10)))
                .containsExactly(a.getId());
        assertThat(ids(service.list(Viewer.CUSTOMER, null, null, null, null,
                b.getRef().toLowerCase(), 0, 10))).containsExactly(b.getId());
        // Special characters are matched literally.
        assertThat(service.list(Viewer.CUSTOMER, null, null, null, null, ".*", 0, 10).content()).isEmpty();
    }

    @Test
    @DisplayName("Counts per status for the signed-in user only; provider sees provider bookings")
    void counts() {
        save("cust-1", BookingStatus.CONFIRMED, days(2), "Cleaning");
        save("cust-1", BookingStatus.CONFIRMED, days(4), "Cleaning");
        save("cust-1", BookingStatus.EXPIRED, days(-4), "Plumbing");
        save("cust-2", BookingStatus.CONFIRMED, days(2), "Cleaning");

        Map<BookingStatus, Long> mine = service.counts(Viewer.CUSTOMER, null, null, null);
        assertThat(mine.get(BookingStatus.CONFIRMED)).isEqualTo(2L);
        assertThat(mine.get(BookingStatus.EXPIRED)).isEqualTo(1L);
        assertThat(mine.get(BookingStatus.COMPLETED)).isZero();
        assertThat(service.counts(Viewer.CUSTOMER, null, null, "plumb").get(BookingStatus.CONFIRMED)).isZero();

        loginAs("prov-1", Role.PROVIDER);
        assertThat(service.counts(Viewer.PROVIDER, null, null, null).get(BookingStatus.CONFIRMED)).isEqualTo(3L);
    }

    @Test
    @DisplayName("Bad sort, dates, range, search length and page size → 400")
    void badInput() {
        assertThatThrownBy(() -> service.list(Viewer.CUSTOMER, null, "random", null, null, null, 0, 10))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.list(Viewer.CUSTOMER, null, null, "12/10/2026", null, null, 0, 10))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.list(Viewer.CUSTOMER, null, null, "2026-12-10", "2026-12-01", null, 0, 10))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.list(Viewer.CUSTOMER, null, null, null, null, "x".repeat(51), 0, 10))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.list(Viewer.CUSTOMER, null, null, null, null, null, 0, 51))
                .isInstanceOf(ApiException.class);
    }
}
