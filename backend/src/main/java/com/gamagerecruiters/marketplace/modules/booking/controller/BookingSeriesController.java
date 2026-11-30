package com.gamagerecruiters.marketplace.modules.booking.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelSeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CreateSeriesRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.DeclineBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDecisionResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDetailsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingSeriesService;

import jakarta.validation.Valid;

/** Recurring bookings (C-10, UC-13, FR-BOOK-008). */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/bookings/series")
public class BookingSeriesController {

    private final BookingSeriesService seriesService;

    public BookingSeriesController(BookingSeriesService seriesService) {
        this.seriesService = seriesService;
    }

    /** Generate the visit dates and check each one (S09). Nothing is saved. */
    @PostMapping("/preview")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<SeriesPreviewResponse> preview(@Valid @RequestBody SeriesPreviewRequest request) {
        return ResponseEntity.ok(seriesService.preview(request));
    }

    /** Create the series and one PENDING_PROVIDER booking per visit, all or nothing. Returns 201. */
    @PostMapping
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<SeriesResponse> create(@Valid @RequestBody CreateSeriesRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(seriesService.create(request));
    }

    /** Provider accepts every pending visit at once → AWAITING_PAYMENT with one payment deadline. */
    @PostMapping("/{seriesId}/accept")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<SeriesDecisionResponse> accept(@PathVariable String seriesId) {
        return ResponseEntity.ok(seriesService.accept(seriesId));
    }

    /** Series details (S10): totals, status worked out from the visits, and each visit. Customer or provider. */
    @GetMapping("/{seriesId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<SeriesDetailsResponse> details(@PathVariable String seriesId) {
        return ResponseEntity.ok(seriesService.details(seriesId));
    }

    /** Customer cancels all future visits with one reason (UC-13 A3); counts as one cancellation. */
    @PostMapping("/{seriesId}/cancel")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<CancelSeriesResponse> cancelFutureVisits(@PathVariable String seriesId,
                                                                   @Valid @RequestBody CancelBookingRequest request) {
        return ResponseEntity.ok(seriesService.cancelFutureVisits(seriesId, request));
    }

    /** Provider declines every pending visit at once, with a dropdown reason (C-09). */
    @PostMapping("/{seriesId}/decline")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<SeriesDecisionResponse> decline(@PathVariable String seriesId,
                                                          @Valid @RequestBody DeclineBookingRequest request) {
        return ResponseEntity.ok(seriesService.decline(seriesId, request));
    }
}
