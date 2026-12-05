package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.listing.domain.ExecutionModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ChatImageType;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FilenameMaskingTest {

    private static final String CUSTOMER_ID = "cust-1";
    private static final String PROVIDER_ID = "prov-1";
    private static final String LISTING_ID = "listing-1";
    private static final String BOOKING_ID = "booking-1";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-03T10:00:00Z");

    private static final byte[] VALID_JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};

    @Mock private BookingFacade bookingFacade;
    @Mock private ConversationRepository conversationRepository;
    @Mock private MessageRepository messageRepository;
    @Mock private AdminAccessPolicyService adminAccessPolicyService;
    @Mock private MongoTemplate mongoTemplate;
    @Mock private NotificationService notificationService;
    @Mock private RealTimeDeliveryService realTimeDeliveryService;
    @Mock private ListingService listingService;
    @Mock private ProviderVerificationFacade providerVerificationFacade;
    @Mock private ProviderProfileModerationFacade profileModerationFacade;
    @Mock private UserInternalService userInternalService;
    @Mock private MessagingStoragePort storagePort;

    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {
        ConversationRetentionService retentionService = new ConversationRetentionService(
                conversationRepository, messageRepository, bookingFacade, storagePort,
                7, 24, java.time.Clock.fixed(FIXED_NOW, java.time.ZoneOffset.UTC));
        service = new MessageServiceImpl(
                bookingFacade, conversationRepository, messageRepository,
                adminAccessPolicyService, mongoTemplate, notificationService,
                MessageSafetyService.createForTest(true, 3, 60L, 1000, true, java.time.Clock.fixed(FIXED_NOW, java.time.ZoneOffset.UTC)),
                new NoOpModerationService(), Runnable::run, realTimeDeliveryService,
                listingService, providerVerificationFacade, profileModerationFacade,
                userInternalService, storagePort,
                new ChatAttachmentValidator(ChatAttachmentValidator.DEFAULT_MAX_FILE_BYTES),
                retentionService);

        when(listingService.getListingById(LISTING_ID)).thenReturn(activeListing(LISTING_ID, PROVIDER_ID, "Deep Cleaning"));
        when(providerVerificationFacade.isApprovedProvider(PROVIDER_ID)).thenReturn(true);
        when(profileModerationFacade.isProviderPubliclyVisible(PROVIDER_ID)).thenReturn(true);
        when(userInternalService.getById(PROVIDER_ID)).thenReturn(user(PROVIDER_ID, "Kusal Silva", Role.PROVIDER, UserStatus.ACTIVE));
        when(userInternalService.getById(CUSTOMER_ID)).thenReturn(user(CUSTOMER_ID, "Nimal Perera", Role.CUSTOMER, UserStatus.ACTIVE));
        when(userInternalService.getContactById(PROVIDER_ID))
                .thenReturn(new UserInternalService.UserContact(PROVIDER_ID, "Kusal Silva", "p@example.com", UserStatus.ACTIVE));
        when(userInternalService.getContactById(CUSTOMER_ID))
                .thenReturn(new UserInternalService.UserContact(CUSTOMER_ID, "Nimal Perera", "c@example.com", UserStatus.ACTIVE));

        when(conversationRepository.findByChatKey(anyString())).thenReturn(Optional.empty());
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(inv -> {
            Conversation c = inv.getArgument(0);
            if (c.getId() == null) c.setId("conv-" + System.nanoTime());
            return c;
        });
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            if (m.getId() == null) m.setId("msg-" + System.nanoTime());
            return m;
        });
        when(storagePort.isAvailable()).thenReturn(true);
        when(storagePort.store(anyString(), any(byte[].class), any(ChatImageType.class)))
                .thenReturn(new MessagingStoragePort.StoredChatImage("localserve/messaging/x", "https://res.cloudinary.com/demo/image/upload/x.jpg", "jpg"));


        // Simulate a successful conditional lifecycle update.
        // Individual cleanup-conflict tests override this result.
        when(mongoTemplate.findAndModify(
                any(org.springframework.data.mongodb.core.query.Query.class),
                any(org.springframework.data.mongodb.core.query.Update.class),
                any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(Conversation.class)))
                .thenAnswer(invocation -> {
                    Conversation guarded = new Conversation();
                    guarded.setCleanupState(
                            com.gamagerecruiters.marketplace.modules.messaging.domain.ConversationCleanupState.ACTIVE);
                    return guarded;
                });
        loginAs(CUSTOMER_ID, Role.CUSTOMER);
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void phoneNumberFilenameIsMaskedInRestHistory() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID,
                BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        Conversation conv = new Conversation();
        conv.setId("conv-1");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conv));

        Message msg = new Message();
        msg.setId("msg-1");
        msg.setConversationId("conv-1");
        msg.setSenderId(PROVIDER_ID);
        msg.setBody("See attached");
        msg.setStatus(MessageStatus.VISIBLE);
        msg.setType(MessageType.USER);
        msg.setAttachments(List.of(new MessageAttachment(
                "att-1", "/api/v1/messages/msg-1/attachments/att-1",
                "pub-1", "0771234567.jpg", "image/jpeg", 1024)));
        when(messageRepository.findByConversationId(eq("conv-1"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(msg)));

        MessagePageResponse page = service.listMessages(BOOKING_ID, 0, 20);

        assertThat(page.content()).hasSize(1);
        String fileName = page.content().get(0).attachments().get(0).fileName();
        assertThat(fileName).doesNotContain("0771234567");
        assertThat(fileName).isEqualTo("Image attachment.jpg");
    }

    @Test
    void emailFilenameIsMaskedInRestHistory() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID,
                BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        Conversation conv = new Conversation();
        conv.setId("conv-1");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conv));

        Message msg = new Message();
        msg.setId("msg-1");
        msg.setConversationId("conv-1");
        msg.setSenderId(PROVIDER_ID);
        msg.setBody("See attached");
        msg.setStatus(MessageStatus.VISIBLE);
        msg.setType(MessageType.USER);
        msg.setAttachments(List.of(new MessageAttachment(
                "att-1", "/api/v1/messages/msg-1/attachments/att-1",
                "pub-1", "someone@mail.com.png", "image/png", 2048)));
        when(messageRepository.findByConversationId(eq("conv-1"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(msg)));

        MessagePageResponse page = service.listMessages(BOOKING_ID, 0, 20);

        assertThat(page.content()).hasSize(1);
        String fileName = page.content().get(0).attachments().get(0).fileName();
        assertThat(fileName).doesNotContain("someone@mail.com");
        assertThat(fileName).isEqualTo("Image attachment.png");
    }

    @Test
    void phoneNumberFilenameIsMaskedInWebSocketPayload() {
        Message msg = new Message();
        msg.setId("msg-1");
        msg.setConversationId("conv-1");
        msg.setSenderId(PROVIDER_ID);
        msg.setBody("See attached");
        msg.setStatus(MessageStatus.VISIBLE);
        msg.setType(MessageType.USER);
        msg.setAttachments(List.of(new MessageAttachment(
                "att-1", "/api/v1/messages/msg-1/attachments/att-1",
                "pub-1", "0771234567.jpg", "image/jpeg", 1024)));

        MessageResponse response = new MessageResponse(
                msg.getId(), msg.getConversationId(), msg.getSenderId(), msg.getBody(),
                msg.getStatus(), msg.getCreatedAt(), msg.getType(),
                msg.getAttachments().stream()
                        .map(a -> com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentResponse.from(a, msg.getId()))
                        .toList());

        RealTimeMessagePayload payload = RealTimeMessagePayload.from(response, BOOKING_ID, LISTING_ID);

        assertThat(payload.attachments()).hasSize(1);
        String fileName = payload.attachments().get(0).fileName();
        assertThat(fileName).doesNotContain("0771234567");
        assertThat(fileName).isEqualTo("Image attachment.jpg");
    }

    @Test
    void emailFilenameIsMaskedInWebSocketPayload() {
        Message msg = new Message();
        msg.setId("msg-1");
        msg.setConversationId("conv-1");
        msg.setSenderId(PROVIDER_ID);
        msg.setBody("See attached");
        msg.setStatus(MessageStatus.VISIBLE);
        msg.setType(MessageType.USER);
        msg.setAttachments(List.of(new MessageAttachment(
                "att-1", "/api/v1/messages/msg-1/attachments/att-1",
                "pub-1", "someone@mail.com.png", "image/png", 2048)));

        MessageResponse response = new MessageResponse(
                msg.getId(), msg.getConversationId(), msg.getSenderId(), msg.getBody(),
                msg.getStatus(), msg.getCreatedAt(), msg.getType(),
                msg.getAttachments().stream()
                        .map(a -> com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentResponse.from(a, msg.getId()))
                        .toList());

        RealTimeMessagePayload payload = RealTimeMessagePayload.from(response, BOOKING_ID, LISTING_ID);

        assertThat(payload.attachments()).hasSize(1);
        String fileName = payload.attachments().get(0).fileName();
        assertThat(fileName).doesNotContain("someone@mail.com");
        assertThat(fileName).isEqualTo("Image attachment.png");
    }

    @Test
    void uploadedAttachmentFilenameIsAlwaysMaskedRegardlessOfOriginalName() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID,
                BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        MockMultipartFile file = new MockMultipartFile("file", "0771234567.jpg", "image/jpeg", VALID_JPEG);
        MessageResponse response = service.sendMessageWithAttachment(BOOKING_ID, "See attached", file);

        assertThat(response.attachments()).hasSize(1);
        String fileName = response.attachments().get(0).fileName();
        assertThat(fileName).doesNotContain("0771234567");
        assertThat(fileName).isEqualTo("Image attachment.jpg");
    }

    private static ListingResponse activeListing(String id, String providerId, String title) {
        return new ListingResponse(
                id, providerId, "cat-1", "Plumbing", null, title, "Description",
                PricingModel.FIXED, BigDecimal.valueOf(2500), 60, ExecutionModel.ON_SITE,
                "Colombo", "Colombo", null, 10, List.of("Colombo"), List.of(), null, List.of(),
                ListingStatus.ACTIVE, true, true, 0, List.of(), null, null,
                4.8, 12, 1L, FIXED_NOW, FIXED_NOW);
    }

    private static User user(String id, String name, Role role, UserStatus status) {
        User u = new User();
        u.setId(id);
        u.setName(name);
        u.setRole(role);
        u.setStatus(status);
        u.setEmail(id + "@test.local");
        return u;
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
