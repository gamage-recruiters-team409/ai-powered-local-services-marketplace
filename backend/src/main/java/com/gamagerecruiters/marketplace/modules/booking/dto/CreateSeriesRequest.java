package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Create a recurring booking. {@code visitStarts} is the final list after the customer picked other times or
 * skipped visits in the preview; each is the UTC start of an available slot. Price and duration come from the
 * listing, never from the body.
 */
public record CreateSeriesRequest(
        @NotBlank(message = "providerId is required")
        String providerId,

        @NotBlank(message = "listingId is required")
        String listingId,

        @Size(max = 10, message = "at most 10 add-ons can be selected")
        List<@NotBlank(message = "addOnIds must not contain blank values") String> addOnIds,

        @NotNull(message = "frequency is required")
        SeriesFrequency frequency,

        @NotEmpty(message = "visitStarts is required")
        @Size(max = 20, message = "too many visits")
        List<@NotNull(message = "visitStarts must not contain empty values") Instant> visitStarts,

        @NotNull(message = "address is required")
        @Valid
        BookingAddressRequest address,

        @Size(max = 500, message = "notes must be at most 500 characters")
        String notes
) {

    public CreateSeriesRequest {
        addOnIds = addOnIds == null ? List.of() : List.copyOf(addOnIds);
    }
}
