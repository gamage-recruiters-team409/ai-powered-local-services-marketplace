package com.gamagerecruiters.marketplace.modules.booking.service;

import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelSeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CreateSeriesRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.DeclineBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDecisionResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDetailsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesResponse;

/** Recurring bookings (C-10, UC-13, FR-BOOK-008). */
public interface BookingSeriesService {

    SeriesPreviewResponse preview(SeriesPreviewRequest request);

    SeriesResponse create(CreateSeriesRequest request);

    SeriesDecisionResponse accept(String seriesId);

    SeriesDecisionResponse decline(String seriesId, DeclineBookingRequest request);

    SeriesDetailsResponse details(String seriesId);

    CancelSeriesResponse cancelFutureVisits(String seriesId, CancelBookingRequest request);
}
