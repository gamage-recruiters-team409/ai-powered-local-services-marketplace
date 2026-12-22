package com.gamagerecruiters.marketplace.modules.notification.service;

import java.util.LinkedHashMap;
import java.util.Map;

import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationReason;
import com.gamagerecruiters.marketplace.modules.notification.dto.NotificationResponse;

/**
 * Shared mapper ensuring REST inbox and real-time WebSocket notifications emit identical {@link NotificationResponse} payloads.
 */
public final class NotificationResponseMapper {

    private NotificationResponseMapper() {
    }

    public static NotificationResponse toResponse(Notification notification, NotificationTextBuilder textBuilder) {
        NotificationText text = textBuilder.build(notification.getType(), notification.getData());
        Map<String, String> responseData = sanitizedResponseData(notification.getData());
        return new NotificationResponse(
                notification.getId(),
                notification.getType(),
                text.title(),
                text.message(),
                notification.getBookingId(),
                responseData,
                notification.getCreatedAt(),
                notification.getReadAt(),
                notification.getReadAt() != null
        );
    }

    private static Map<String, String> sanitizedResponseData(Map<String, String> data) {
        if (data == null) {
            return null;
        }
        Map<String, String> responseData = new LinkedHashMap<>(data);
        if (NotificationReason.fromCode(responseData.get("reason")).isEmpty()) {
            responseData.remove("reason");
        }
        return responseData;
    }
}
