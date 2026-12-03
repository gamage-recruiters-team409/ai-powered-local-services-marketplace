package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;

import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingEarningsEligibilityService;
import com.gamagerecruiters.marketplace.modules.payment.service.EarningsLedgerTransactionService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPenaltyRecoveryService;

/**
 * Verifies penalty persistence, recovery and rollback against
 * an isolated local MongoDB replica set.
 */
@Tag("integration")
@EnabledIfSystemProperty(named = "WP07_LOCAL_REPLICA_TESTS", matches = "(?i)true")
class ProviderPenaltyMongoIntegrationTest {

    private static final String DATABASE_PREFIX = "wp07_penalty_integration_";

    private static final String PROVIDER = "provider-1";
    private static final String CURRENCY = "LKR";

    private MongoClient client;
    private MongoTemplate template;
    private String databaseName;

    private EarningsLedgerRepository ledgerRepository;
    private ProviderEarningsStateRepository stateRepository;

    private EarningsLedgerTransactionService ledgerService;
    private BookingEarningsEligibilityService eligibilityService;
    private ProviderPenaltyRecoveryService recoveryService;

    @BeforeEach
    void setUp() {

        databaseName = DATABASE_PREFIX
                + UUID.randomUUID().toString().replace("-", "");

        client = MongoClients.create(
                "mongodb://127.0.0.1:27018/"
                        + "?replicaSet=wp07test"
                        + "&serverSelectionTimeoutMS=5000");

        template = new MongoTemplate(client, databaseName);

        template.createCollection(EarningsLedgerEntry.class);
        template.createCollection(ProviderEarningsState.class);

        template.getCollection(
                template.getCollectionName(EarningsLedgerEntry.class))
                .createIndex(
                        Indexes.ascending("eventKey"),
                        new IndexOptions().unique(true));

        MongoRepositoryFactory factory = new MongoRepositoryFactory(template);

        ledgerRepository = factory.getRepository(
                EarningsLedgerRepository.class);

        stateRepository = factory.getRepository(
                ProviderEarningsStateRepository.class);

        MongoTransactionManager transactionManager = new MongoTransactionManager(
                template.getMongoDatabaseFactory());

        ledgerService = new EarningsLedgerTransactionService(
                ledgerRepository,
                stateRepository,
                template,
                transactionManager);

        eligibilityService = mock(BookingEarningsEligibilityService.class);

        recoveryService = new ProviderPenaltyRecoveryService(
                stateRepository,
                ledgerRepository,
                ledgerService,
                eligibilityService,
                transactionManager);
    }

    @AfterEach
    void tearDown() {

        if (client == null) {
            return;
        }

        try {
            if (databaseName != null
                    && databaseName.startsWith(DATABASE_PREFIX)) {

                client.getDatabase(databaseName).drop();
            }
        } finally {
            client.close();
        }
    }

    @Test
    void persistsPenaltyAssessmentAndOutstandingBalance() {

        append(
                "penalty-1",
                "cancelled-booking",
                "cancelled-payment",
                EarningsLedgerEventType.PENALTY_ASSESSED,
                "3000.00");

        assertMoney("3000.00", state().getOutstandingPenalty());
        assertMoney("0.00", state().getAvailable());

        assertEquals(1L, ledgerRepository.count());
        assertEquals(1L, state().getLastSequenceNumber());
    }

    @Test
    void recoversFullPenaltyFromEligibleAvailableEarnings() {

        seedAvailable("booking-1", "payment-1", "5000.00");
        assessPenalty("3000.00");

        eligible("booking-1", "payment-1", "5000.00");

        var result = recoveryService
                .recoverOutstandingPenalty(PROVIDER);

        assertMoney("3000.00", result.recoveredAmount());
        assertMoney("0.00", result.remainingPenalty());

        assertMoney("2000.00", state().getAvailable());
        assertMoney("0.00", state().getOutstandingPenalty());

        assertEquals(4L, ledgerRepository.count());
        assertEquals(4L, state().getLastSequenceNumber());
    }

    @Test
    void preservesOutstandingPenaltyWhenEarningsAreInsufficient() {

        seedAvailable("booking-1", "payment-1", "2000.00");
        assessPenalty("3000.00");

        eligible("booking-1", "payment-1", "2000.00");

        var result = recoveryService
                .recoverOutstandingPenalty(PROVIDER);

        assertMoney("2000.00", result.recoveredAmount());
        assertMoney("1000.00", result.remainingPenalty());

        assertMoney("0.00", state().getAvailable());
        assertMoney("1000.00", state().getOutstandingPenalty());

        assertEquals(4L, ledgerRepository.count());
    }

    @Test
    void repeatedRecoveryDoesNotDeductPenaltyTwice() {

        seedAvailable("booking-1", "payment-1", "5000.00");
        assessPenalty("3000.00");

        eligible("booking-1", "payment-1", "5000.00");

        recoveryService.recoverOutstandingPenalty(PROVIDER);

        var repeated = recoveryService
                .recoverOutstandingPenalty(PROVIDER);

        assertMoney("0.00", repeated.recoveredAmount());
        assertMoney("0.00", repeated.remainingPenalty());

        assertMoney("2000.00", state().getAvailable());
        assertEquals(4L, ledgerRepository.count());
    }

    @Test
    void doesNotRecoverIneligibleAvailableEarnings() {

        seedAvailable("booking-1", "payment-1", "5000.00");
        assessPenalty("3000.00");

        var result = recoveryService
                .recoverOutstandingPenalty(PROVIDER);

        assertMoney("0.00", result.recoveredAmount());
        assertMoney("3000.00", result.remainingPenalty());

        assertMoney("5000.00", state().getAvailable());
        assertEquals(3L, ledgerRepository.count());
    }

    @Test
    void rollsBackEarlierRecoveryWhenLaterAllocationFails() {

        seedAvailable("booking-1", "payment-1", "2000.00");
        seedAvailable("booking-2", "payment-2", "3000.00");

        assessPenalty("4000.00");

        eligible("booking-1", "payment-1", "2000.00");

        when(eligibilityService.calculateEligibleAvailable(
                eq(PROVIDER),
                eq(CURRENCY),
                eq("booking-2"),
                eq("payment-2"),
                anyList(),
                any(),
                any()))
                .thenThrow(new IllegalStateException(
                        "Simulated later allocation failure"));

        assertThrows(
                IllegalStateException.class,
                () -> recoveryService
                        .recoverOutstandingPenalty(PROVIDER));

        assertMoney("5000.00", state().getAvailable());
        assertMoney("4000.00", state().getOutstandingPenalty());

        assertEquals(5L, ledgerRepository.count());
        assertEquals(5L, state().getLastSequenceNumber());

        assertTrue(
                ledgerRepository
                        .findByProviderIdOrderByCreatedAtDesc(PROVIDER)
                        .stream()
                        .noneMatch(entry -> entry.getEventType() == EarningsLedgerEventType.PENALTY_RECOVERED));
    }

    @Test
    void rejectsPayoutReservationWhilePenaltyRemainsOutstanding() {

        seedAvailable("booking-1", "payment-1", "5000.00");
        assessPenalty("3000.00");

        assertThrows(
                IllegalStateException.class,
                () -> append(
                        "payout-reserve-1",
                        "booking-1",
                        "payment-1",
                        EarningsLedgerEventType.PAYOUT_RESERVE,
                        "1000.00"));

        assertMoney("5000.00", state().getAvailable());
        assertMoney("3000.00", state().getOutstandingPenalty());

        assertEquals(3L, ledgerRepository.count());
        assertEquals(3L, state().getLastSequenceNumber());
    }

    private void seedAvailable(
            String bookingId,
            String paymentId,
            String amount) {

        append(
                "earning-pending:" + paymentId,
                bookingId,
                paymentId,
                EarningsLedgerEventType.EARNING_PENDING,
                amount);

        append(
                "earning-available:" + paymentId,
                bookingId,
                paymentId,
                EarningsLedgerEventType.EARNING_AVAILABLE,
                amount);
    }

    private void assessPenalty(String amount) {

        append(
                "cancellation-penalty:cancelled-booking",
                "cancelled-booking",
                "cancelled-payment",
                EarningsLedgerEventType.PENALTY_ASSESSED,
                amount);

        when(eligibilityService.calculateEligibleAvailable(
                anyString(),
                anyString(),
                anyString(),
                anyString(),
                anyList(),
                any(),
                any()))
                .thenReturn(BigDecimal.ZERO);
    }

    private void eligible(
            String bookingId,
            String paymentId,
            String amount) {

        when(eligibilityService.calculateEligibleAvailable(
                eq(PROVIDER),
                eq(CURRENCY),
                eq(bookingId),
                eq(paymentId),
                anyList(),
                any(),
                any()))
                .thenReturn(new BigDecimal(amount));
    }

    private EarningsLedgerEntry append(
            String key,
            String bookingId,
            String paymentId,
            EarningsLedgerEventType type,
            String amount) {

        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setEventKey(key);
        entry.setBookingId(bookingId);
        entry.setPaymentId(paymentId);
        entry.setProviderId(PROVIDER);
        entry.setCurrency(CURRENCY);
        entry.setEventType(type);
        entry.setAmount(new BigDecimal(amount));
        entry.setCreatedAt(Instant.now());

        entry.validate();

        return ledgerService.appendAtomically(entry);
    }

    private ProviderEarningsState state() {

        String id = new ProviderEarningsState(
                PROVIDER, CURRENCY).getId();

        return stateRepository.findById(id).orElseThrow();
    }

    private static void assertMoney(
            String expected,
            BigDecimal actual) {

        assertEquals(
                0,
                new BigDecimal(expected).compareTo(actual));
    }
}