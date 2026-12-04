package com.gamagerecruiters.marketplace.modules.messaging.controller;

import java.time.Instant;
import java.time.format.DateTimeParseException;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationLookupResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationPageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentDeliveryResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePollingResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.SendMessageRequest;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationRequest;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageService;

import jakarta.validation.Valid;

@RestController
@RequestMapping(ApiPaths.API_V1)
public class MessagingController {

    private final MessageService messageService;

    public MessagingController(MessageService messageService) {
        this.messageService = messageService;
    }

    @GetMapping("/conversations")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<ConversationPageResponse> listConversations(
            @RequestParam(defaultValue = "0") String page,
            @RequestParam(defaultValue = "20") String size) {
        int parsedPage = parsePage(page);
        int parsedSize = parseSize(size);
        return ResponseEntity.ok(messageService.listConversations(parsedPage, parsedSize));
    }

    /**
     * Proposed read-only endpoint outside SRS catalogue: checks whether an active pre-booking
     * conversation already exists for the customer and listing/provider without creating one.
     */
    @GetMapping("/conversations/lookup")
    @PreAuthorize("hasRole('CUSTOMER')")
    public ResponseEntity<ConversationLookupResponse> lookupConversation(
            @RequestParam(required = false) String listingId,
            @RequestParam(required = false) String providerId) {
        return ResponseEntity.ok(messageService.lookupExistingConversation(listingId, providerId));
    }

    /**
     * Proposed endpoint outside SRS catalogue: creates or reuses a conversation when the first
     * message is sent (for a listing inquiry, provider inquiry, or booking).
     */
    @PostMapping(path = "/conversations", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<StartConversationResponse> startConversation(
            @Valid @RequestBody StartConversationRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.startConversation(request));
    }

    /**
     * Proposed multipart variant of {@code POST /api/v1/conversations} supporting an initial image
     * attachment (with optional text body).
     */
    @PostMapping(path = "/conversations", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<StartConversationResponse> startConversationWithAttachment(
            @RequestParam(required = false) String bookingId,
            @RequestParam(required = false) String listingId,
            @RequestParam(required = false) String providerId,
            @RequestParam(required = false) String body,
            @RequestPart(value = "file", required = false) MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.startConversationWithAttachment(bookingId, listingId, providerId, body, file));
    }

    /**
     * Proposed endpoint outside SRS catalogue: loads metadata for a single authorized conversation.
     */
    @GetMapping("/conversations/{conversationId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<ConversationResponse> getConversation(@PathVariable String conversationId) {
        return ResponseEntity.ok(messageService.getConversation(conversationId));
    }

    /**
     * Proposed endpoint outside SRS catalogue: paginated message history by conversation ID
     * (supporting pre-booking conversations before a booking exists).
     */
    @GetMapping(value = "/conversations/{conversationId}/messages", params = "!since")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessagePageResponse> listConversationMessages(
            @PathVariable String conversationId,
            @RequestParam(defaultValue = "0") String page,
            @RequestParam(defaultValue = "20") String size,
            @RequestParam(required = false) String afterId) {
        validateAfterId(afterId, false);
        return ResponseEntity.ok(
                messageService.listConversationMessages(conversationId, parsePage(page), parseSize(size)));
    }

    /**
     * Proposed endpoint outside SRS catalogue: incremental polling by conversation ID.
     */
    @GetMapping(value = "/conversations/{conversationId}/messages", params = "since")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessagePollingResponse> pollConversationMessages(
            @PathVariable String conversationId,
            @RequestParam String since,
            @RequestParam(required = false) String afterId) {
        validateAfterId(afterId, true);
        return ResponseEntity.ok(
                messageService.listConversationMessagesSince(conversationId, parseSince(since), afterId));
    }

    /**
     * Proposed endpoint outside SRS catalogue: send a text message into an existing conversation ID.
     */
    @PostMapping("/conversations/{conversationId}/messages")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessageResponse> sendConversationMessage(
            @PathVariable String conversationId,
            @Valid @RequestBody SendMessageRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.sendConversationMessage(conversationId, request.body()));
    }

    /**
     * Proposed endpoint outside SRS catalogue: upload a validated image attachment (JPEG/PNG/WEBP, <= 5 MB)
     * into an existing conversation.
     */
    @PostMapping(path = "/conversations/{conversationId}/messages/attachments",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessageResponse> sendConversationMessageWithAttachment(
            @PathVariable String conversationId,
            @RequestParam(required = false) String body,
            @RequestPart(value = "file", required = false) MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.sendConversationMessageWithAttachment(conversationId, body, file));
    }

    @GetMapping(value = "/bookings/{bookingId}/messages", params = "!since")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessagePageResponse> listMessages(
            @PathVariable String bookingId,
            @RequestParam(defaultValue = "0") String page,
            @RequestParam(defaultValue = "20") String size,
            @RequestParam(required = false) String afterId) {
        validateAfterId(afterId, false);
        return ResponseEntity.ok(messageService.listMessages(bookingId, parsePage(page), parseSize(size)));
    }

    /**
     * Returns messages created after a cursor in stable {@code (createdAt, id)} order.
     * Clients must send {@code afterId} together with {@code since} when continuing from a prior
     * response, using {@code nextSince} and {@code nextMessageId} returned by that response.
     */
    @GetMapping(value = "/bookings/{bookingId}/messages", params = "since")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessagePollingResponse> pollMessages(
            @PathVariable String bookingId,
            @RequestParam String since,
            @RequestParam(required = false) String afterId) {
        validateAfterId(afterId, true);
        return ResponseEntity.ok(messageService.listMessagesSince(bookingId, parseSince(since), afterId));
    }

    @PostMapping("/bookings/{bookingId}/messages")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessageResponse> sendMessage(
            @PathVariable String bookingId,
            @Valid @RequestBody SendMessageRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.sendMessage(bookingId, request.body()));
    }

    /**
     * Proposed endpoint outside SRS catalogue: upload a validated image attachment (JPEG/PNG/WEBP, <= 5 MB)
     * in a booking conversation.
     */
    @PostMapping(path = "/bookings/{bookingId}/messages/attachments",
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<MessageResponse> sendBookingMessageWithAttachment(
            @PathVariable String bookingId,
            @RequestParam(required = false) String body,
            @RequestPart(value = "file", required = false) MultipartFile file) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(messageService.sendMessageWithAttachment(bookingId, body, file));
    }

    /**
     * Returns a short-lived signed URL for a private chat image attachment.
     * Allowed for conversation participants (unless the message is HIDDEN) and
     * authorised moderators/mediators.
     */
    @GetMapping("/messages/{messageId}/attachments/{attachmentId}")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER', 'MODERATOR', 'SUPER_ADMIN')")
    public ResponseEntity<MessageAttachmentDeliveryResponse> getAttachmentDeliveryUrl(
            @PathVariable String messageId,
            @PathVariable String attachmentId) {
        return ResponseEntity.ok(messageService.getAttachmentDeliveryUrl(messageId, attachmentId));
    }

    /**
     * Flags a message for moderator review. Returns 204 when it was already reported; this stands
     * in for the SRS POST /reports endpoint until WP09 provides a unified endpoint.
     */
    @PostMapping("/messages/{messageId}/report")
    @PreAuthorize("hasAnyRole('CUSTOMER', 'PROVIDER')")
    public ResponseEntity<Void> reportMessage(@PathVariable String messageId) {
        messageService.reportMessage(messageId);
        return ResponseEntity.noContent().build();
    }

    private Instant parseSince(String since) {
        try {
            return Instant.parse(since);
        } catch (DateTimeParseException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SINCE", "Invalid since timestamp");
        }
    }

    private int parsePage(String value) {
        try {
            int page = Integer.parseInt(value);
            if (page < 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Invalid page");
            }
            return page;
        } catch (NumberFormatException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Invalid page");
        }
    }

    private int parseSize(String value) {
        try {
            int size = Integer.parseInt(value);
            if (size <= 0) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Invalid size");
            }
            return size;
        } catch (NumberFormatException ex) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Invalid size");
        }
    }

    private void validateAfterId(String afterId, boolean sinceProvided) {
        if (afterId == null || afterId.isBlank()) {
            return;
        }
        if (!sinceProvided || afterId.length() > 64) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "Invalid polling cursor");
        }
    }
}
