package com.gamagerecruiters.marketplace.modules.moderation.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledIfEnvironmentVariable;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.MongoDBContainer;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationActionType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ContentExcerpt;
import com.gamagerecruiters.marketplace.modules.moderation.dto.CreateReportRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationCaseDetailResponse;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ModerationDecisionRequest;
import com.gamagerecruiters.marketplace.modules.moderation.dto.ReportAcknowledgementResponse;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentModerationGateway;
import com.gamagerecruiters.marketplace.modules.moderation.port.ContentTakedownNotAppliedException;
import com.gamagerecruiters.marketplace.modules.moderation.service.ModerationService;

/**
 * Real-MongoDB evidence for the WP09 moderation decision workflow (F3 + F6 + duplicate-report protection), run against
 * a throw-away MongoDB (Testcontainers; refuses the shared "marketplace" database). The owning-module gateway is mocked
 * so the test isolates the moderation module's own concurrency and persistence behaviour — the real parts under test
 * are {@link ModerationService}'s durable decision-claim, the {@code @Version} optimistic lock, and the partial unique
 * dedupe index on {@code moderation_cases}.
 */
@SpringBootTest
@ActiveProfiles("integration-test")
@Tag("integration")
@ExtendWith(DockerRequiredCondition.class)
@DisabledIfSystemProperty(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@DisabledIfEnvironmentVariable(named = "SKIP_DOCKER_TESTS", matches = "(?i)true")
@TestPropertySource(properties = {
        "app.announcement.publisher.enabled=false",
        "app.dispute.booking-sync.enabled=false",
        "app.dispute.finalizer.enabled=false"
})
class ModerationDecisionConcurrencyMongoIntegrationTest {

    private static final String TEST_DATABASE = "moderation_concurrency_it";
    private static final String FORBIDDEN_DATABASE = "marketplace";

    static MongoDBContainer mongoDBContainer = new MongoDBContainer("mongo:7.0");

    @DynamicPropertySource
    static void configureMongoUri(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> {
            if (!mongoDBContainer.isRunning()) {
                mongoDBContainer.start();
            }
            return mongoDBContainer.getReplicaSetUrl(TEST_DATABASE);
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
    private ModerationService moderationService;

    /** The single seam to the owning modules is mocked: this test is about the moderation module's own guarantees. */
    @MockitoBean
    private ContentModerationGateway gateway;

    @BeforeEach
    void refuseSharedDatabaseAndClean() {
        String dbName = mongoTemplate.getDb().getName();
        if (FORBIDDEN_DATABASE.equals(dbName)) {
            throw new IllegalStateException("Refusing to run: connected to the database named \"" + FORBIDDEN_DATABASE
                    + "\". This test deletes data and must only run against a throw-away database.");
        }
        assertThat(dbName).isEqualTo(TEST_DATABASE);
        mongoTemplate.remove(new Query(), ModerationCase.class);
        // Reporting is eligible and the content excerpt is best-effort unavailable (keeps the test off WP06/08/03).
        when(gateway.fetchExcerpt(any(), any())).thenReturn(ContentExcerpt.unavailable("MESSAGE"));
    }

    private String insertPendingCase(String contentRef, String reporterId) {
        ModerationCase c = ModerationCase.open(ContentType.MESSAGE, contentRef, null, reporterId,
                FlagSource.USER_REPORT, "SPAM", null, Instant.now());
        return mongoTemplate.insert(c).getId();
    }

    /** Persists a case already in a claimed state, as if a decision had claimed it and then been interrupted. */
    private String insertClaimedCase(String contentRef, ModerationActionType action, boolean ownerApplied,
                                     Instant claimedAt) {
        ModerationCase c = ModerationCase.open(ContentType.MESSAGE, contentRef, null, "reporter-1",
                FlagSource.USER_REPORT, "SPAM", null, Instant.now());
        c.claim(action, "mod-1", "Original note", claimedAt);
        if (ownerApplied) {
            c.markOwnerActionApplied();
        }
        return mongoTemplate.insert(c).getId();
    }

    private ModerationCase reload(String id) {
        return mongoTemplate.findById(id, ModerationCase.class);
    }

    // ------------------------------------------------------------------ (a) concurrent HIDE vs REJECT

    @Test
    @DisplayName("(a) a HIDE holding the owning-module take-down blocks a concurrent REJECT with 409 "
            + "DECISION_IN_PROGRESS; the take-down runs once and the case ends HIDDEN")
    void concurrentHideAndRejectResolveToOneConsistentDecision() throws Exception {
        String caseId = insertPendingCase("msg-A", "reporter-1");

        // The HIDE thread claims the case, then parks inside the owning-module take-down until released.
        CountDownLatch insideHide = new CountDownLatch(1);
        CountDownLatch releaseHide = new CountDownLatch(1);
        doAnswer(invocation -> {
            insideHide.countDown();
            assertThat(releaseHide.await(20, TimeUnit.SECONDS)).as("hide released").isTrue();
            return null;
        }).when(gateway).hide(any(), any(), any(), any(), any());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<ModerationCaseDetailResponse> hideFuture = pool.submit(() -> moderationService.decide(
                    "mod-1", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down")));

            // HIDE has persisted its claim and is inside the (blocked) take-down.
            assertThat(insideHide.await(20, TimeUnit.SECONDS)).as("HIDE reached the take-down").isTrue();

            // A REJECT arriving now must be refused (the case is being decided) and must NOT run a take-down.
            assertThatThrownBy(() -> moderationService.decide(
                    "mod-2", caseId, new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Dismiss")))
                    .isInstanceOf(ResourceConflictException.class)
                    .satisfies(e -> assertThat(((ApiException) e).getErrorCode())
                            .isEqualTo("MODERATION_DECISION_IN_PROGRESS"));

            releaseHide.countDown();
            ModerationCaseDetailResponse hidden = hideFuture.get(20, TimeUnit.SECONDS);
            assertThat(hidden.status()).isEqualTo(CaseStatus.HIDDEN);
        } finally {
            releaseHide.countDown();
            pool.shutdownNow();
        }

        ModerationCase persisted = reload(caseId);
        assertThat(persisted.getStatus()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(persisted.getDecisionBy()).isEqualTo("mod-1");
        assertThat(persisted.getPendingAction()).as("claim cleared on finalize").isNull();
        assertThat(persisted.isOwnerActionApplied()).isTrue();
        verify(gateway, times(1)).hide(any(), any(), any(), any(), any()); // take-down applied exactly once
    }

    // ------------------------------------------------------------------ (b) an AMBIGUOUS take-down failure preserves the claim

    @Test
    @DisplayName("(b) F3-R3: an ambiguous owning-module take-down failure PRESERVES the HIDE claim (not HIDDEN, not freely "
            + "PENDING) so a later REJECT cannot overwrite an already-hidden case")
    void ambiguousTakeDownFailurePreservesHideClaim() {
        String caseId = insertPendingCase("msg-B", "reporter-1");
        doAnswer(invocation -> {
            throw new IllegalStateException("owning module down"); // bare/opaque -> ambiguous
        }).when(gateway).hide(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> moderationService.decide(
                "mod-1", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down")))
                .isInstanceOf(RuntimeException.class);

        ModerationCase persisted = reload(caseId);
        assertThat(persisted.getStatus()).isEqualTo(CaseStatus.PENDING);
        assertThat(persisted.getPendingAction()).isEqualTo(ModerationActionType.HIDE);
        assertThat(persisted.getPendingReason()).isEqualTo("SPAM");
        assertThat(persisted.getDecisionBy()).isEqualTo("mod-1");
        assertThat(persisted.isOwnerActionApplied()).isFalse();

        // A competing REJECT lands on the preserved, in-flight claim and is refused — the hidden case is not overwritten.
        assertThatThrownBy(() -> moderationService.decide(
                "mod-2", caseId, new ModerationDecisionRequest(ModerationActionType.REJECT, null, "Dismiss")))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode())
                        .isEqualTo("MODERATION_DECISION_IN_PROGRESS"));
    }

    // ------------------------------------------------------------------ (b2) an EXPLICIT no-mutation failure releases the claim

    @Test
    @DisplayName("(b2) an explicit no-mutation outcome (ContentTakedownNotAppliedException) releases the claim back to a "
            + "clean PENDING for a fresh decision")
    void explicitNoMutationFailureReleasesClaim() {
        String caseId = insertPendingCase("msg-B2", "reporter-1");
        doAnswer(invocation -> {
            throw new ContentTakedownNotAppliedException("no take-down action wired");
        }).when(gateway).hide(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> moderationService.decide(
                "mod-1", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down")))
                .isInstanceOf(ContentTakedownNotAppliedException.class);

        ModerationCase persisted = reload(caseId);
        assertThat(persisted.getStatus()).isEqualTo(CaseStatus.PENDING);
        assertThat(persisted.getPendingAction()).isNull();
        assertThat(persisted.isOwnerActionApplied()).isFalse();
    }

    // ------------------------------------------------------------------ (c) persistence consistency of a HIDE

    @Test
    @DisplayName("(c) a HIDE delegates to the owning module exactly once and persists the case as HIDDEN")
    void hidePersistsConsistentlyAndDelegatesOnce() {
        String caseId = insertPendingCase("msg-C", "reporter-1");

        ModerationCaseDetailResponse detail = moderationService.decide(
                "mod-1", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "Taken down"));

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        verify(gateway, times(1)).hide(ContentType.MESSAGE, "msg-C", "mod-1", "SPAM", "Taken down");
        ModerationCase persisted = reload(caseId);
        assertThat(persisted.getStatus()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(persisted.getDecisionNote()).isEqualTo("Taken down");
        assertThat(persisted.getDecisionAt()).isNotNull();
    }

    // ------------------------------------------------------------------ F3-R1 persistence-interruption recovery

    @Test
    @DisplayName("F3-R1 (i) interrupted HIDE before the take-down (stale, ownerApplied=false) is recovered: the "
            + "take-down is re-driven once and the case ends HIDDEN")
    void abandonedHideBeforeTakeDownIsRecovered() {
        String caseId = insertClaimedCase("msg-R1", ModerationActionType.HIDE, false,
                Instant.now().minusSeconds(600)); // stale claim

        ModerationCaseDetailResponse detail = moderationService.decide(
                "mod-2", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "retry"));

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        ModerationCase persisted = reload(caseId);
        assertThat(persisted.getStatus()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(persisted.getPendingAction()).isNull();
        assertThat(persisted.isOwnerActionApplied()).isTrue();
        assertThat(persisted.getDecisionBy()).isEqualTo("mod-1"); // original attribution preserved
        verify(gateway, times(1)).hide(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("F3-R1 (ii) HIDE whose take-down succeeded but failed to record ownerActionApplied is recovered "
            + "WITHOUT re-driving the take-down")
    void appliedHideInterruptedBeforeFinalizeIsRecoveredWithoutReapplying() {
        String caseId = insertClaimedCase("msg-R2", ModerationActionType.HIDE, true, Instant.now());

        ModerationCaseDetailResponse detail = moderationService.decide(
                "mod-2", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, "SPAM", "retry"));

        assertThat(detail.status()).isEqualTo(CaseStatus.HIDDEN);
        assertThat(reload(caseId).getStatus()).isEqualTo(CaseStatus.HIDDEN);
        verify(gateway, never()).hide(any(), any(), any(), any(), any()); // idempotent: not re-applied
    }

    @Test
    @DisplayName("F3-R1 (iii) interrupted REJECT finalization (stale) is recovered to REJECTED with no owning mutation")
    void abandonedRejectIsRecovered() {
        String caseId = insertClaimedCase("msg-R3", ModerationActionType.REJECT, false,
                Instant.now().minusSeconds(600));

        ModerationCaseDetailResponse detail = moderationService.decide(
                "mod-2", caseId, new ModerationDecisionRequest(ModerationActionType.HIDE, null, "retry"));

        assertThat(detail.status()).isEqualTo(CaseStatus.REJECTED);
        assertThat(reload(caseId).getStatus()).isEqualTo(CaseStatus.REJECTED);
        verify(gateway, never()).hide(any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("F3-R1 (iv) a fresh (active) claim is NOT recovered — a concurrent decision still gets 409")
    void activeClaimIsNotTreatedAsAbandoned() {
        String caseId = insertClaimedCase("msg-R4", ModerationActionType.HIDE, false, Instant.now());

        assertThatThrownBy(() -> moderationService.decide(
                "mod-2", caseId, new ModerationDecisionRequest(ModerationActionType.REJECT, null, "late")))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode())
                        .isEqualTo("MODERATION_DECISION_IN_PROGRESS"));
        assertThat(reload(caseId).getStatus()).isEqualTo(CaseStatus.PENDING);
    }

    // ------------------------------------------------------------------ (d) duplicate-report protection (concurrent)

    @Test
    @DisplayName("(d) two concurrent reports of the same content by the same reporter -> one succeeds, the other 409; "
            + "exactly one PENDING case exists")
    void concurrentDuplicateReportsCreateExactlyOneCase() throws Exception {
        CreateReportRequest request = new CreateReportRequest(ContentType.MESSAGE, "msg-D", "SPAM", null);
        CyclicBarrier start = new CyclicBarrier(2);

        Callable<Object> report = () -> {
            start.await(10, TimeUnit.SECONDS);
            try {
                return moderationService.report("reporter-9", request);
            } catch (RuntimeException e) {
                return e;
            }
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        List<Object> results = new ArrayList<>();
        try {
            List<Future<Object>> futures = List.of(pool.submit(report), pool.submit(report));
            for (Future<Object> f : futures) {
                try {
                    results.add(f.get(30, TimeUnit.SECONDS));
                } catch (ExecutionException e) {
                    results.add(e.getCause());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(results).filteredOn(ReportAcknowledgementResponse.class::isInstance)
                .as("exactly one report is accepted").hasSize(1);
        assertThat(results).filteredOn(ResourceConflictException.class::isInstance)
                .as("the duplicate is rejected with a conflict").hasSize(1);

        long cases = mongoTemplate.count(Query.query(
                Criteria.where("contentRef").is("msg-D").and("reporterId").is("reporter-9")), ModerationCase.class);
        assertThat(cases).as("the partial unique index keeps a single open case").isEqualTo(1L);
    }

    // ------------------------------------------------------------------ (e) duplicate-report protection (sequential)

    @Test
    @DisplayName("(e) reporting the same content twice as the same reporter is rejected the second time")
    void sequentialDuplicateReportIsRejected() {
        CreateReportRequest request = new CreateReportRequest(ContentType.MESSAGE, "msg-E", "SPAM", null);
        moderationService.report("reporter-7", request);

        assertThatThrownBy(() -> moderationService.report("reporter-7", request))
                .isInstanceOf(ResourceConflictException.class)
                .satisfies(e -> assertThat(((ApiException) e).getErrorCode()).isEqualTo("MODERATION_ALREADY_REPORTED"));
    }
}
