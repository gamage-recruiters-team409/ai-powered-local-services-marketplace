package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;

/**
 * Enriches conversation list items with participant display names, last message previews
 * (preserving masking and hidden-message privacy rules), and listing/booking context labels.
 */
final class ConversationListEnricher {

    private static final int MAX_PREVIEW_LENGTH = 120;
    private static final String HIDDEN_PREVIEW = "This message was removed by a moderator.";
    private static final String BOOKING_CREATED_PREVIEW = "Booking created";
    private static final String IMAGE_ONLY_PREVIEW = "Photo attachment";

    private ConversationListEnricher() {
    }

    static List<ConversationResponse> enrichAll(
            List<Conversation> conversations,
            String viewerId,
            BookingFacade bookingFacade,
            MessageRepository messageRepository,
            UserInternalService userInternalService,
            ListingService listingService
    ) {
        if (conversations == null || conversations.isEmpty()) {
            return List.of();
        }

        Map<String, BookingParticipants> bookingCache = new HashMap<>();
        Set<String> listingIds = new LinkedHashSet<>();
        for (Conversation conversation : conversations) {
            if (conversation == null) {
                continue;
            }
            if (hasText(conversation.getListingId())) {
                listingIds.add(conversation.getListingId().trim());
            } else if (hasText(conversation.getBookingId())) {
                BookingParticipants bp = resolveBooking(conversation.getBookingId(), bookingFacade, bookingCache);
                if (bp != null && hasText(bp.listingId())) {
                    listingIds.add(bp.listingId().trim());
                }
            }
        }

        Map<String, ListingResponse> listingCache = resolveListings(listingIds, listingService);
        Map<String, String> userNameCache = new HashMap<>();

        return conversations.stream()
                .map(c -> enrichSingle(c, viewerId, bookingFacade, messageRepository,
                        userInternalService, bookingCache, listingCache, userNameCache))
                .toList();
    }

    static ConversationResponse enrichOne(
            Conversation conversation,
            String viewerId,
            BookingFacade bookingFacade,
            MessageRepository messageRepository,
            UserInternalService userInternalService,
            ListingService listingService
    ) {
        if (conversation == null) {
            return null;
        }
        List<ConversationResponse> enriched = enrichAll(
                List.of(conversation),
                viewerId,
                bookingFacade,
                messageRepository,
                userInternalService,
                listingService
        );
        return enriched.isEmpty() ? null : enriched.get(0);
    }

    private static ConversationResponse enrichSingle(
            Conversation conversation,
            String viewerId,
            BookingFacade bookingFacade,
            MessageRepository messageRepository,
            UserInternalService userInternalService,
            Map<String, BookingParticipants> bookingCache,
            Map<String, ListingResponse> listingCache,
            Map<String, String> userNameCache
    ) {
        String otherParticipantId = resolveOtherParticipantId(conversation, viewerId);
        boolean otherIsProvider = otherParticipantId != null && otherParticipantId.equals(conversation.getProviderId());
        String otherParticipantName = resolveDisplayName(
                otherParticipantId, otherIsProvider, userInternalService, userNameCache);

        BookingParticipants booking = hasText(conversation.getBookingId())
                ? resolveBooking(conversation.getBookingId(), bookingFacade, bookingCache)
                : null;
        boolean contactVisible = booking != null && booking.status() != null && booking.status().isContactVisible();

        String resolvedListingId = hasText(conversation.getListingId())
                ? conversation.getListingId().trim()
                : (booking != null && hasText(booking.listingId()) ? booking.listingId().trim() : null);

        ListingResponse listing = resolvedListingId != null ? listingCache.get(resolvedListingId) : null;
        String contextLabel = buildContextLabel(conversation, listing);

        PreviewData preview = resolveLastMessagePreview(conversation.getId(), contactVisible, messageRepository);

        return new ConversationResponse(
                conversation.getId(),
                conversation.getBookingId(),
                conversation.getCustomerId(),
                conversation.getProviderId(),
                conversation.getLastMessageAt(),
                conversation.getUpdatedAt(),
                resolvedListingId,
                conversation.getSeriesId(),
                otherParticipantId,
                otherParticipantName,
                preview.text(),
                preview.hasAttachment(),
                contextLabel,
                contactVisible,
                conversation.getExpiresAt()
        );
    }

    private static PreviewData resolveLastMessagePreview(
            String conversationId,
            boolean contactVisible,
            MessageRepository messageRepository
    ) {
        if (!hasText(conversationId) || messageRepository == null) {
            return PreviewData.EMPTY;
        }
        Optional<Message> topOpt = messageRepository.findTopByConversationIdOrderByCreatedAtDescIdDesc(conversationId);
        if (topOpt == null || topOpt.isEmpty()) {
            return PreviewData.EMPTY;
        }
        Message last = topOpt.get();
        if (last.getStatus() == MessageStatus.HIDDEN) {
            return new PreviewData(HIDDEN_PREVIEW, false);
        }
        if (last.getType() == MessageType.SYSTEM) {
            String sysBody = hasText(last.getBody()) ? last.getBody().trim() : BOOKING_CREATED_PREVIEW;
            return new PreviewData(truncate(sysBody), false);
        }

        boolean hasAttachment = last.getAttachments() != null && !last.getAttachments().isEmpty();
        String rawBody = last.getBody();
        String safeBody = hasText(rawBody)
                ? (contactVisible ? rawBody.trim() : ContactMasker.mask(rawBody.trim()))
                : null;

        if (hasAttachment) {
            String combined = hasText(safeBody) ? "Photo: " + safeBody : IMAGE_ONLY_PREVIEW;
            return new PreviewData(truncate(combined), true);
        }
        if (!hasText(safeBody)) {
            return PreviewData.EMPTY;
        }
        return new PreviewData(truncate(safeBody), false);
    }

    private static String buildContextLabel(Conversation conversation, ListingResponse listing) {
        if (listing != null && hasText(listing.title())) {
            return listing.title().trim();
        }
        if (hasText(conversation.getSeriesId())) {
            return "Recurring booking";
        }
        if (hasText(conversation.getBookingId())) {
            return "Service booking";
        }
        if ("PROVIDER_PROFILE".equals(conversation.getInitiationSource())) {
            return "Provider inquiry";
        }
        return "Pre-booking inquiry";
    }

    private static BookingParticipants resolveBooking(
            String bookingId,
            BookingFacade bookingFacade,
            Map<String, BookingParticipants> cache
    ) {
        if (!hasText(bookingId) || bookingFacade == null) {
            return null;
        }
        String key = bookingId.trim();
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        BookingParticipants resolved = null;
        try {
            resolved = bookingFacade.getBookingParticipants(key);
        } catch (RuntimeException ignored) {
            // Preserve listing gracefully when a historical booking cannot be loaded.
        }
        cache.put(key, resolved);
        return resolved;
    }

    private static Map<String, ListingResponse> resolveListings(
            Collection<String> listingIds,
            ListingService listingService
    ) {
        Map<String, ListingResponse> map = new HashMap<>();
        if (listingIds == null || listingIds.isEmpty() || listingService == null) {
            return map;
        }
        try {
            List<ListingResponse> listings = listingService.getListingsByIds(listingIds);
            if (listings != null) {
                for (ListingResponse item : listings) {
                    if (item != null && hasText(item.id())) {
                        map.put(item.id(), item);
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // Best-effort context label only.
        }
        return map;
    }

    private static String resolveDisplayName(
            String userId,
            boolean isProvider,
            UserInternalService userInternalService,
            Map<String, String> cache
    ) {
        String fallback = isProvider ? "Service Provider" : "Customer";
        if (!hasText(userId)) {
            return fallback;
        }
        String key = userId.trim();
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        String resolved = fallback;
        if (userInternalService != null) {
            try {
                UserInternalService.UserContact contact = userInternalService.getContactById(key);
                if (contact != null && hasText(contact.fullName())) {
                    resolved = contact.fullName().trim();
                }
            } catch (RuntimeException ignored) {
                // Keep role fallback when user directory lookup fails.
            }
        }
        cache.put(key, resolved);
        return resolved;
    }

    private static String resolveOtherParticipantId(Conversation conversation, String viewerId) {
        if (conversation == null || !hasText(viewerId)) {
            return null;
        }
        if (viewerId.equals(conversation.getCustomerId())) {
            return conversation.getProviderId();
        }
        if (viewerId.equals(conversation.getProviderId())) {
            return conversation.getCustomerId();
        }
        return null;
    }

    private static String truncate(String text) {
        if (text == null || text.length() <= MAX_PREVIEW_LENGTH) {
            return text;
        }
        return text.substring(0, MAX_PREVIEW_LENGTH - 3).trim() + "...";
    }

    private static boolean hasText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private record PreviewData(String text, boolean hasAttachment) {
        private static final PreviewData EMPTY = new PreviewData(null, false);
    }
}
