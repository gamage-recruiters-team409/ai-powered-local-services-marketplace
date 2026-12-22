package com.gamagerecruiters.marketplace.modules.booking.controller;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingListItem;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingPageResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.ClosedDaysResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingListService;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingListService.Viewer;
import com.gamagerecruiters.marketplace.modules.booking.service.ClosedDaysService;
import java.util.List;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Finding bookings: My Bookings lists with sort / date range / search, the chip counts, and the
 * provider's closed days for the booking calendars.
 */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/bookings")
public class BookingBrowseController {

    private final BookingListService listService;
    private final ClosedDaysService closedDaysService;

    public BookingBrowseController(BookingListService listService, ClosedDaysService closedDaysService) {
        this.listService = listService;
        this.closedDaysService = closedDaysService;
    }

    /** GET /api/v1/bookings/customer/search?status=…&amp;sort=priority&amp;from=2026-12-01&amp;to=2026-12-31&amp;q=BK-… */
    @GetMapping("/customer/search")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<BookingPageResponse<BookingListItem>> customerSearch(
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(listService.list(Viewer.CUSTOMER, BookingQueryController.parseStatuses(status),
                sort, from, to, q, page, size));
    }

    /** GET /api/v1/bookings/provider/search – same parameters as the customer search. */
    @GetMapping("/provider/search")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<BookingPageResponse<BookingListItem>> providerSearch(
            @RequestParam(required = false) List<String> status,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ResponseEntity.ok(listService.list(Viewer.PROVIDER, BookingQueryController.parseStatuses(status),
                sort, from, to, q, page, size));
    }

    /** GET /api/v1/bookings/customer/counts – bookings per status, for the filter chips. */
    @GetMapping("/customer/counts")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<Map<BookingStatus, Long>> customerCounts(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(listService.counts(Viewer.CUSTOMER, from, to, q));
    }

    /** GET /api/v1/bookings/provider/counts – bookings per status, for the filter chips. */
    @GetMapping("/provider/counts")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<Map<BookingStatus, Long>> providerCounts(
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String q) {
        return ResponseEntity.ok(listService.counts(Viewer.PROVIDER, from, to, q));
    }

    /** GET /api/v1/bookings/closed-days?providerId=…&amp;from=2026-12-01&amp;to=2026-12-31 */
    @GetMapping("/closed-days")
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    public ResponseEntity<ClosedDaysResponse> closedDays(
            @RequestParam(required = false) String providerId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return ResponseEntity.ok(closedDaysService.getClosedDays(providerId, from, to));
    }
}
