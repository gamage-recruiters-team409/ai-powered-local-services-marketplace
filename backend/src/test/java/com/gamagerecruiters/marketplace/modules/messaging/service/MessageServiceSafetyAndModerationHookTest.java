package com.gamagerecruiters.marketplace.modules.messaging.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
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
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionSynchronizationUtils;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class MessageServiceSafetyAndModerationHookTest {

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

    private MessageSafetyService safetyService;
    private MessageServiceImpl service;

    @BeforeEach
    void setUp() {

        // Simulate a successful conditional conversation lifecycle update.
        org.mockito.Mockito.lenient().when(mongoTemplate.findAndModify(
                org.mockito.ArgumentMatchers.any(org.springframework.data.mongodb.core.query.Query.class),
                org.mockito.ArgumentMatchers.any(org.springframework.data.mongodb.core.query.Update.class),
                org.mockito.ArgumentMatchers.any(org.springframework.data.mongodb.core.FindAndModifyOptions.class),
                org.mockito.ArgumentMatchers.eq(Conversation.class)))
                .thenAnswer(invocation -> new Conversation());

        safetyService = MessageSafetyService.createForTest(true, 2, 60L, 1000, true, Clock.fixed(NOW, ZoneOffset.UTC));
        service = new MessageServiceImpl(
                bookingFacade,
                conversationRepository,
                messageRepository,
                adminAccessPolicyService,
                mongoTemplate,
                notificationService,
                safetyService,
                moderationService,
                Runnable::run
        );
        when(bookingFacade.getBookingParticipants(BOOKING_ID)).thenReturn(
                new BookingParticipants(BOOKING_ID, null, "listing-1", CUSTOMER_ID, PROVIDER_ID,
                        BookingStatus.PENDING_PROVIDER, null, null));
        Conversation existing = new Conversation();
        existing.setId("conv-1");
        existing.setBookingId(BOOKING_ID);
        existing.setChatKey(BOOKING_ID);
        when(conversationRepository.findByChatKey(BOOKING_ID)).thenReturn(Optional.of(existing));
        when(messageRepository.save(any(Message.class))).thenAnswer(invocation -> {
            Message msg = invocation.getArgument(0);
            if (msg.getId() == null) {
                msg.setId("msg-1");
                msg.setVersion(0L);
            }
            return msg;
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
    void sendMessageStillSucceedsWhenScoreMessageThrows() {
        doThrow(new RuntimeException("AI-004 unavailable")).when(moderationService).scoreMessage(anyString());

        MessageResponse response = service.sendMessage(BOOKING_ID, "Hello provider");

        assertThat(response.id()).isEqualTo("msg-1");
        verify(moderationService).scoreMessage("msg-1");
    }

    @Test
    void scoreMessageIsCalledAfterSaveAndAfterTransactionCommit() {
        TransactionSynchronizationManager.initSynchronization();

        service.sendMessage(BOOKING_ID, "Checking commit order");

        verify(messageRepository).save(any(Message.class));
        verify(moderationService, never()).scoreMessage(anyString());

        TransactionSynchronizationUtils.triggerAfterCommit();

        InOrder order = inOrder(messageRepository, moderationService);
        order.verify(messageRepository).save(any(Message.class));
        order.verify(moderationService).scoreMessage("msg-1");
    }

    @Test
    void getMessageForModerationExposesTextAndRequiredFields() {
        loginAs("mod-1", Role.MODERATOR);
        Message message = new Message();
        message.setId("msg-9");
        message.setConversationId("conv-1");
        message.setSenderId(CUSTOMER_ID);
        message.setBody("Original unmasked body");
        message.setStatus(MessageStatus.VISIBLE);
        message.setFlagged(true);
        message.setFlagSource(FlagSource.AI);
        message.setCreatedAt(NOW);
        when(messageRepository.findById("msg-9")).thenReturn(Optional.of(message));
        Conversation conv = new Conversation();
        conv.setId("conv-1");
        conv.setBookingId(BOOKING_ID);
        conv.setListingId("listing-1");
        when(conversationRepository.findById("conv-1")).thenReturn(Optional.of(conv));

        ModerationMessageResponse mod = service.getMessageForModeration("msg-9");

        assertThat(mod.text()).isEqualTo("Original unmasked body");
        assertThat(mod.body()).isEqualTo("Original unmasked body");
        assertThat(mod.senderId()).isEqualTo(CUSTOMER_ID);
        assertThat(mod.conversationId()).isEqualTo("conv-1");
        assertThat(mod.status()).isEqualTo(MessageStatus.VISIBLE);
        assertThat(mod.flagSource()).isEqualTo(FlagSource.AI);
    }

    @Test
    void sendMessageRejectsRateLimitExceededWith429BeforeSaving() {
        service.sendMessage(BOOKING_ID, "First");
        service.sendMessage(BOOKING_ID, "Second");

        assertThatThrownBy(() -> service.sendMessage(BOOKING_ID, "Third"))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException ex = (ApiException) error;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ex.getErrorCode()).isEqualTo("MESSAGE_RATE_LIMITED");
                    assertThat(ex.getMessage()).contains("retry after");
                });
    }

    @Test
    void sendMessageRejectsClearSpamWith422BeforeSavingAndDoesNotLogOrExposeBody() {
        String spamBody = "Buy now https://a.com https://b.com https://c.com https://d.com https://e.com";

        assertThatThrownBy(() -> service.sendMessage(BOOKING_ID, spamBody))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    ApiException ex = (ApiException) error;
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getErrorCode()).isEqualTo("MESSAGE_SPAM_EXCESSIVE_LINKS");
                    assertThat(ex.getMessage()).doesNotContain("https://a.com");
                });

        verify(messageRepository, never()).save(any(Message.class));
        verify(moderationService, never()).scoreMessage(anyString());
    }

    @Test
    void borderlineSpamIsSavedFlaggedWithSpamRuleInInitialWriteAndStillMasksContactsWhileUnconfirmed() {
        MessageResponse response = service.sendMessage(
                BOOKING_ID,
                "Call 0771234567 https://a.com https://b.com https://c.com"
        );

        assertThat(response.body()).isEqualTo("Call [contact hidden] https://a.com https://b.com https://c.com");
        assertThat(response.status()).isEqualTo(MessageStatus.VISIBLE);
        org.mockito.ArgumentCaptor<Message> savedCaptor = org.mockito.ArgumentCaptor.forClass(Message.class);
        verify(messageRepository, org.mockito.Mockito.times(1)).save(savedCaptor.capture());
        verify(messageRepository, never()).findById(anyString());
        Message saved = savedCaptor.getValue();
        assertThat(saved.isFlagged()).isTrue();
        assertThat(saved.getFlagSource()).isEqualTo(FlagSource.SPAM_RULE);
        assertThat(saved.getFlaggedAt()).isNotNull();
        assertThat(saved.getStatus()).isEqualTo(MessageStatus.VISIBLE);
    }

    private static void loginAs(String userId, Role role) {
        UserPrincipal principal = new UserPrincipal(userId, userId + "@test.local", role);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }
}
