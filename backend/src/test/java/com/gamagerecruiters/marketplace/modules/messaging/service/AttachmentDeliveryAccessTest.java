package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentDeliveryResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AttachmentDeliveryAccessTest {

    private static final String CUSTOMER_ID = "cust-1";
    private static final String PROVIDER_ID = "prov-1";
    private static final String MODERATOR_ID = "mod-1";
    private static final String STRANGER_ID = "stranger-1";
    private static final String CONV_ID = "conv-1";
    private static final String MSG_ID = "msg-1";
    private static final String ATT_ID = "att-1";
    private static final String PUBLIC_ID = "pub-123";

    @Mock private BookingFacade bookingFacade;
    @Mock private ConversationRepository conversationRepository;
    @Mock private MessageRepository messageRepository;
    @Mock private AdminAccessPolicyService adminAccessPolicyService;
    @Mock private MongoTemplate mongoTemplate;
    @Mock private NotificationService notificationService;
    @Mock private RealTimeDeliveryService realTimeDeliveryService;
    @Mock private MessagingStoragePort storagePort;
    @Mock private UserInternalService userInternalService;

    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new MessageServiceImpl(
                bookingFacade, conversationRepository, messageRepository,
                adminAccessPolicyService, mongoTemplate, notificationService,
                MessageSafetyService.createDefault(), new NoOpModerationService(),
                Runnable::run, realTimeDeliveryService,
                null, null, null, userInternalService, storagePort,
                new ChatAttachmentValidator(ChatAttachmentValidator.DEFAULT_MAX_FILE_BYTES),
                null
        );
        when(storagePort.isAvailable()).thenReturn(true);
        when(storagePort.signedUrl(eq(PUBLIC_ID), eq("jpg"), any(Instant.class)))
                .thenReturn("https://res.cloudinary.com/demo/signed.jpg");
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    private Conversation createConversation() {
        Conversation conv = new Conversation();
        conv.setId(CONV_ID);
        conv.setChatKey("booking-1");
        conv.setBookingId("booking-1");
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        return conv;
    }

    private Message createMessage(MessageStatus status) {
        Message msg = new Message();
        msg.setId(MSG_ID);
        msg.setConversationId(CONV_ID);
        msg.setSenderId(PROVIDER_ID);
        msg.setBody("test");
        msg.setStatus(status);
        msg.setType(MessageType.USER);
        msg.setAttachments(List.of(new MessageAttachment(
                ATT_ID, "/api/v1/messages/" + MSG_ID + "/attachments/" + ATT_ID,
                PUBLIC_ID, "photo.jpg", "image/jpeg", 1024)));
        return msg;
    }

    private void mockMessageAndConversation(MessageStatus status) {
        Message msg = createMessage(status);
        Conversation conv = createConversation();
        when(messageRepository.findById(MSG_ID)).thenReturn(Optional.of(msg));
        when(conversationRepository.findById(CONV_ID)).thenReturn(Optional.of(conv));
    }

    private void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    @Test
    void participantCanGetAttachmentDeliveryUrl() {
        mockMessageAndConversation(MessageStatus.VISIBLE);
        loginAs(CUSTOMER_ID, Role.CUSTOMER);

        MessageAttachmentDeliveryResponse response = service.getAttachmentDeliveryUrl(MSG_ID, ATT_ID);

        assertThat(response.url()).isEqualTo("https://res.cloudinary.com/demo/signed.jpg");
        assertThat(response.expiresAt()).isNotNull();
        assertThat(response.contentType()).isEqualTo("image/jpeg");
        assertThat(response.fileName()).isEqualTo("Image attachment.jpg");
    }

    @Test
    void unauthenticatedUserCannotGetAttachmentDeliveryUrl() {
        mockMessageAndConversation(MessageStatus.VISIBLE);
        // No login - SecurityContextHolder is empty

        assertThatThrownBy(() -> service.getAttachmentDeliveryUrl(MSG_ID, ATT_ID))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus().value()).isEqualTo(401);
                });
    }

    @Test
    void nonParticipantCannotGetAttachmentDeliveryUrl() {
        mockMessageAndConversation(MessageStatus.VISIBLE);
        loginAs(STRANGER_ID, Role.CUSTOMER);

        assertThatThrownBy(() -> service.getAttachmentDeliveryUrl(MSG_ID, ATT_ID))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void participantCannotGetAttachmentDeliveryUrlForHiddenMessage() {
        mockMessageAndConversation(MessageStatus.HIDDEN);
        loginAs(CUSTOMER_ID, Role.CUSTOMER);

        assertThatThrownBy(() -> service.getAttachmentDeliveryUrl(MSG_ID, ATT_ID))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageContaining("hidden");
    }

    @Test
    void moderatorCanGetAttachmentDeliveryUrlForHiddenMessage() {
        mockMessageAndConversation(MessageStatus.HIDDEN);
        loginAs(MODERATOR_ID, Role.MODERATOR);
        when(adminAccessPolicyService.canViewArea(any(), eq(Role.MODERATOR))).thenReturn(true);

        MessageAttachmentDeliveryResponse response = service.getAttachmentDeliveryUrl(MSG_ID, ATT_ID);

        assertThat(response.url()).isEqualTo("https://res.cloudinary.com/demo/signed.jpg");
    }

    @Test
    void restHistoryNeverContainsRawCloudinaryUrl() {
        mockMessageAndConversation(MessageStatus.VISIBLE);
        BookingParticipants bp = new BookingParticipants(
                "booking-1", null, "listing-1", CUSTOMER_ID, PROVIDER_ID,
                BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants("booking-1")).thenReturn(bp);
        when(conversationRepository.findByChatKey("booking-1")).thenReturn(Optional.of(createConversation()));
        when(messageRepository.findByConversationId(eq(CONV_ID), any(Pageable.class)))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(createMessage(MessageStatus.VISIBLE))));

        loginAs(CUSTOMER_ID, Role.CUSTOMER);
        var page = service.listMessages("booking-1", 0, 20);

        assertThat(page.content()).hasSize(1);
        var attachment = page.content().get(0).attachments().get(0);
        assertThat(attachment.url()).startsWith("/api/v1/messages/");
        assertThat(attachment.url()).doesNotContain("cloudinary");
        assertThat(attachment.url()).doesNotContain("res.cloudinary.com");
    }

    @Test
    void websocketPayloadNeverContainsRawCloudinaryUrl() {
        Message msg = createMessage(MessageStatus.VISIBLE);
        MessageResponse response = new MessageResponse(
                msg.getId(), msg.getConversationId(), msg.getSenderId(), msg.getBody(),
                msg.getStatus(), msg.getCreatedAt(), msg.getType(),
                msg.getAttachments().stream()
                        .map(a -> com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentResponse.from(a, msg.getId()))
                        .toList());

        RealTimeMessagePayload payload = RealTimeMessagePayload.from(response, "booking-1", "listing-1");

        assertThat(payload.attachments()).hasSize(1);
        assertThat(payload.attachments().get(0).url()).startsWith("/api/v1/messages/");
        assertThat(payload.attachments().get(0).url()).doesNotContain("cloudinary");
    }
}
