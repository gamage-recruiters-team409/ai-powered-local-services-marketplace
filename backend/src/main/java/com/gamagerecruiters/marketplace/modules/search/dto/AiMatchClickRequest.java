package com.gamagerecruiters.marketplace.modules.search.dto;

public record AiMatchClickRequest(
        String query,
        String location,
        String providerId
) {
}
