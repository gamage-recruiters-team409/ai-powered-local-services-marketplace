package com.gamagerecruiters.marketplace.modules.finance.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Metric wrapper with availability flag and source attribution.
 *
 * @param <T> value type
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MetricValue<T>(
        T value,
        boolean available,
        String source
) {
    public static <T> MetricValue<T> of(T value, String source) {
        return new MetricValue<>(value, true, source);
    }

    public static <T> MetricValue<T> unavailable(String source) {
        return new MetricValue<>(null, false, source);
    }
}
