
package com.gamagerecruiters.marketplace.modules.payment.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.testcontainers.containers.MongoDBContainer;
import org.springframework.http.HttpStatus;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.repository.support.MongoRepositoryFactory;

import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoDatabase;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionLookup;
import com.gamagerecruiters.marketplace.modules.payment.config.PayoutProperties;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutStatementService;
import com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutStatementPdfService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutAllocationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingFinancialSnapshotService;
import com.gamagerecruiters.marketplace.modules.payment.service.BookingPayoutAllocationCalculator;
import com.gamagerecruiters.marketplace.modules.payment.service.EarningsLedgerService;
import com.gamagerecruiters.marketplace.modules.payment.service.PayoutTransactionService;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.PaymentStatus;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.ProviderEarningsState;
import com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.EarningsBalanceCalculator;
import com.gamagerecruiters.marketplace.modules.payment.service.EarningsLedgerTransactionService;

/**
 * Verifies payout reservation, rollback and idempotency using real MongoDB transactions.
 *
 * Uses an isolated MongoDB replica set through Testcontainers or an explicit
 * local test URI. Each test creates and removes its own temporary database.
 */
@Tag("integration")
class PayoutTransactionMongoIntegrationTest {

    private static MongoDBContainer mongo;

    private static String mongoUri;

    @BeforeAll
    static void startMongo() {
        mongoUri = System.getProperty("wp07.test.mongo.uri");

        if (mongoUri != null && !mongoUri.isBlank()) {
            if (!"mongodb://127.0.0.1:27018/?replicaSet=wp07test"
                    .equals(mongoUri)) {
                throw new IllegalArgumentException(
                        "Explicit payout test URI must target the local wp07test replica set");
            }
            return;
        }

        boolean skipDocker =
                Boolean.getBoolean("SKIP_DOCKER_TESTS")
                || "true".equalsIgnoreCase(
                        System.getenv("SKIP_DOCKER_TESTS"));

        Assumptions.assumeFalse(
                skipDocker,
                "Docker tests disabled and no explicit MongoDB test URI supplied");

        mongo = new MongoDBContainer("mongo:7.0");
        mongo.start();
        mongoUri = mongo.getReplicaSetUrl();
    }

    @AfterAll
    static void stopMongo() {
        if (mongo != null) {
            mongo.stop();
        }
    }

    @Test
    void successfulReservationRemainsIdempotentAfterMinimumIncrease() {

        String databaseName = "wp07_payout_policy_test_"
                + UUID.randomUUID().toString().replace("-", "");

        String providerId = "policy-test-provider";
        String bookingId = "booking-1";
        String paymentId = "payment-1";
        String requestKey = "original-policy-request";

        BigDecimal earnings = new BigDecimal("5000.00");
        BigDecimal requestedAmount = new BigDecimal("2500.00");

        Instant completedAt = Instant.now().minus(Duration.ofDays(5));

        try (MongoClient client = MongoClients.create(mongoUri)) {

            MongoDatabase database = client.getDatabase(databaseName);

            try {
                MongoTemplate template = new MongoTemplate(client, databaseName);

                template.createCollection("provider_payouts");
                template.createCollection("payout_allocations");
                template.createCollection("earnings_ledger");
                template.createCollection("provider_earnings_state");

                MongoRepositoryFactory factory =
                        new MongoRepositoryFactory(template);

                PayoutRepository payouts =
                        factory.getRepository(PayoutRepository.class);

                PayoutAllocationRepository allocations =
                        factory.getRepository(PayoutAllocationRepository.class);

                EarningsLedgerRepository ledger =
                        factory.getRepository(EarningsLedgerRepository.class);

                ProviderEarningsStateRepository states =
                        factory.getRepository(ProviderEarningsStateRepository.class);

                MongoTransactionManager transactionManager =
                        new MongoTransactionManager(
                                template.getMongoDatabaseFactory());

                EarningsLedgerTransactionService ledgerTransactions =
                        new EarningsLedgerTransactionService(
                                ledger, states, template, transactionManager);

                EarningsLedgerService ledgerService =
                        new EarningsLedgerService(ledger, ledgerTransactions);

                BookingPayoutAllocationCalculator calculator =
                        new BookingPayoutAllocationCalculator(
                                new EarningsBalanceCalculator());

                BookingFinancialSnapshotService snapshots =
                        mock(BookingFinancialSnapshotService.class);

                DisputePayoutHoldRepository holds =
                        mock(DisputePayoutHoldRepository.class);

                BookingFacade bookings = mock(BookingFacade.class);

                CompletionLookup completion = mock(CompletionLookup.class);

                when(snapshots.getSnapshot(bookingId)).thenReturn(
                        new BookingFinancialSnapshotService.FinancialSnapshot(
                                paymentId, bookingId, "customer-1",
                                providerId, "LKR", PaymentStatus.CAPTURED,
                                new BigDecimal("6000.00"),
                                new BigDecimal("1000.00"),
                                earnings, BigDecimal.ZERO));

                when(bookings.getBookingParticipants(bookingId)).thenReturn(
                        new BookingParticipants(
                                bookingId, null, "listing-1", "customer-1",
                                providerId, BookingStatus.COMPLETED,
                                completedAt.minus(Duration.ofHours(1)),
                                completedAt));

                when(completion.findConfirmedAt(bookingId))
                        .thenReturn(Optional.of(completedAt));

                when(holds.findByBookingId(bookingId))
                        .thenReturn(List.of());

                // Seed recognized earnings through the actual ledger service.
                ledgerService.appendEvent(policyTestEvent(
                        "policy-test-pending",
                        providerId, bookingId, paymentId,
                        EarningsLedgerEventType.EARNING_PENDING,
                        earnings, completedAt));

                ledgerService.appendEvent(policyTestEvent(
                        "policy-test-available",
                        providerId, bookingId, paymentId,
                        EarningsLedgerEventType.EARNING_AVAILABLE,
                        earnings, completedAt.plus(Duration.ofHours(72))));

                String stateId =
                        new ProviderEarningsState(providerId, "LKR").getId();

                ProviderEarningsState initialState =
                        states.findById(stateId).orElseThrow();

                assertEquals(0, earnings.compareTo(
                        initialState.getAvailable()));

                assertEquals(2L, ledger.count());

                PayoutTransactionService originalService =
                        new PayoutTransactionService(
                                payouts, allocations, ledger, ledgerService,
                                calculator, snapshots, holds, bookings,
                                completion, transactionManager,
                                new com.gamagerecruiters.marketplace.modules.payment.service.BookingEarningsEligibilityService(
                                        snapshots, bookings, completion, holds, calculator,
                                        mock(com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationEligibilityService.class)),
                                new PayoutProperties(requestedAmount), org.mockito.Mockito.mock(com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutEligibilityService.class));

                Payout original = originalService.reserve(
                        new Payout(requestKey, providerId,
                                requestedAmount, "LKR"));

                assertEquals(1L, payouts.count());
                assertEquals(1L, allocations.count());
                assertEquals(3L, ledger.count());

                Payout persisted =
                        payouts.findByRequestKey(requestKey).orElseThrow();

                assertEquals(original.getId(), persisted.getId());

                assertEquals(0, requestedAmount.compareTo(
                        persisted.getAmount()));

                var allocation = allocations.findAll().get(0);

                assertEquals(original.getId(), allocation.getPayoutId());
                assertEquals(bookingId, allocation.getBookingId());
                assertEquals(paymentId, allocation.getPaymentId());
                assertEquals(providerId, allocation.getProviderId());
                assertEquals("LKR", allocation.getCurrency());
                assertEquals(0, requestedAmount.compareTo(
                        allocation.getAmount()));

                var reserveEvent = ledger.findAll().stream()
                        .filter(entry -> entry.getEventType()
                                == EarningsLedgerEventType.PAYOUT_RESERVE)
                        .findFirst()
                        .orElseThrow();

                assertEquals(bookingId, reserveEvent.getBookingId());
                assertEquals(paymentId, reserveEvent.getPaymentId());
                assertEquals(providerId, reserveEvent.getProviderId());
                assertEquals("LKR", reserveEvent.getCurrency());
                assertEquals(0, requestedAmount.compareTo(
                        reserveEvent.getAmount()));

                ProviderEarningsState reservedState =
                        states.findById(stateId).orElseThrow();

                assertEquals(0, requestedAmount.compareTo(
                        reservedState.getAvailable()));

                assertEquals(0, requestedAmount.compareTo(
                        reservedState.getPayoutReserved()));

                // Simulate restarting the service with a higher minimum.
                PayoutTransactionService updatedService =
                        new PayoutTransactionService(
                                payouts, allocations, ledger, ledgerService,
                                calculator, snapshots, holds, bookings,
                                completion, transactionManager,
                                new com.gamagerecruiters.marketplace.modules.payment.service.BookingEarningsEligibilityService(
                                        snapshots, bookings, completion, holds, calculator,
                                        mock(com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationEligibilityService.class)),
                                new PayoutProperties(
                                        new BigDecimal("7500.00")), org.mockito.Mockito.mock(com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutEligibilityService.class));

                Payout recovered = updatedService.reserve(
                        new Payout(requestKey, providerId,
                                requestedAmount, "LKR"));

                assertEquals(original.getId(), recovered.getId());

                // A different request must obey the updated policy.
                ApiException rejection = assertThrows(
                        ApiException.class,
                        () -> updatedService.reserve(
                                new Payout(
                                        "new-below-minimum-request",
                                        providerId,
                                        requestedAmount,
                                        "LKR")));

                assertEquals(HttpStatus.BAD_REQUEST, rejection.getStatus());
                assertEquals("PAYOUT_BELOW_MINIMUM", rejection.getErrorCode());

                assertFalse(payouts.findByRequestKey(
                        "new-below-minimum-request").isPresent());

                // Recovery and rejection must not create additional writes.
                assertEquals(1L, payouts.count());
                assertEquals(1L, allocations.count());
                assertEquals(3L, ledger.count());
                assertEquals(1L, states.count());

                ProviderEarningsState finalState =
                        states.findById(stateId).orElseThrow();

                assertEquals(0, requestedAmount.compareTo(
                        finalState.getAvailable()));

                assertEquals(0, requestedAmount.compareTo(
                        finalState.getPayoutReserved()));

                assertEquals(
                        reservedState.getLastSequenceNumber(),
                        finalState.getLastSequenceNumber());

            } finally {
                database.drop();
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void statementReflectsPersistedPayoutLifecycle(boolean successful)
            throws Exception {

        String databaseName = "wp07_payout_statement_test_"
                + UUID.randomUUID().toString().replace("-", "");

        String providerId = "policy-test-provider";
        String bookingId = "booking-1";
        String paymentId = "payment-1";
        String requestKey = "original-policy-request";

        BigDecimal earnings = new BigDecimal("5000.00");
        BigDecimal requestedAmount = new BigDecimal("2500.00");

        Instant completedAt = Instant.now().minus(Duration.ofDays(5));

        try (MongoClient client = MongoClients.create(mongoUri)) {

            MongoDatabase database = client.getDatabase(databaseName);

            try {
                MongoTemplate template = new MongoTemplate(client, databaseName);

                template.createCollection("provider_payouts");
                template.createCollection("payout_allocations");
                template.createCollection("earnings_ledger");
                template.createCollection("provider_earnings_state");

                MongoRepositoryFactory factory =
                        new MongoRepositoryFactory(template);

                PayoutRepository payouts =
                        factory.getRepository(PayoutRepository.class);

                PayoutAllocationRepository allocations =
                        factory.getRepository(PayoutAllocationRepository.class);

                EarningsLedgerRepository ledger =
                        factory.getRepository(EarningsLedgerRepository.class);

                ProviderEarningsStateRepository states =
                        factory.getRepository(ProviderEarningsStateRepository.class);

                MongoTransactionManager transactionManager =
                        new MongoTransactionManager(
                                template.getMongoDatabaseFactory());

                EarningsLedgerTransactionService ledgerTransactions =
                        new EarningsLedgerTransactionService(
                                ledger, states, template, transactionManager);

                EarningsLedgerService ledgerService =
                        new EarningsLedgerService(ledger, ledgerTransactions);

                BookingPayoutAllocationCalculator calculator =
                        new BookingPayoutAllocationCalculator(
                                new EarningsBalanceCalculator());

                BookingFinancialSnapshotService snapshots =
                        mock(BookingFinancialSnapshotService.class);

                DisputePayoutHoldRepository holds =
                        mock(DisputePayoutHoldRepository.class);

                BookingFacade bookings = mock(BookingFacade.class);

                CompletionLookup completion = mock(CompletionLookup.class);

                when(snapshots.getSnapshot(bookingId)).thenReturn(
                        new BookingFinancialSnapshotService.FinancialSnapshot(
                                paymentId, bookingId, "customer-1",
                                providerId, "LKR", PaymentStatus.CAPTURED,
                                new BigDecimal("6000.00"),
                                new BigDecimal("1000.00"),
                                earnings, BigDecimal.ZERO));

                when(bookings.getBookingParticipants(bookingId)).thenReturn(
                        new BookingParticipants(
                                bookingId, null, "listing-1", "customer-1",
                                providerId, BookingStatus.COMPLETED,
                                completedAt.minus(Duration.ofHours(1)),
                                completedAt));

                when(completion.findConfirmedAt(bookingId))
                        .thenReturn(Optional.of(completedAt));

                when(holds.findByBookingId(bookingId))
                        .thenReturn(List.of());

                // Seed recognized earnings through the actual ledger service.
                ledgerService.appendEvent(policyTestEvent(
                        "policy-test-pending",
                        providerId, bookingId, paymentId,
                        EarningsLedgerEventType.EARNING_PENDING,
                        earnings, completedAt));

                ledgerService.appendEvent(policyTestEvent(
                        "policy-test-available",
                        providerId, bookingId, paymentId,
                        EarningsLedgerEventType.EARNING_AVAILABLE,
                        earnings, completedAt.plus(Duration.ofHours(72))));

                String stateId =
                        new ProviderEarningsState(providerId, "LKR").getId();

                ProviderEarningsState initialState =
                        states.findById(stateId).orElseThrow();

                assertEquals(0, earnings.compareTo(
                        initialState.getAvailable()));

                assertEquals(2L, ledger.count());

                PayoutTransactionService originalService =
                        new PayoutTransactionService(
                                payouts, allocations, ledger, ledgerService,
                                calculator, snapshots, holds, bookings,
                                completion, transactionManager,
                                new com.gamagerecruiters.marketplace.modules.payment.service.BookingEarningsEligibilityService(
                                        snapshots, bookings, completion, holds, calculator,
                                        mock(com.gamagerecruiters.marketplace.modules.payment.service.BookingCancellationEligibilityService.class)),
                                new PayoutProperties(requestedAmount), org.mockito.Mockito.mock(com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutEligibilityService.class));

                Payout original = originalService.reserve(
                        new Payout(requestKey, providerId,
                                requestedAmount, "LKR"));

                ProviderProfileRepository profiles =
                        mock(ProviderProfileRepository.class);

                when(profiles.findByUserId(providerId))
                        .thenReturn(Optional.of(mock(ProviderProfile.class)));

                when(profiles.findByUserId("another-provider"))
                        .thenReturn(Optional.of(mock(ProviderProfile.class)));

                ProviderPayoutStatementService statements =
                        new ProviderPayoutStatementService(
                                payouts, allocations, ledger, profiles);

                ProviderPayoutStatementPdfService pdfService =
                        new ProviderPayoutStatementPdfService(statements);

                String payoutId = original.getId();

                // Verify persisted reservation evidence.
                var pending = statements.getStatement(providerId, payoutId);

                assertEquals(PayoutStatus.PENDING, pending.status());
                assertEquals(requestedAmount, pending.requestedAmount());
                assertEquals(requestedAmount, pending.totalAllocatedAmount());
                assertEquals(1, pending.allocations().size());
                assertEquals(bookingId, pending.allocations().get(0).bookingId());
                assertEquals(paymentId, pending.allocations().get(0).paymentId());
                assertEquals(requestedAmount,
                        pending.allocations().get(0).allocatedAmount());

                assertNull(pending.paidAmount());
                assertFalse(pending.downloadAvailable());

                ApiException pendingDownload = assertThrows(
                        ApiException.class,
                        () -> pdfService.generate(providerId, payoutId));

                assertEquals("PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
                        pendingDownload.getErrorCode());

                // Verify ownership before exposing financial records.
                ApiException foreignAccess = assertThrows(
                        ApiException.class,
                        () -> statements.getStatement("another-provider", payoutId));

                assertEquals(HttpStatus.NOT_FOUND, foreignAccess.getStatus());
                assertEquals("PAYOUT_NOT_FOUND", foreignAccess.getErrorCode());

                // Execute the actual processing transaction.
                originalService.markProcessing(payoutId, "finance-admin-test");

                var processing = statements.getStatement(providerId, payoutId);

                assertEquals(PayoutStatus.PROCESSING, processing.status());
                assertNull(processing.paidAmount());
                assertFalse(processing.downloadAvailable());

                ApiException processingDownload = assertThrows(
                        ApiException.class,
                        () -> pdfService.generate(providerId, payoutId));

                assertEquals("PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
                        processingDownload.getErrorCode());

                // Execute the actual terminal transaction.
                if (successful) {
                    originalService.markPaid(
                            payoutId,
                            "finance-admin-test",
                            "test-bank-transfer-reference");
                } else {
                    originalService.markFailed(
                            payoutId,
                            "finance-admin-test",
                            "Test transfer failure");
                }

                var terminal = statements.getStatement(providerId, payoutId);

                assertEquals(
                        successful ? PayoutStatus.PAID : PayoutStatus.FAILED,
                        terminal.status());

                assertEquals(requestedAmount, terminal.totalAllocatedAmount());
                assertEquals(requestedAmount, terminal.requestedAmount());

                assertEquals(
                        successful ? requestedAmount : new BigDecimal("0.00"),
                        terminal.paidAmount());

                assertEquals(successful, terminal.downloadAvailable());

                assertEquals(1L, payouts.count());
                assertEquals(1L, allocations.count());
                assertEquals(4L, ledger.count());

                ProviderEarningsState terminalState =
                        states.findById(stateId).orElseThrow();

                assertEquals(0, terminalState.getPayoutReserved().signum());

                assertEquals(0, terminalState.getAvailable().compareTo(
                        successful ? earnings.subtract(requestedAmount) : earnings));

                if (successful) {
                    assertTrue(terminal.paidAt() != null);

                    byte[] pdf = pdfService.generate(providerId, payoutId);

                    assertTrue(pdf.length > 0);

                    try (var document = Loader.loadPDF(pdf)) {
                        assertTrue(document.getNumberOfPages() >= 1);

                        String text = new PDFTextStripper().getText(document);

                        assertTrue(text.contains(payoutId));
                        assertTrue(text.contains(bookingId));
                        assertTrue(text.contains(paymentId));
                        assertTrue(text.contains("2,500.00"));
                    }

                    ApiException foreignDownload = assertThrows(
                            ApiException.class,
                            () -> pdfService.generate("another-provider", payoutId));

                    assertEquals("PAYOUT_NOT_FOUND",
                            foreignDownload.getErrorCode());
                } else {
                    assertNull(terminal.paidAt());

                    ApiException failedDownload = assertThrows(
                            ApiException.class,
                            () -> pdfService.generate(providerId, payoutId));

                    assertEquals("PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
                            failedDownload.getErrorCode());
                }

                // Statement retrieval and PDF generation must remain read-only.
                assertEquals(1L, payouts.count());
                assertEquals(1L, allocations.count());
                assertEquals(4L, ledger.count());
                assertEquals(1L, states.count());

                ProviderEarningsState finalState =
                        states.findById(stateId).orElseThrow();

                assertEquals(
                        terminalState.getLastSequenceNumber(),
                        finalState.getLastSequenceNumber());

            } finally {
                database.drop();
            }
        }
    }

    private static EarningsLedgerEntry policyTestEvent(
            String eventKey,
            String providerId,
            String bookingId,
            String paymentId,
            EarningsLedgerEventType eventType,
            BigDecimal amount,
            Instant createdAt) {

        EarningsLedgerEntry entry = new EarningsLedgerEntry();

        entry.setEventKey(eventKey);
        entry.setProviderId(providerId);
        entry.setBookingId(bookingId);
        entry.setPaymentId(paymentId);
        entry.setEventType(eventType);
        entry.setAmount(amount);
        entry.setCurrency("LKR");
        entry.setCreatedAt(createdAt);

        return entry;
    }

    @ParameterizedTest
    @CsvSource({
            "5000.00, 4999.99, PAYOUT_BELOW_MINIMUM",
            "5000.00, 5000.00, INSUFFICIENT_ELIGIBLE_EARNINGS",
            "7500.00, 7499.99, PAYOUT_BELOW_MINIMUM",
            "7500.00, 7500.00, INSUFFICIENT_ELIGIBLE_EARNINGS",
            "7500.00, 7500.01, INSUFFICIENT_ELIGIBLE_EARNINGS",
            "2500.00, 2500.00, INSUFFICIENT_ELIGIBLE_EARNINGS"
    })
    void rejectedPayoutLeavesNoFinancialRecords(
            String minimumAmount,
            String requestedAmount,
            String expectedErrorCode) {

        // Use a unique database to isolate this test from other data.
        String databaseName = "wp07_payout_rollback_test_"
                + UUID.randomUUID().toString().replace("-", "");

        try (MongoClient client = MongoClients.create(mongoUri)) {

            MongoDatabase database = client.getDatabase(databaseName);

            try {
                MongoTemplate template = new MongoTemplate(client, databaseName);

                // Collections must exist before the transaction starts.
                template.createCollection("provider_payouts");
                template.createCollection("payout_allocations");
                template.createCollection("earnings_ledger");

                MongoRepositoryFactory factory = new MongoRepositoryFactory(template);

                PayoutRepository payoutRepository = factory.getRepository(PayoutRepository.class);

                PayoutAllocationRepository allocationRepository = factory
                        .getRepository(PayoutAllocationRepository.class);

                EarningsLedgerRepository ledgerRepository = factory.getRepository(EarningsLedgerRepository.class);

                MongoTransactionManager transactionManager = new MongoTransactionManager(
                        template.getMongoDatabaseFactory());

                // Unrelated services are mocked; persistence and transaction
                // handling remain real.
                PayoutTransactionService service = new PayoutTransactionService(
                        payoutRepository,
                        allocationRepository,
                        ledgerRepository,
                        mock(EarningsLedgerService.class),
                        mock(BookingPayoutAllocationCalculator.class),
                        mock(BookingFinancialSnapshotService.class),
                        mock(DisputePayoutHoldRepository.class),
                        mock(BookingFacade.class),
                        mock(CompletionLookup.class),
                        transactionManager,
                        mock(com.gamagerecruiters.marketplace.modules.payment.service.BookingEarningsEligibilityService.class),
                        new PayoutProperties(new BigDecimal(minimumAmount)), org.mockito.Mockito.mock(com.gamagerecruiters.marketplace.modules.payment.service.ProviderPayoutEligibilityService.class));

                Payout requested = new Payout(
                        "rollback-test-request",
                        "rollback-test-provider",
                        new BigDecimal(requestedAmount),
                        "LKR");

                assertEquals(0L, payoutRepository.count());

                // Below-minimum requests must fail before persistence.
                // Other requests reach earnings validation and roll back
                // because no eligible ledger entries exist.
                ApiException exception = assertThrows(
                        ApiException.class,
                        () -> service.reserve(requested));

                HttpStatus expectedStatus =
                        "PAYOUT_BELOW_MINIMUM".equals(expectedErrorCode)
                                ? HttpStatus.BAD_REQUEST
                                : HttpStatus.CONFLICT;

                assertEquals(expectedStatus, exception.getStatus());
                assertEquals(expectedErrorCode, exception.getErrorCode());

                // Neither rejection path may leave a persisted payout.
                assertEquals(0L, payoutRepository.count());
                assertFalse(
                        payoutRepository.findByRequestKey(
                                "rollback-test-request").isPresent());

                // No allocation or ledger writes should remain.
                assertEquals(0L, allocationRepository.count());
                assertEquals(0L, ledgerRepository.count());

            } finally {
                // Remove only this test's uniquely named database.
                database.drop();
            }
        }
    }
}
