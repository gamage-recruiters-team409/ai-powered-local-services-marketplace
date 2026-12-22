package com.gamagerecruiters.marketplace.modules.payment.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEntry;
import com.gamagerecruiters.marketplace.modules.payment.domain.EarningsLedgerEventType;
import com.gamagerecruiters.marketplace.modules.payment.domain.Payout;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutAllocation;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse.AllocationItem;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutAllocationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutRepository;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

/**
 * Builds read-only provider payout statements using persisted financial
 * records and matching ledger evidence.
 */
@Service
public class ProviderPayoutStatementService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final PayoutRepository payoutRepository;
    private final PayoutAllocationRepository allocationRepository;
    private final EarningsLedgerRepository ledgerRepository;
    private final ProviderProfileRepository providerProfileRepository;

    public ProviderPayoutStatementService(
            PayoutRepository payoutRepository,
            PayoutAllocationRepository allocationRepository,
            EarningsLedgerRepository ledgerRepository,
            ProviderProfileRepository providerProfileRepository) {

        this.payoutRepository = Objects.requireNonNull(payoutRepository);

        this.allocationRepository = Objects.requireNonNull(allocationRepository);

        this.ledgerRepository = Objects.requireNonNull(ledgerRepository);

        this.providerProfileRepository = Objects.requireNonNull(providerProfileRepository);
    }

    /**
     * Returns a statement only for a payout owned by the authenticated
     * provider. Missing and foreign payouts receive the same response.
     */
    public ProviderPayoutStatementResponse getStatement(
            String authenticatedUserId,
            String payoutId) {

        String providerId = resolveProviderId(authenticatedUserId);

        if (payoutId == null || payoutId.isBlank()) {
            throw payoutNotFound();
        }

        String normalizedPayoutId = payoutId.trim();

        Payout payout = payoutRepository
                .findById(normalizedPayoutId)
                .filter(record -> providerId.equals(record.getProviderId()))
                .orElseThrow(
                        ProviderPayoutStatementService::payoutNotFound);

        validatePayout(payout, normalizedPayoutId);

        List<PayoutAllocation> allocations = allocationRepository.findByPayoutId(payout.getId());

        if (allocations == null || allocations.isEmpty()) {
            throw incompleteStatement();
        }

        List<AllocationItem> items = new ArrayList<>();
        Set<AllocationKey> uniqueAllocations = new HashSet<>();

        BigDecimal totalAllocated = ZERO;

        for (PayoutAllocation allocation : allocations) {

            validateAllocation(payout, allocation);

            AllocationKey key = new AllocationKey(
                    allocation.getPaymentId(),
                    allocation.getBookingId());

            if (!uniqueAllocations.add(key)) {
                throw incompleteStatement();
            }

            verifyLedgerEvidence(
                    payout,
                    allocation,
                    EarningsLedgerEventType.PAYOUT_RESERVE);

            if (payout.getStatus() == PayoutStatus.PAID) {
                verifyLedgerEvidence(
                        payout,
                        allocation,
                        EarningsLedgerEventType.PAYOUT_SETTLE);
            }

            if (payout.getStatus() == PayoutStatus.FAILED) {
                verifyLedgerEvidence(
                        payout,
                        allocation,
                        EarningsLedgerEventType.PAYOUT_RELEASE);
            }

            BigDecimal amount = normalizeMoney(
                    allocation.getAmount());

            totalAllocated = totalAllocated.add(amount);

            items.add(new AllocationItem(
                    allocation.getBookingId(),
                    allocation.getPaymentId(),
                    amount));
        }

        BigDecimal requestedAmount = normalizeMoney(payout.getAmount());

        if (totalAllocated.compareTo(requestedAmount) != 0) {
            throw incompleteStatement();
        }

        items.sort(
                Comparator.comparing(AllocationItem::bookingId)
                        .thenComparing(AllocationItem::paymentId));

        boolean paid = payout.getStatus() == PayoutStatus.PAID;

        // A pending or processing payout has no confirmed paid amount.
        BigDecimal paidAmount = switch (payout.getStatus()) {
            case PAID -> requestedAmount;
            case FAILED -> ZERO;
            case PENDING, PROCESSING -> null;
        };

        return new ProviderPayoutStatementResponse(
                payout.getId(),
                providerId,
                "MANUAL",
                payout.getCurrency(),
                payout.getStatus(),
                payout.getCreatedAt(),
                payout.getUpdatedAt(),
                payout.getPaidAt(),
                items,
                totalAllocated,
                requestedAmount,
                paidAmount,
                paid);
    }

    /**
     * Reuses statement verification before allowing PDF generation.
     */
    public ProviderPayoutStatementResponse getDownloadableStatement(
            String authenticatedUserId,
            String payoutId) {

        ProviderPayoutStatementResponse statement = getStatement(authenticatedUserId, payoutId);

        if (!statement.downloadAvailable()) {
            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
                    "Only confirmed paid payouts can be downloaded");
        }

        return statement;
    }

    private String resolveProviderId(String authenticatedUserId) {

        if (authenticatedUserId == null
                || authenticatedUserId.isBlank()) {

            throw new ApiException(
                    HttpStatus.UNAUTHORIZED,
                    "AUTHENTICATION_REQUIRED",
                    "Authentication is required to access payout statements");
        }

        String providerId = authenticatedUserId.trim();

        providerProfileRepository.findByUserId(providerId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "PROVIDER_PROFILE_NOT_FOUND",
                        "Provider profile not found"));

        return providerId;
    }

    private static void validatePayout(
            Payout payout,
            String expectedPayoutId) {

        if (!expectedPayoutId.equals(payout.getId())
                || !Payout.SUPPORTED_CURRENCY.equals(
                        payout.getCurrency())
                || payout.getStatus() == null
                || !isPositiveMoney(payout.getAmount())
                || payout.getCreatedAt() == null
                || payout.getUpdatedAt() == null
                || payout.getUpdatedAt().isBefore(
                        payout.getCreatedAt())) {

            throw incompleteStatement();
        }

        if (payout.getStatus() == PayoutStatus.PAID) {

            if (payout.getPaidAt() == null
                    || payout.getPaidAt().isBefore(
                            payout.getCreatedAt())
                    || payout.getPaidAt().isAfter(
                            payout.getUpdatedAt())
                    || !hasText(payout.getTransferReference())) {

                throw incompleteStatement();
            }

        } else if (payout.getPaidAt() != null) {
            throw incompleteStatement();
        }
    }

    private static void validateAllocation(
            Payout payout,
            PayoutAllocation allocation) {

        if (allocation == null
                || !payout.getId().equals(
                        allocation.getPayoutId())
                || !payout.getProviderId().equals(
                        allocation.getProviderId())
                || !payout.getCurrency().equals(
                        allocation.getCurrency())
                || !hasText(allocation.getBookingId())
                || !hasText(allocation.getPaymentId())
                || !isPositiveMoney(allocation.getAmount())) {

            throw incompleteStatement();
        }
    }

    /**
     * Confirms that the allocation has matching append-only ledger
     * evidence for the relevant payout operation.
     */
    private void verifyLedgerEvidence(
            Payout payout,
            PayoutAllocation allocation,
            EarningsLedgerEventType eventType) {

        String eventKey = eventType.name()
                + ":" + payout.getId()
                + ":" + allocation.getPaymentId()
                + ":" + allocation.getBookingId();

        EarningsLedgerEntry evidence = ledgerRepository
                .findByEventKey(eventKey)
                .orElseThrow(
                        ProviderPayoutStatementService::incompleteStatement);

        if (!eventKey.equals(evidence.getEventKey())
                || eventType != evidence.getEventType()
                || !allocation.getPaymentId().equals(
                        evidence.getPaymentId())
                || !allocation.getBookingId().equals(
                        evidence.getBookingId())
                || !payout.getProviderId().equals(
                        evidence.getProviderId())
                || !payout.getCurrency().equals(
                        evidence.getCurrency())
                || !isPositiveMoney(evidence.getAmount())
                || evidence.getAmount().compareTo(
                        allocation.getAmount()) != 0
                || evidence.getCreatedAt() == null
                || evidence.getSequenceNumber() == null
                || evidence.getSequenceNumber() <= 0) {

            throw incompleteStatement();
        }
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean isPositiveMoney(BigDecimal amount) {
        return amount != null
                && amount.signum() > 0
                && amount.stripTrailingZeros().scale() <= 2;
    }

    private static BigDecimal normalizeMoney(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.UNNECESSARY);
    }

    private static ApiException payoutNotFound() {
        return new ApiException(
                HttpStatus.NOT_FOUND,
                "PAYOUT_NOT_FOUND",
                "Payout not found");
    }

    private static ApiException incompleteStatement() {
        return new ApiException(
                HttpStatus.CONFLICT,
                "PAYOUT_STATEMENT_INCOMPLETE",
                "Verified payout statement data is unavailable");
    }

    private record AllocationKey(
            String paymentId,
            String bookingId) {
    }
}