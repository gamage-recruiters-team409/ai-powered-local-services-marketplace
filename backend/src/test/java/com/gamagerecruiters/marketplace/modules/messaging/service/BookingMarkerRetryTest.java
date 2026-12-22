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
import org.mockito.ArgumentCaptor;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import org.mockito.Mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.listing.domain.ExecutionModel;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.domain.PricingModel;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class BookingMarkerRetryTest {

    private static final String CUSTOMER_ID = "cust-1";
    private static final String PROVIDER_ID = "prov-1";
    private static final String LISTING_ID = "listing-1";
    private static final String BOOKING_ID = "booking-1";
    private static final Instant FIXED_NOW = Instant.parse("2026-12-03T10:00:00Z");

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
    void linkSucceedsMarkerInsertionFailsRetryCreatesMarkerRepeatedCallsLeaveOneMarker() {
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

        // First call: link succeeds, marker insertion fails (simulated by exception)
        java.util.concurrent.atomic.AtomicInteger saveCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            if (saveCalls.getAndIncrement() == 0) {
                throw new RuntimeException("DB write failed");
            }
            Message m = inv.getArgument(0);
            if (m.getId() == null) m.setId("msg-" + System.nanoTime());
            return m;
        });

        try {
            service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);
        } catch (RuntimeException expected) {
            // Marker insertion failed
        }

        // Verify conversation was linked
        assertThat(listingConv.getBookingId()).isEqualTo(BOOKING_ID);
        assertThat(listingConv.getChatKey()).isEqualTo(BOOKING_ID);

        // Reset mock to allow marker insertion on retry
        org.mockito.Mockito.reset(messageRepository);
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            if (m.getId() == null) m.setId("msg-" + System.nanoTime());
            return m;
        });
        when(messageRepository.existsByConversationIdAndTypeAndBody("conv-pre", MessageType.SYSTEM, "Booking created"))
                .thenReturn(false);

        // Retry: marker is created
        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);

        ArgumentCaptor<Message> markerCaptor = ArgumentCaptor.forClass(Message.class);
        verify(messageRepository, times(1)).save(markerCaptor.capture());
        assertThat(markerCaptor.getValue().getType()).isEqualTo(MessageType.SYSTEM);
        assertThat(markerCaptor.getValue().getBody()).isEqualTo("Booking created");

        // Third call: marker already exists, no duplicate
        when(messageRepository.existsByConversationIdAndTypeAndBody("conv-pre", MessageType.SYSTEM, "Booking created"))
                .thenReturn(true);
        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);

        verify(messageRepository, times(1)).save(any(Message.class));
    }

    @Test
    void ordinaryBookingConversationNeverGetsMarker() {
        Conversation existing = new Conversation();
        existing.setId("conv-booking");
        existing.setChatKey(BOOKING_ID);
        existing.setBookingId(BOOKING_ID);
        existing.setListingId(LISTING_ID);
        existing.setCustomerId(CUSTOMER_ID);
        existing.setProviderId(PROVIDER_ID);
        existing.setLinkedToBookingAt(null); // never converted from pre-booking
        existing.setExpiresAt(null);

        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(existing));

        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);

        // No marker should be inserted for ordinary booking conversation
        verify(messageRepository, never()).save(any(Message.class));
        verify(messageRepository, never()).existsByConversationIdAndTypeAndBody(anyString(), any(), anyString());
    }

    @Test
    void duplicateBookingCreatedMarkerInsertIsTreatedAsSuccess() {
        Conversation listingConv = new Conversation();
        listingConv.setId("conv-pre-dup");
        listingConv.setChatKey("listing:listing-1:cust-1:prov-1");
        listingConv.setListingId(LISTING_ID);
        listingConv.setCustomerId(CUSTOMER_ID);
        listingConv.setProviderId(PROVIDER_ID);
        listingConv.setExpiresAt(FIXED_NOW.plusSeconds(86400));

        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.empty(), Optional.of(listingConv));
        when(conversationRepository.findByChatKey("listing:listing-1:cust-1:prov-1")).thenReturn(Optional.of(listingConv));
        when(messageRepository.existsByConversationIdAndTypeAndBody("conv-pre-dup", MessageType.SYSTEM, "Booking created"))
                .thenReturn(false);
        when(messageRepository.save(any(Message.class))).thenThrow(new DuplicateKeyException("duplicate key"));

        service.linkBookingToConversation(BOOKING_ID, null, LISTING_ID, CUSTOMER_ID, PROVIDER_ID);

        assertThat(listingConv.getBookingId()).isEqualTo(BOOKING_ID);
        assertThat(listingConv.getChatKey()).isEqualTo(BOOKING_ID);
        verify(messageRepository).save(any(Message.class));
        verify(realTimeDeliveryService, never()).pushMessage(anyString(), any());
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
