package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingSummary;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.BookingUserStats;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.DailyCount;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.FulfillmentRates;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.LateStart;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.MonthlyCompletion;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.ProviderCompletion;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.PublicProviderMetrics;
import com.gamagerecruiters.marketplace.modules.booking.dto.stats.RepeatCancellation;

/**
 * Read-only booking numbers for the admin module (WP09). Changes nothing.
 * Callers: a logged-in admin (ADMIN, SUPER_ADMIN, SUPPORT_ADMIN, FINANCE_ADMIN, MODERATOR),
 * or a background job that runs outside an HTTP request. Others get 403 / 401.
 * Days and months use Asia/Colombo.
 */
public interface BookingStatsFacade {

    /** Totals, last 6 months and next 5 upcoming bookings of a user (as customer or provider). */
    BookingUserStats getUserStats(String userId);

    /**
     * CONFIRMED or IN_PROGRESS bookings whose slot already ended (provider did not mark done),
     * oldest first. {@code limit} 1–200.
     */
    List<BookingSummary> findOverdueBookings(int limit);

    /** Same as {@link #findOverdueBookings(int)}, only for one category when {@code categoryId} is not blank. */
    List<BookingSummary> findOverdueBookings(int limit, String categoryId);

    /**
     * Late starts: CONFIRMED bookings whose slotStart has passed (the provider has not started them), most late
     * first. {@code limit} 1–200; {@code categoryId} optional (null/blank = all categories).
     */
    List<LateStart> findLateStarts(int limit, String categoryId);

    /**
     * Users who cancelled at least {@code minCount} bookings in the last {@code days} days,
     * most cancellations first. {@code minCount} 1–100, {@code days} 1–365.
     */
    List<RepeatCancellation> findRepeatCancellations(int minCount, int days);

    /** Number of bookings in each status (every status is present, 0 if none). */
    Map<BookingStatus, Long> countByStatus();

    /** Bookings created per day from {@code from} to {@code to} inclusive (max 366 days, zero days included). */
    List<DailyCount> countCreatedPerDay(LocalDate from, LocalDate to);

    /**
     * Platform completion and cancellation numbers for bookings whose slot starts from {@code from} to {@code to}
     * inclusive (Asia/Colombo, max 366 days). See {@link FulfillmentRates} for how each number is counted.
     */
    FulfillmentRates getPlatformFulfillmentRates(LocalDate from, LocalDate to);

    /**
     * Providers with the most COMPLETED bookings whose slot starts from {@code from} to {@code to} (max 366 days),
     * most completed first, then higher completion rate, then providerId. Only providers with at least one
     * completed booking. {@code limit} 1–50.
     */
    List<ProviderCompletion> getTopProvidersByCompletedBookings(int limit, LocalDate from, LocalDate to);

    /** This month and the 5 months before it (oldest first, every month present), by slot start month. */
    List<MonthlyCompletion> getSixMonthCompletionHistory();

    /** Public, non-sensitive reliability numbers for a provider. Never exposes customer data. */
    PublicProviderMetrics getPublicProviderMetrics(String providerId);

    /** The same metrics for several providers in two aggregate queries (search enrichment). */
    Map<String, PublicProviderMetrics> getPublicProviderMetrics(Collection<String> providerIds);

    /**
     * Bookings with the given status whose slot ended in {@code [slotEndFrom, slotEndTo)}, ordered by slotEnd then id,
     * one page at a time (keyset paging). Pass the last returned booking's slotEnd and id as {@code afterSlotEnd} /
     * {@code afterBookingId} for the next page ({@code null} for the first page). {@code limit} 1–200.
     * Read-only; used by WP08's not-started reminder so newer eligible bookings are always reached.
     */
    List<BookingSummary> findBookingsBySlotEnd(BookingStatus status, Instant slotEndFrom, Instant slotEndTo,
                                               Instant afterSlotEnd, String afterBookingId, int limit);
}
