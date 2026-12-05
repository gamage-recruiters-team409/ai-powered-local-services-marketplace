package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MessageServiceRealTimeTest {

    private static final String BOOKING_ID = "b-1";
    private static final String CUSTOMER_ID = "c-1";
    private static final String PROVIDER_ID = "p-1";
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock
    private BookingFacade bookingFacade;

    @Mock
    private ConversationRepository conversationRepository;

    @Mock
    private MessageRepository messageRepository;

    @Mock
    private AdminAccessPolicyService adminAccessPolicyService;

    @Mock
    private MongoTemplate mongoTemplate;

    @Mock
    private NotificationService notificationService;

    @Mock
    private ModerationService moderationService;

    @Mock
    private RealTimeDeliveryService realTimeDeliveryService;

    private MessageServiceImpl service;
    private BookingParticipants participants;

    @BeforeEach
    void setUp() {

        // Simulate a successful conditional conversation lifecycle update.
        org.mockito.Mockito.lenient().when(mongoTemplate.findAndModify(
                org.mockito.ArgumentMatchers.any(org.springframework.data.mongodb.core.query.Query.class),
                org.mockito.ArgumentMatchers.any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(Conversation.class)))
                .thenAnswer(invocation -> new Conversation());

        MessageSafetyService safetyService = MessageSafetyService.createForTest(
                false, 20, 60L, 1000, false, Clock.fixed(NOW, ZoneOffset.UTC));
        service = new MessageServiceImpl(
                bookingFacade,
                conversationRepository,
                messageRepository,
                adminAccessPolicyService,
                mongoTemplate,
                notificationService,
                safetyService,
                moderationService,
                Runnable::run,
                realTimeDeliveryService
        );
        participants = new BookingParticipants(
                BOOKING_ID, null, "listing-1", CUSTOMER_ID, PROVIDER_ID, BookingStatus.PENDING_PROVIDER, null, null);
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenAnswer(inv -> participants);

        Conversation conversation = new Conversation();
        conversation.setId("conv-1");
        conversation.setBookingId(BOOKING_ID);
        conversation.setChatKey(BOOKING_ID);
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(conversation));
        when(messageRepository.save(any(Message.class))).thenAnswer(inv -> {
            Message m = inv.getArgument(0);
            m.setId("msg-1");
            return m;
        });
        loginAs(CUSTOMER_ID, Role.CUSTOMER);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        SecurityContextHolder.clearContext();
    }

    @Test
    void sendMessagePushesMaskedMessageToOtherParticipantBeforeConfirmation() {
        MessageResponse response = service.sendMessage(BOOKING_ID, "Call me on 0771234567");

        ArgumentCaptor<RealTimeMessagePayload> payloadCaptor = ArgumentCaptor.forClass(RealTimeMessagePayload.class);
        verify(realTimeDeliveryService).pushMessage(eq(PROVIDER_ID), payloadCaptor.capture());
        RealTimeMessagePayload pushed = payloadCaptor.getValue();
        assertThat(pushed.id()).isEqualTo("msg-1");
        assertThat(pushed.conversationId()).isEqualTo("conv-1");
        assertThat(pushed.bookingId()).isEqualTo(BOOKING_ID);
        assertThat(pushed.senderId()).isEqualTo(CUSTOMER_ID);
        assertThat(pushed.body()).isEqualTo("Call me on [contact hidden]");
        assertThat(response.body()).isEqualTo("Call me on [contact hidden]");
    }

    @Test
    void providerSendPushesToCustomerAndRevealsContactsWhenConfirmed() {
        loginAs(PROVIDER_ID, Role.PROVIDER);
        participants = new BookingParticipants(
                BOOKING_ID, null, "listing-1", CUSTOMER_ID, PROVIDER_ID, BookingStatus.CONFIRMED, null, null);

        service.sendMessage(BOOKING_ID, "Call 0771234567");

        ArgumentCaptor<RealTimeMessagePayload> payloadCaptor = ArgumentCaptor.forClass(RealTimeMessagePayload.class);
        verify(realTimeDeliveryService).pushMessage(eq(CUSTOMER_ID), payloadCaptor.capture());
        assertThat(payloadCaptor.getValue().body()).isEqualTo("Call 0771234567");
    }

    @Test
    void transactionalSendPushesOnlyAfterCommitAndNeverOnRollback() {
        TransactionSynchronizationManager.initSynchronization();
        service.sendMessage(BOOKING_ID, "Commit test");
        verify(realTimeDeliveryService, never()).pushMessage(anyString(), any());

        TransactionSynchronizationUtils.triggerAfterCommit();
        verify(realTimeDeliveryService).pushMessage(eq(PROVIDER_ID), any());
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void realTimePushFailureDoesNotBreakMessageSend() {
        doThrow(new RuntimeException("ws failure"))
                .when(realTimeDeliveryService).pushMessage(anyString(), any());

        MessageResponse response = service.sendMessage(BOOKING_ID, "Still works");

        assertThat(response.id()).isEqualTo("msg-1");
        assertThat(response.body()).isEqualTo("Still works");
    }

    @Test
    void hiddenMessageConversionAlwaysStripsBody() {
        MessageResponse hidden = new MessageResponse("msg-h", "conv-1", CUSTOMER_ID, "raw secret", MessageStatus.HIDDEN, NOW);
        RealTimeMessagePayload payload = RealTimeMessagePayload.from(hidden, BOOKING_ID);

        assertThat(payload.status()).isEqualTo(MessageStatus.HIDDEN);
        assertThat(payload.body()).isNull();
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
