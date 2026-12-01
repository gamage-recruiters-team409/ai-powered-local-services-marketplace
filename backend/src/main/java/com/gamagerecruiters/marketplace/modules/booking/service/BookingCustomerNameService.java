package com.gamagerecruiters.marketplace.modules.booking.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

/**
 * Customer display names for the provider's booking screens (requests, My Bookings, calendar, block date).
 * The provider sees only a short name ("Nimal P.") and only for bookings that are their own; nothing else about
 * the customer is shared here (C-08: the full address and contact stay hidden until the booking is confirmed).
 */
@Service
public class BookingCustomerNameService {

    static final int MAX_BOOKING_IDS = 50;

    private static final Logger log = LoggerFactory.getLogger(BookingCustomerNameService.class);

    private final BookingRepository bookingRepository;
    private final UserInternalService userInternalService;

    public BookingCustomerNameService(BookingRepository bookingRepository, UserInternalService userInternalService) {
        this.bookingRepository = bookingRepository;
        this.userInternalService = userInternalService;
    }

    /**
     * bookingId → customer short name, for the logged-in provider's own bookings only. Unknown ids, other
     * providers' bookings and customers whose name cannot be read are left out (never an error for one id).
     */
    public Map<String, String> customerNames(List<String> bookingIds) {
        Set<String> ids = new LinkedHashSet<>();
        if (bookingIds != null) {
            for (String id : bookingIds) {
                if (id != null && !id.isBlank()) {
                    ids.add(id.trim());
                }
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        if (ids.size() > MAX_BOOKING_IDS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "TOO_MANY_BOOKING_IDS",
                    "At most " + MAX_BOOKING_IDS + " bookingIds can be requested at once");
        }
        String providerId = CurrentUser.getUserId();
        if (providerId == null) {
            return Map.of();
        }

        Map<String, String> result = new LinkedHashMap<>();
        Map<String, String> nameByCustomer = new HashMap<>();
        for (Booking booking : bookingRepository.findAllById(new ArrayList<>(ids))) {
            if (booking.getCustomerId() == null || !providerId.equals(booking.getProviderId())) {
                continue;
            }
            String name = nameByCustomer.computeIfAbsent(booking.getCustomerId(), this::shortNameOf);
            if (name != null) {
                result.put(booking.getId(), name);
            }
        }
        return result;
    }

    private String shortNameOf(String customerId) {
        try {
            return shortName(userInternalService.getContactById(customerId).fullName());
        } catch (RuntimeException e) {
            log.warn("event=CUSTOMER_NAME_UNAVAILABLE customerId={} cause={}", customerId, e.getClass().getSimpleName());
            return null;
        }
    }

    /** "Nimal Perera" → "Nimal P."; one word stays as it is; blank → null. */
    static String shortName(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return null;
        }
        String[] parts = fullName.trim().split("\\s+");
        if (parts.length == 1) {
            return parts[0];
        }
        return parts[0] + " " + Character.toUpperCase(parts[parts.length - 1].charAt(0)) + ".";
    }
}
