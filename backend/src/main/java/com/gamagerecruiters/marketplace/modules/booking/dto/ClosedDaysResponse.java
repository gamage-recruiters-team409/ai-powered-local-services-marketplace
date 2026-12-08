package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.util.List;

/**
 * Days a provider cannot be booked between {@code from} and {@code to} (Asia/Colombo dates, "yyyy-MM-dd"),
 * so booking calendars can grey them out before the customer picks a day.
 * <ul>
 *   <li>{@code daysOff}: weekly days the provider does not work.</li>
 *   <li>{@code blockedDates}: dates the provider blocked.</li>
 * </ul>
 * A day that is open but already fully booked is not listed; the slot list shows that day as full.
 */
public record ClosedDaysResponse(
        String providerId,
        String from,
        String to,
        List<String> daysOff,
        List<String> blockedDates
) {
}
