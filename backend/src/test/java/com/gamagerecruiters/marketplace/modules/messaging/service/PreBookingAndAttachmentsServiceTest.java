package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import org.mockito.Mock;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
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
import com.gamagerecruiters.marketplace.modules.messaging.domain.ConversationCleanupState;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationLookupResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationPageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationRequest;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PreBookingAndAttachmentsServiceTest {

    private static final String CUSTOMER_ID = "cust-1";
    private static final String PROVIDER_ID = "prov-1";
    private static final String LISTING_ID = "listing-1";
    private static final String BOOKING_ID = "booking-1";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-03T10:00:00Z");

    private static final byte[] VALID_JPEG = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10};
    private static final byte[] VALID_PNG = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x00};
    private static final byte[] VALID_WEBP = new byte[]{'R', 'I', 'F', 'F', 0x24, 0x00, 0x00, 0x00, 'W', 'E', 'B', 'P'};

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

    private MessageSafetyService safetyService;
    private ConversationRetentionService retentionService;
    private MessageServiceImpl service;
    private AtomicInteger idCounter;

    @BeforeEach
    void setUp() {
        idCounter = new AtomicInteger(1);
        safetyService = MessageSafetyService.createForTest(true, 3, 60L, 1000, true, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
        retentionService = new ConversationRetentionService(
                conversationRepository,
                messageRepository,
                bookingFacade,
                storagePort,
                7,
                24,
                Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
        );
        service = new MessageServiceImpl(
                bookingFacade,
                conversationRepository,
                messageRepository,
                adminAccessPolicyService,
                mongoTemplate,
                notificationService,
                safetyService,
                new NoOpModerationService(),
                Runnable::run,
                realTimeDeliveryService,
                listingService,
                providerVerificationFacade,
                profileModerationFacade,
                userInternalService,
                storagePort,
                new ChatAttachmentValidator(ChatAttachmentValidator.DEFAULT_MAX_FILE_BYTES),
                retentionService
        );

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
        when(conversationRepository.save(any(Conversation.class))).thenAnswer(invocation -> {
            Conversation c = invocation.getArgument(0);
            if (c.getId() == null) {
                c.setId("conv-" + idCounter.getAndIncrement());
            }
            return c;
        });
        when(messageRepository.save(any(Message.class))).thenAnswer(invocation -> {
            Message m = invocation.getArgument(0);
            if (m.getId() == null) {
                m.setId("msg-" + idCounter.getAndIncrement());
            }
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
    void lookupPreBookingReturnsFalseWithoutCreatingConversation() {
        ConversationLookupResponse result = service.lookupExistingConversation(LISTING_ID, null);

        assertThat(result.exists()).isFalse();
        assertThat(result.conversation()).isNull();
        verify(conversationRepository, never()).save(any(Conversation.class));
        verify(messageRepository, never()).save(any(Message.class));
    }

    @Test
    void firstListingMessageCreatesConversationWith7DayExpiryAndMasksContacts() {
        Instant beforeStart = Instant.now();
        StartConversationResponse created = service.startConversation(
                new StartConversationRequest(null, LISTING_ID, null, "Call me on 0771234567"));
        Instant afterStart = Instant.now();

        assertThat(created.conversation().listingId()).isEqualTo(LISTING_ID);
        assertThat(created.conversation().providerId()).isEqualTo(PROVIDER_ID);
        assertThat(created.conversation().bookingId()).isNull();
        assertThat(created.conversation().expiresAt())
                .isBetween(beforeStart.plus(Duration.ofDays(7)), afterStart.plus(Duration.ofDays(7)));
        assertThat(created.conversation().contactVisible()).isFalse();
        assertThat(created.message().body()).isEqualTo("Call me on [contact hidden]");

        ArgumentCaptor<Conversation> convCaptor = ArgumentCaptor.forClass(Conversation.class);
        verify(conversationRepository, org.mockito.Mockito.atLeastOnce()).save(convCaptor.capture());
        assertThat(convCaptor.getValue().getChatKey()).isEqualTo("listing:listing-1:cust-1:prov-1");
        verify(realTimeDeliveryService).pushMessage(eq(PROVIDER_ID), any(RealTimeMessagePayload.class));
    }

    @Test
    void repeatedStartReusesExistingListingConversationInsteadOfDuplicating() {
        Conversation existing = new Conversation();
        existing.setId("conv-existing");
        existing.setChatKey("listing:listing-1:cust-1:prov-1");
        existing.setListingId(LISTING_ID);
        existing.setCustomerId(CUSTOMER_ID);
        existing.setProviderId(PROVIDER_ID);
        when(conversationRepository.findByChatKey("listing:listing-1:cust-1:prov-1")).thenReturn(Optional.of(existing));

        StartConversationResponse response = service.startConversation(
                new StartConversationRequest(null, LISTING_ID, null, "Follow-up question"));

        assertThat(response.conversation().id()).isEqualTo("conv-existing");
        assertThat(response.message().conversationId()).isEqualTo("conv-existing");
    }

    @Test
    void providerCannotStartConversationFromListingOrProviderProfile() {
        loginAs(PROVIDER_ID, Role.PROVIDER);

        assertThatThrownBy(() -> service.startConversation(
                new StartConversationRequest(null, LISTING_ID, null, "Hi")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.startConversation(
                new StartConversationRequest(null, null, "other-prov", "Hi")))
                .isInstanceOf(AccessDeniedException.class);
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void unapprovedProviderCannotBeMessagedBeforeBooking() {
        when(providerVerificationFacade.isApprovedProvider(PROVIDER_ID)).thenReturn(false);

        assertThatThrownBy(() -> service.startConversation(
                new StartConversationRequest(null, LISTING_ID, null, "Hi")))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.FORBIDDEN);
                    assertThat(api.getErrorCode()).isEqualTo("PROVIDER_NOT_APPROVED");
                });
        verify(conversationRepository, never()).save(any());
    }

    @Test
    void linkBookingLinksEarlierListingConversationAndInsertsMarkerIdempotently() {
        Conversation listingConv = new Conversation();
        listingConv.setId("conv-pre");
        listingConv.setChatKey("listing:listing-1:cust-1:prov-1");
        listingConv.setListingId(LISTING_ID);
        listingConv.setCustomerId(CUSTOMER_ID);
        listingConv.setProviderId(PROVIDER_ID);
        listingConv.setExpiresAt(FIXED_NOW.plusSeconds(86400));

        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.empty(), Optional.of(listingConv));
        when(conversationRepository.findByChatKey("listing:listing-1:cust-1:prov-1")).thenReturn(Optional.of(listingConv));
        when(messageRepository.existsByConversationIdAndTypeAndBody("conv-pre", MessageType.SYSTEM, "Booking created"))
                .thenReturn(false);

        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);

        assertThat(listingConv.getBookingId()).isEqualTo(BOOKING_ID);
        assertThat(listingConv.getChatKey()).isEqualTo(BOOKING_ID);
        assertThat(listingConv.getExpiresAt()).isNull();

        ArgumentCaptor<Message> markerCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository).save(markerCaptor.capture());
        assertThat(markerCaptor.getValue().getType()).isEqualTo(MessageType.SYSTEM);
        assertThat(markerCaptor.getValue().getBody()).isEqualTo("Booking created");
        verify(realTimeDeliveryService).pushMessage(eq(CUSTOMER_ID), any(RealTimeMessagePayload.class));
        verify(realTimeDeliveryService).pushMessage(eq(PROVIDER_ID), any(RealTimeMessagePayload.class));

        // Second call (e.g. duplicate event or retry) does not insert a duplicate marker.
        when(messageRepository.existsByConversationIdAndTypeAndBody("conv-pre", MessageType.SYSTEM, "Booking created"))
                .thenReturn(true);
        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);
        verify(messageRepository, org.mockito.Mockito.times(1)).save(any(Message.class));
    }

    @Test
    void linkBookingRecoversMissingMarkerOnRetryAfterPartialConversion() {
        Conversation existing = new Conversation();
        existing.setId("conv-partial");
        existing.setChatKey(BOOKING_ID);
        existing.setBookingId(BOOKING_ID);
        existing.setListingId(LISTING_ID);
        existing.setCustomerId(CUSTOMER_ID);
        existing.setProviderId(PROVIDER_ID);
        existing.setLinkedToBookingAt(FIXED_NOW.minusSeconds(60));
        existing.setExpiresAt(null);

        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(existing));
        when(messageRepository.existsByConversationIdAndTypeAndBody("conv-partial", MessageType.SYSTEM, "Booking created"))
                .thenReturn(false);

        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);

        ArgumentCaptor<Message> markerCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository).save(markerCaptor.capture());
        assertThat(markerCaptor.getValue().getType()).isEqualTo(MessageType.SYSTEM);
        assertThat(markerCaptor.getValue().getBody()).isEqualTo("Booking created");
        verify(realTimeDeliveryService).pushMessage(eq(CUSTOMER_ID), any(RealTimeMessagePayload.class));
        verify(realTimeDeliveryService).pushMessage(eq(PROVIDER_ID), any(RealTimeMessagePayload.class));
    }

    @Test
    void validJpegPngAndWebpAttachmentsUploadAndAppearInRestAndRealtime() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        for (byte[][] sample : new byte[][][]{
                {VALID_JPEG, "image/jpeg".getBytes()},
                {VALID_PNG, "image/png".getBytes()},
                {VALID_WEBP, "image/webp".getBytes()}
        }) {
            String mime = new String(sample[1]);
            MockMultipartFile file = new MockMultipartFile("file", "photo.img", mime, sample[0]);
            MessageResponse res = service.sendMessageWithAttachment(BOOKING_ID, "See attached", file);
            assertThat(res.attachments()).hasSize(1);
            assertThat(res.attachments().get(0).url()).startsWith("/api/v1/messages/");
        }
        verify(realTimeDeliveryService, org.mockito.Mockito.times(3))
                .pushMessage(eq(PROVIDER_ID), argThat(payload -> payload.attachments().size() == 1));
    }

    @Test
    void rejectsSpoofedMagicBytesOversizeFilesAndNonParticipantsBeforeUploading() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.PENDING_PROVIDER, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        // Non-participant blocked before attachment validation or storage
        loginAs("stranger", Role.CUSTOMER);
        MockMultipartFile badFile = new MockMultipartFile("file", "bad.txt", "text/plain", "hello".getBytes());
        assertThatThrownBy(() -> service.sendMessageWithAttachment(BOOKING_ID, "hi", badFile))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(storagePort);

        // Authenticated participant sending spoofed JPEG with PNG bytes
        loginAs(CUSTOMER_ID, Role.CUSTOMER);
        MockMultipartFile spoofed = new MockMultipartFile("file", "fake.jpg", "image/jpeg", VALID_PNG);
        assertThatThrownBy(() -> service.sendMessageWithAttachment(BOOKING_ID, "", spoofed))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("UNSUPPORTED_ATTACHMENT_TYPE"));

        // Exceeds 5 MB limit
        byte[] oversize = new byte[(5 * 1024 * 1024) + 1];
        System.arraycopy(VALID_JPEG, 0, oversize, 0, VALID_JPEG.length);
        MockMultipartFile tooBig = new MockMultipartFile("file", "huge.jpg", "image/jpeg", oversize);
        assertThatThrownBy(() -> service.sendMessageWithAttachment(BOOKING_ID, "", tooBig))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getErrorCode()).isEqualTo("ATTACHMENT_TOO_LARGE"));
        verify(storagePort, never()).store(anyString(), any(), any());
    }

    @Test
    void storageOutageFailsAttachmentCleanlyWithoutBreakingTextMessages() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.PENDING_PROVIDER, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);
        when(storagePort.isAvailable()).thenReturn(false);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", VALID_JPEG);
        assertThatThrownBy(() -> service.sendMessageWithAttachment(BOOKING_ID, "caption", file))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> assertThat(((ApiException) ex).getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        MessageResponse textResult = service.sendMessage(BOOKING_ID, "Still works");
        assertThat(textResult.body()).isEqualTo("Still works");
    }

    @Test
    void dbFailureAfterStorageUploadDeletesOrphanedAttachmentBestEffort() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.PENDING_PROVIDER, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);
        doThrow(new RuntimeException("db down")).when(messageRepository).save(any(Message.class));

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", VALID_JPEG);
        assertThatThrownBy(() -> service.sendMessageWithAttachment(BOOKING_ID, "hi", file))
                .isInstanceOf(RuntimeException.class);
        verify(storagePort).deleteBestEffort("localserve/messaging/x");
    }

    @Test
    void hiddenMessagesStripAttachmentsForParticipantsWhileMediatorsStillSeeMetadata() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.DISPUTED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);
        Conversation conv = new Conversation();
        conv.setId("conv-1");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conv));

        Message hidden = new Message();
        hidden.setId("m-hidden");
        hidden.setConversationId("conv-1");
        hidden.setSenderId(PROVIDER_ID);
        hidden.setBody("Secret photo");
        hidden.setStatus(MessageStatus.HIDDEN);
        hidden.setAttachments(List.of(new MessageAttachment(
                "att-1", "https://res.cloudinary.com/demo/a.png", "p-id", "a.png", "image/png", 1234)));
        when(messageRepository.findByConversationId(eq("conv-1"), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(hidden)));

        MessagePageResponse participantPage = service.listMessages(BOOKING_ID, 0, 20);
        assertThat(participantPage.content().get(0).body()).isNull();
        assertThat(participantPage.content().get(0).attachments()).isEmpty();

        ModerationMessagePageResponse mediatorPage = service.getChatHistoryForMediator(BOOKING_ID, 0, 20);
        assertThat(mediatorPage.content().get(0).attachments()).hasSize(1);
        assertThat(mediatorPage.content().get(0).attachments().get(0).fileName()).isEqualTo("Image attachment.png");
    }

    @Test
    void conversationListEnrichesParticipantNameMaskedPreviewAndListingContext() {
        Conversation conv = new Conversation();
        conv.setId("conv-1");
        conv.setListingId(LISTING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        conv.setUpdatedAt(FIXED_NOW);
        conv.setLastMessageAt(FIXED_NOW);

        Message lastMsg = new Message();
        lastMsg.setId("m-1");
        lastMsg.setConversationId("conv-1");
        lastMsg.setSenderId(PROVIDER_ID);
        lastMsg.setBody("Reach me on 0779876543");
        lastMsg.setStatus(MessageStatus.VISIBLE);

        when(conversationRepository.findByCustomerIdOrProviderId(eq(CUSTOMER_ID), eq(CUSTOMER_ID), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(conv)));
        when(messageRepository.findTopByConversationIdOrderByCreatedAtDescIdDesc("conv-1"))
                .thenReturn(Optional.of(lastMsg));
        when(listingService.getListingsByIds(any())).thenReturn(List.of(activeListing(LISTING_ID, PROVIDER_ID, "AC Repair")));

        ConversationPageResponse page = service.listConversations(0, 10);
        assertThat(page.content()).hasSize(1);
        assertThat(page.content().get(0).otherParticipantName()).isEqualTo("Kusal Silva");
        assertThat(page.content().get(0).contextLabel()).isEqualTo("AC Repair");
        assertThat(page.content().get(0).lastMessagePreview()).isEqualTo("Reach me on [contact hidden]");
    }

    @Test
    void missingListingReturns404() {
        when(listingService.getListingById("missing"))
                .thenThrow(new ResourceNotFoundException("LISTING_NOT_FOUND", "Listing not found"));

        assertThatThrownBy(() -> service.startConversation(
                new StartConversationRequest(null, "missing", null, "Hello")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void sendMessageRejectsActiveCleanupClaim() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        Conversation conv = new Conversation();
        conv.setId("conv-claimed");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        conv.setCleanupState(ConversationCleanupState.CLAIMED);
        conv.setCleanupClaimedAt(FIXED_NOW.minusSeconds(120));
        conv.setExpiresAt(FIXED_NOW.minusSeconds(60));
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conv));

        Conversation released = new Conversation();
        released.setId("conv-claimed");
        released.setCleanupState(ConversationCleanupState.ACTIVE);
        released.setCleanupClaimedAt(null);
        released.setNextCleanupCheckAt(null);
        released.setExpiresAt(FIXED_NOW.plusSeconds(86400));
        released.setUpdatedAt(FIXED_NOW);
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(null);

        assertThatThrownBy(() -> service.sendMessage(BOOKING_ID, "hello after claim"))
                .isInstanceOf(com.gamagerecruiters.marketplace.common.exception.ResourceConflictException.class);

        assertThat(conv.getCleanupState())
                .isEqualTo(ConversationCleanupState.CLAIMED);
        assertThat(conv.getCleanupClaimedAt()).isNotNull();

        verify(messageRepository, never()).save(any(Message.class));
    }

    @Test
    void sendMessageWithActiveConversationRunsAtomicCheckButLeavesStateUntouched() {
        BookingParticipants bp = new BookingParticipants(
                BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID, BookingStatus.CONFIRMED, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(bp);

        Conversation conv = new Conversation();
        conv.setId("conv-active");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        conv.setCleanupState(ConversationCleanupState.ACTIVE);
        conv.setExpiresAt(FIXED_NOW.plusSeconds(3600));
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conv));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(conv);

        MessageResponse response = service.sendMessage(BOOKING_ID, "hello active");

        assertThat(response.body()).isEqualTo("hello active");
        assertThat(conv.getCleanupState()).isEqualTo(ConversationCleanupState.ACTIVE);
        assertThat(conv.getExpiresAt()).isEqualTo(FIXED_NOW.plusSeconds(3600));
        verify(mongoTemplate, org.mockito.Mockito.atLeastOnce()).findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class));
    }

    @Test
    void hideMessageRejectsActiveCleanupClaim() {
        loginAs("mod-1", Role.MODERATOR);

        Conversation conv = new Conversation();
        conv.setId("conv-hide-claimed");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        conv.setCleanupState(ConversationCleanupState.CLAIMED);
        conv.setCleanupClaimedAt(FIXED_NOW.minusSeconds(120));
        conv.setExpiresAt(FIXED_NOW.minusSeconds(60));

        Message message = new Message();
        message.setId("msg-hide");
        message.setConversationId("conv-hide-claimed");
        message.setSenderId(CUSTOMER_ID);
        message.setBody("hide me");
        message.setStatus(MessageStatus.VISIBLE);
        message.setVersion(0L);
        message.setCreatedAt(FIXED_NOW);

        Conversation released = new Conversation();
        released.setId("conv-hide-claimed");
        released.setCleanupState(ConversationCleanupState.ACTIVE);
        released.setCleanupClaimedAt(null);
        released.setNextCleanupCheckAt(null);
        released.setExpiresAt(FIXED_NOW.plusSeconds(86400));
        released.setUpdatedAt(FIXED_NOW);

        when(messageRepository.findById("msg-hide")).thenReturn(Optional.of(message));
        when(conversationRepository.findById("conv-hide-claimed")).thenReturn(Optional.of(conv));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(null);
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.hideMessage("msg-hide", "mod-1", "policy violation"))
                .isInstanceOf(com.gamagerecruiters.marketplace.common.exception.ResourceConflictException.class);

        assertThat(conv.getCleanupState())
                .isEqualTo(ConversationCleanupState.CLAIMED);
        assertThat(conv.getCleanupClaimedAt()).isNotNull();

        verify(messageRepository, never()).save(any(Message.class));
    }

    @Test
    void linkBookingRejectsActiveCleanupClaim() {
        Conversation listingConv = new Conversation();
        listingConv.setId("conv-pre-claimed");
        listingConv.setChatKey("listing:listing-1:cust-1:prov-1");
        listingConv.setListingId(LISTING_ID);
        listingConv.setCustomerId(CUSTOMER_ID);
        listingConv.setProviderId(PROVIDER_ID);
        listingConv.setCleanupState(ConversationCleanupState.CLAIMED);
        listingConv.setCleanupClaimedAt(FIXED_NOW.minusSeconds(120));
        listingConv.setExpiresAt(FIXED_NOW.minusSeconds(60));

        Conversation released = new Conversation();
        released.setId("conv-pre-claimed");
        released.setCleanupState(ConversationCleanupState.ACTIVE);
        released.setCleanupClaimedAt(null);
        released.setNextCleanupCheckAt(null);
        released.setExpiresAt(FIXED_NOW.plusSeconds(86400));
        released.setUpdatedAt(FIXED_NOW);

        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.empty());
        when(conversationRepository.findByChatKey("listing:listing-1:cust-1:prov-1"))
                .thenReturn(Optional.of(listingConv));
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(null);
        when(messageRepository.existsByConversationIdAndTypeAndBody(
                "conv-pre-claimed", MessageType.SYSTEM, "Booking created")).thenReturn(true);

        assertThatThrownBy(() -> service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID))
                .isInstanceOf(com.gamagerecruiters.marketplace.common.exception.ResourceConflictException.class);

        assertThat(listingConv.getCleanupState())
                .isEqualTo(ConversationCleanupState.CLAIMED);
        assertThat(listingConv.getCleanupClaimedAt()).isNotNull();

        verify(conversationRepository, never()).save(any(Conversation.class));
    }

    @Test
    void recordBookingCompletedRejectsActiveCleanupClaim() {
        Conversation conv = new Conversation();
        conv.setId("conv-completed-claimed");
        conv.setBookingId(BOOKING_ID);
        conv.setChatKey(BOOKING_ID);
        conv.setCustomerId(CUSTOMER_ID);
        conv.setProviderId(PROVIDER_ID);
        conv.setCleanupState(ConversationCleanupState.CLAIMED);
        conv.setCleanupClaimedAt(FIXED_NOW.minusSeconds(120));
        conv.setExpiresAt(FIXED_NOW.minusSeconds(60));

        Conversation released = new Conversation();
        released.setId("conv-completed-claimed");
        released.setCleanupState(ConversationCleanupState.ACTIVE);
        released.setCleanupClaimedAt(null);
        released.setNextCleanupCheckAt(null);
        released.setExpiresAt(FIXED_NOW.plusSeconds(86400));
        released.setUpdatedAt(FIXED_NOW);

        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conv));
        when(messageRepository.existsByConversationIdAndFlaggedTrue("conv-completed-claimed")).thenReturn(false);
        when(messageRepository.existsByConversationIdAndStatus("conv-completed-claimed", MessageStatus.HIDDEN))
                .thenReturn(false);
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Conversation.class)))
                .thenReturn(null);

        assertThatThrownBy(() -> service.recordBookingCompleted(BOOKING_ID, FIXED_NOW))
                .isInstanceOf(com.gamagerecruiters.marketplace.common.exception.ResourceConflictException.class);

        assertThat(conv.getCleanupState())
                .isEqualTo(ConversationCleanupState.CLAIMED);
        assertThat(conv.getCleanupClaimedAt()).isNotNull();

        verify(conversationRepository, never()).save(any(Conversation.class));
    }

    private static ListingResponse activeListing(String id, String providerId, String title) {
        return new ListingResponse(
                id, providerId, "cat-1", "Plumbing", null, title, "Description",
                PricingModel.FIXED, BigDecimal.valueOf(2500), 60, ExecutionModel.ON_SITE,
                "Colombo", "Colombo", null, 10, List.of("Colombo"), List.of(), null, List.of(),
                ListingStatus.ACTIVE, true, true, 0, List.of(), null, null,
                4.8, 12, 1L, FIXED_NOW, FIXED_NOW
        );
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
