package com.gamagerecruiters.marketplace.modules.booking.dto;

import java.time.Instant;
import java.util.List;

import com.gamagerecruiters.marketplace.modules.booking.domain.SeriesFrequency;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Check the dates of a recurring booking before creating it (S09 "Your visits"). Nothing is saved. */
public record SeriesPreviewRequest(
        @NotBlank(message = "providerId is required")
        String providerId,

        @NotBlank(message = "listingId is required")
        String listingId,

        @Size(max = 10, message = "at most 10 add-ons can be selected")
        List<@NotBlank(message = "addOnIds must not contain blank values") String> addOnIds,

        @NotNull(message = "firstSlotStart is required")
        Instant firstSlotStart,

        @NotNull(message = "frequency is required")
        SeriesFrequency frequency,

        @NotNull(message = "visits is required")
        Integer visits
) {

    public SeriesPreviewRequest {
        addOnIds = addOnIds == null ? List.of() : List.copyOf(addOnIds);
    }
}
