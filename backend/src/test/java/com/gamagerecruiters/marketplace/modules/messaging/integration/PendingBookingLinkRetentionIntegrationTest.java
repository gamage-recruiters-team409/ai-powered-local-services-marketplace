package com.gamagerecruiters.marketplace.modules.messaging.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.springframework.beans.factory.BeanCreationException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingConversationSyncJob;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingConversationSyncJob.Outcome;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.messaging.service.BookingConversationLinkService;
import com.gamagerecruiters.marketplace.modules.messaging.service.ConversationRetentionService;

/**
 * WP05 ↔ WP06 end to end, real services and real MongoDB (nothing in messaging is mocked):
 * an expired pre-booking chat whose booking link failed is kept by retention cleanup while WP05 still has the link
 * pending, and the WP05 retry then links that same chat with exactly one "Booking created" marker.
 * Requires Docker; skip with -DSKIP_DOCKER_TESTS=true.
 */
@SpringBootTest(properties = "booking.conversation-sync.enabled=false")
@ActiveProfiles("integration-test")
@Tag("integration")
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
class PendingBookingLinkRetentionIntegrationTest {

    private static final String CUSTOMER = "cust-ret-1";
    private static final String PROVIDER = "prov-ret-1";
    private static final String LISTING = "lst-ret-1";
    private static final String MARKER = "Booking created";

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl();
        });
    }

    @BeforeAll
    static void startContainer() {
        if (!mongoDBContainer.isRunning()) {
            mongoDBContainer.start();
        }
    }

    @AfterAll
    static void stopContainer() {
        if (mongoDBContainer.isRunning()) {
            mongoDBContainer.stop();
        }
    }

    @Autowired
    private MongoTemplate mongoTemplate;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private MessageRepository messageRepository;

    @Autowired
    private ConversationRetentionService retentionService;

    @Autowired
    private BookingConversationLinkService linkService;

    @BeforeEach
    void cleanData() {
        mongoTemplate.remove(new Query(), Message.class);
        mongoTemplate.remove(new Query(), Conversation.class);
        mongoTemplate.remove(new Query(), Booking.class);
    }

    /** A customer's chat about the listing, started 8 days ago and past its 7-day pre-booking retention. */
    private Conversation expiredPreBookingChat(Instant now) {
        Conversation c = new Conversation();
        c.setChatKey("listing:" + LISTING + ":" + CUSTOMER + ":" + PROVIDER);
        c.setListingId(LISTING);
        c.setCustomerId(CUSTOMER);
        c.setProviderId(PROVIDER);
        c.setInitiationSource("LISTING");
        c.setCreatedAt(now.minus(Duration.ofDays(8)));
        c.setUpdatedAt(now.minus(Duration.ofDays(8)));
        c.setLastMessageAt(now.minus(Duration.ofDays(8)));
        c.setExpiresAt(now.minus(Duration.ofDays(1)));
        return conversationRepository.save(c);
    }

    /** A new booking as WP05 saves it: the chat link to hand over is stored with the booking itself. */
    private Booking bookingWithPendingLink(Instant now) {
        Booking b = new Booking();
        b.setRef("BK-RET-1");
        b.setCustomerId(CUSTOMER);
        b.setProviderId(PROVIDER);
        b.setListingId(LISTING);
        b.setSlotStart(now.plus(Duration.ofDays(2)));
        b.setSlotEnd(now.plus(Duration.ofDays(2)).plus(Duration.ofHours(2)));
        b.setDurationMinutes(120);
        b.setStatus(BookingStatus.PENDING_PROVIDER);
        b.setCreatedAt(now);
        b.setUpdatedAt(now);
        b.setTimeline(new ArrayList<>());
        b.setPriceSnapshot(new BookingPriceSnapshot("Cleaning", "cat-1", "FIXED", new BigDecimal("1000.00"),
                List.of(), new BigDecimal("1000.00"), "LKR", new BigDecimal("0.10"), 120, now));
        b.requestConversationLink(now);
        return mongoTemplate.insert(b);
    }

    private long markers(String conversationId) {
        return messageRepository.findByConversationId(conversationId).stream()
                .filter(m -> m.getType() == MessageType.SYSTEM && MARKER.equals(m.getBody()))
                .count();
    }

    @Test
    @DisplayName("Link failed → expired pre-booking chat kept by cleanup → WP05 retry links it with one marker")
    @SuppressWarnings("unchecked")
    void pendingLinkProtectsAndRecovers() {
        Instant now = Instant.now();
        Conversation chat = expiredPreBookingChat(now);
        Booking booking = bookingWithPendingLink(now);

        // Messaging is temporarily unavailable for the first hand-over, then back (real WP06 service).
        ObjectProvider<BookingConversationLinkService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenThrow(new BeanCreationException("messaging unavailable"))
                .thenReturn(linkService);
        BookingConversationSyncJob job = new BookingConversationSyncJob(mongoTemplate, provider, true);

        assertThat(job.syncNow(booking.getId())).isEqualTo(Outcome.FAILED);
        assertThat(mongoTemplate.findById(booking.getId(), Booking.class).getConversationLinkPending()).isTrue();

        // 1. Retention cleanup runs while the link is pending: the expired chat is NOT removed.
        retentionService.cleanupExpiredConversations(50);

        Conversation kept = conversationRepository.findById(chat.getId()).orElse(null);
        assertThat(kept).isNotNull();
        assertThat(kept.getBookingId()).isNull();
        assertThat(kept.getNextCleanupCheckAt()).isAfter(now);

        // 2. WP05 retry: the same chat is linked to the booking and leaves pre-booking retention.
        assertThat(job.syncNow(booking.getId())).isEqualTo(Outcome.DONE);

        Conversation linked = conversationRepository.findById(chat.getId()).orElseThrow();
        assertThat(linked.getBookingId()).isEqualTo(booking.getId());
        assertThat(linked.getChatKey()).isEqualTo(booking.getId());
        assertThat(linked.getLinkedToBookingAt()).isNotNull();
        assertThat(linked.getExpiresAt()).isNull();
        assertThat(markers(chat.getId())).isEqualTo(1);
        assertThat(mongoTemplate.findById(booking.getId(), Booking.class).hasConversationSyncPending()).isFalse();

        // 3. Repeated hand-over (a retry racing the job): no second link, no second marker.
        assertThat(job.syncNow(booking.getId())).isEqualTo(Outcome.NOTHING_TO_DO);
        linkService.linkBookingToConversation(booking.getId(), null, LISTING, CUSTOMER, PROVIDER);
        assertThat(markers(chat.getId())).isEqualTo(1);
        assertThat(conversationRepository.count()).isEqualTo(1);

        // 4. Cleanup again: the linked chat is no longer an expired pre-booking chat and stays.
        retentionService.cleanupExpiredConversations(50);
        assertThat(conversationRepository.findById(chat.getId())).isPresent();
    }

    @Test
    @DisplayName("No pending booking link → the expired pre-booking chat is removed as before")
    void withoutPendingLinkCleanupUnchanged() {
        Instant now = Instant.now();
        Conversation chat = expiredPreBookingChat(now);

        retentionService.cleanupExpiredConversations(50);

        assertThat(conversationRepository.findById(chat.getId())).isEmpty();
    }
}
