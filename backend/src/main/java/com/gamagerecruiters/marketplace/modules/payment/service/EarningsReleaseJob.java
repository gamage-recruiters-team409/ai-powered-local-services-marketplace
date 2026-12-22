package com.gamagerecruiters.marketplace.modules.payment.service;

import java.util.List;
import java.util.Objects;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;

/**
 * Releases matured provider earnings through the atomic
 * earnings release workflow.
 *
 * Candidate scanning is bounded and uses a stable BSON cursor.
 * Financial eligibility is independently verified by the
 * transaction service.
 */
@Component
@Profile("!test")
@ConditionalOnProperty(prefix = "app.payment.earnings-release", name = "enabled", havingValue = "true", matchIfMissing = false)
public class EarningsReleaseJob {

    private static final Logger log = LoggerFactory.getLogger(EarningsReleaseJob.class);

    private static final int MAX_BATCH_SIZE = 100;

    private final PaymentRepository paymentRepository;
    private final EarningsReleaseTransactionService releaseService;
    private final int batchSize;

    private Object lastPaymentId;

    public EarningsReleaseJob(
            PaymentRepository paymentRepository,
            EarningsReleaseTransactionService releaseService,
            @Value("${app.payment.earnings-release.batch-size:25}") int batchSize) {

        this.paymentRepository = Objects.requireNonNull(paymentRepository);

        this.releaseService = Objects.requireNonNull(releaseService);

        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "Earnings release batch size must be between 1 and 100");
        }

        this.batchSize = batchSize;
    }

    /**
     * Processes one batch without allowing an individual
     * payment failure to interrupt other candidates.
     */
    @Scheduled(fixedDelayString = "${app.payment.earnings-release.fixed-delay:PT1M}", initialDelayString = "${app.payment.earnings-release.initial-delay:PT1M}")
    public synchronized void run() {

        PageRequest page = PageRequest.of(0, batchSize);

        List<Document> candidates = lastPaymentId == null
                ? paymentRepository.findEarningsReleaseCandidates(page)
                : paymentRepository.findEarningsReleaseCandidatesAfter(
                        lastPaymentId, page);

        Objects.requireNonNull(
                candidates,
                "Earnings release candidates are required");

        if (candidates.size() > batchSize) {
            throw new IllegalStateException(
                    "Earnings release batch exceeds configured limit");
        }

        if (candidates.isEmpty()) {
            lastPaymentId = null;
            return;
        }

        int released = 0;
        int skipped = 0;
        int failed = 0;

        for (Document candidate : candidates) {

            Object rawId = candidate == null
                    ? null
                    : candidate.get("_id");

            if (rawId != null) {
                lastPaymentId = rawId;
            }

            String paymentId = resolvePaymentId(rawId);

            if (paymentId == null) {

                failed++;

                log.warn(
                        "Invalid or ambiguous earnings release candidate ID");

                continue;
            }

            try {

                var result = Objects.requireNonNull(
                        releaseService.releaseMaturedEarnings(paymentId),
                        "Earnings release result is required");

                switch (result) {

                    case RELEASED -> released++;

                    case ALREADY_RELEASED,
                            NOT_ELIGIBLE,
                            NOT_MATURED,
                            NO_PENDING_EARNINGS ->
                        skipped++;

                    case NOT_RECOGNIZED -> {

                        failed++;

                        log.warn(
                                "Release candidate has no recognized earnings: paymentId={}",
                                paymentId);
                    }
                }

            } catch (RuntimeException exception) {

                failed++;

                log.warn(
                        "Earnings release failed: paymentId={}",
                        paymentId,
                        exception);
            }
        }

        if (candidates.size() < batchSize) {
            lastPaymentId = null;
        }

        log.info(
                "Earnings release batch finished: candidates={}, released={}, skipped={}, failed={}",
                candidates.size(),
                released,
                skipped,
                failed);
    }

    private static String resolvePaymentId(Object rawId) {

        if (rawId instanceof ObjectId objectId) {
            return objectId.toHexString();
        }

        if (rawId instanceof String stringId
                && !stringId.isBlank()
                && stringId.equals(stringId.trim())
                && !ObjectId.isValid(stringId)) {

            return stringId;
        }

        return null;
    }
}