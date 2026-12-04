package com.gamagerecruiters.marketplace.modules.payment.service;

import java.time.Instant;
import java.util.Objects;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.gamagerecruiters.marketplace.modules.payment.config.StripeCheckoutRedirectPolicy;
import com.gamagerecruiters.marketplace.modules.payment.config.StripeGatewayProperties;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.gateway.PaymentCheckoutGateway;

/**
 * Coordinates one hosted Checkout Session for a recurring series.
 *
 * Financial values originate exclusively from trusted booking snapshots.
 * Existing attempts retain their original financial allocations.
 *
 * This service never confirms payment capture or booking completion.
 */
@Service
public class RecurringSeriesCheckoutService {

    private static final long STALE_RESERVATION_SECONDS = 300;

    private final RecurringSeriesPaymentPersistenceService persistenceService;
    private final RecurringSeriesCheckoutReservationService reservationService;
    private final RecurringPaymentPlanService planService;
    private final PaymentCheckoutGateway checkoutGateway;
    private final StripeCheckoutRedirectPolicy redirectPolicy;
    private final StripeGatewayProperties gatewayProperties;

    public RecurringSeriesCheckoutService(
            RecurringSeriesPaymentPersistenceService persistenceService,
            RecurringSeriesCheckoutReservationService reservationService,
            RecurringPaymentPlanService planService,
            PaymentCheckoutGateway checkoutGateway,
            StripeCheckoutRedirectPolicy redirectPolicy,
            StripeGatewayProperties gatewayProperties) {

        this.persistenceService =
                Objects.requireNonNull(persistenceService);

        this.reservationService =
                Objects.requireNonNull(reservationService);

        this.planService =
                Objects.requireNonNull(planService);

        this.checkoutGateway =
                Objects.requireNonNull(checkoutGateway);

        this.redirectPolicy =
                Objects.requireNonNull(redirectPolicy);

        this.gatewayProperties =
                Objects.requireNonNull(gatewayProperties);
    }

    public CheckoutResult checkout(
            String seriesId,
            String customerId) {

        requireOutsideTransaction();

        String normalizedSeriesId =
                requireIdentifier(seriesId, "Series ID");

        String normalizedCustomerId =
                requireIdentifier(customerId, "Customer ID");

        if (!gatewayProperties.isEnabled()) {
            throw new IllegalStateException(
                    "Stripe Checkout is disabled.");
        }

        var redirects = redirectPolicy.getConfiguredRedirects();

        String paymentId =
                RecurringSeriesPayment.initialPaymentId(
                        normalizedSeriesId);

        RecurringSeriesPayment payment =
                reservationService.findById(paymentId);

        if (payment == null) {

            payment = persistenceService.createInitialPayment(
                    normalizedSeriesId,
                    normalizedCustomerId);
        }

        validateOwnership(
                payment,
                normalizedSeriesId,
                normalizedCustomerId);

        if (payment.status()
                == RecurringSeriesPayment.Status.CAPTURED) {

            return pendingVerification(payment);
        }

        while (payment.status() == RecurringSeriesPayment.Status.FAILED
                && payment.checkoutExpiryVerifiedAt() != null) {

            payment = persistenceService.createReplacementPayment(
                    payment.id(),
                    normalizedSeriesId,
                    normalizedCustomerId);

            validateOwnership(payment,
                    normalizedSeriesId, normalizedCustomerId);
        }

        if (payment.status() == RecurringSeriesPayment.Status.CAPTURED) {
            return pendingVerification(payment);
        }

        requireInitiated(payment);

        if (payment.gatewayRef() != null) {

            return retrieveExistingSession(
                    payment,
                    normalizedSeriesId,
                    normalizedCustomerId);
        }

        if (payment.checkoutReservationToken() != null) {

            return recoverExistingReservation(
                    payment,
                    normalizedSeriesId,
                    normalizedCustomerId);
        }

        validatePayablePlan(payment, normalizedCustomerId);

        String token =
                reservationService.tryReserve(payment.id());

        if (token == null) {
            throw new IllegalStateException(
                    "Recurring Checkout initiation is already in progress.");
        }

        // Revalidate the trusted payable visits before submission.
        // Failures before submission can safely release this reservation.
        try {

            RecurringSeriesPayment reserved =
                    reloadPayment(payment.id());

            validateOwnership(
                    reserved,
                    normalizedSeriesId,
                    normalizedCustomerId);

            requireInitiated(reserved);

            if (!token.equals(reserved.checkoutReservationToken())
                    || !Boolean.FALSE.equals(
                            reserved.checkoutSubmissionStarted())
                    || reserved.gatewayRef() != null) {

                throw new IllegalStateException(
                        "Recurring Checkout reservation changed.");
            }

            validatePayablePlan(reserved, normalizedCustomerId);

        } catch (RuntimeException exception) {

            releaseBeforeSubmission(
                    payment.id(),
                    token,
                    exception);

            throw exception;
        }

        if (!reservationService.markSubmissionStarted(
                payment.id(), token)) {

            IllegalStateException exception =
                    new IllegalStateException(
                            "Recurring Checkout submission is no longer eligible.");

            releaseBeforeSubmission(
                    payment.id(),
                    token,
                    exception);

            throw exception;
        }

        // Once submission starts, ambiguous failures retain the
        // reservation. No replacement session is created automatically.
        var session = checkoutGateway.createCheckoutSession(
                payment.id(),
                payment.totalAmount(),
                payment.currency(),
                redirects.successUrl(),
                redirects.cancelUrl());

        if (session == null
                || session.sessionId() == null
                || !session.sessionId().matches("cs_[A-Za-z0-9_]+")
                || session.checkoutUrl() == null
                || session.checkoutUrl().isBlank()) {

            throw new IllegalStateException(
                    "Recurring Checkout gateway response is invalid.");
        }

        if (!reservationService.attachSession(
                payment.id(),
                token,
                session.sessionId())) {

            throw new IllegalStateException(
                    "Recurring Checkout attachment requires reconciliation.");
        }

        RecurringSeriesPayment persisted =
                reloadPayment(payment.id());

        validateOwnership(
                persisted,
                normalizedSeriesId,
                normalizedCustomerId);

        if (!session.sessionId().equals(persisted.gatewayRef())
                || persisted.checkoutReservationToken() != null) {

            throw new IllegalStateException(
                    "Recurring Checkout session persistence is inconsistent.");
        }

        if (persisted.status()
                == RecurringSeriesPayment.Status.CAPTURED) {

            return pendingVerification(persisted);
        }

        requireInitiated(persisted);

        validatePayablePlan(persisted, normalizedCustomerId);

        return new CheckoutResult(
                persisted.id(),
                CustomerCheckoutService.CheckoutState.CHECKOUT_READY,
                session.checkoutUrl());
    }

    private CheckoutResult recoverExistingReservation(
            RecurringSeriesPayment payment,
            String seriesId,
            String customerId) {

        String token = payment.checkoutReservationToken();

        if (Boolean.FALSE.equals(
                payment.checkoutSubmissionStarted())) {

            Instant staleBefore = Instant.now()
                    .minusSeconds(STALE_RESERVATION_SECONDS);

            if (payment.checkoutReservedAt() != null
                    && !payment.checkoutReservedAt()
                            .isAfter(staleBefore)) {

                reservationService.releaseUnsubmittedReservation(
                        payment.id(),
                        token);
            }

            // Never submit a replacement session in this recovery call.
            throw new IllegalStateException(
                    "Recurring Checkout recovery is pending. Retry later.");
        }

        if (!Boolean.TRUE.equals(
                payment.checkoutSubmissionStarted())
                || payment.checkoutReservedAt() == null) {

            throw new IllegalStateException(
                    "Recurring Checkout reservation is inconsistent.");
        }

        var recovered = checkoutGateway.findCheckoutSession(
                payment.id(),
                payment.totalAmount(),
                payment.currency(),
                payment.checkoutReservedAt());

        if (recovered.isEmpty()) {

            throw new IllegalStateException(
                    "Recurring Checkout recovery is pending. Retry later.");
        }

        var session = recovered.get();

        validateRecoveredSession(session);

        if (!reservationService.attachSession(
                payment.id(),
                token,
                session.sessionId())) {

            RecurringSeriesPayment latest =
                    reloadPayment(payment.id());

            if (!session.sessionId().equals(latest.gatewayRef())
                    || latest.checkoutReservationToken() != null) {

                throw new IllegalStateException(
                        "Recurring Checkout recovery requires reconciliation.");
            }
        }

        return retrieveExistingSession(
                reloadPayment(payment.id()),
                seriesId,
                customerId);
    }

    private CheckoutResult retrieveExistingSession(
            RecurringSeriesPayment payment,
            String seriesId,
            String customerId) {

        validateOwnership(payment, seriesId, customerId);

        if (payment.status()
                == RecurringSeriesPayment.Status.CAPTURED) {

            return pendingVerification(payment);
        }

        requireInitiated(payment);

        if (payment.gatewayRef() == null
                || payment.checkoutReservationToken() != null) {

            throw new IllegalStateException(
                    "Recurring Checkout session requires reconciliation.");
        }

        var session = checkoutGateway.retrieveCheckoutSession(
                payment.gatewayRef(),
                payment.id(),
                payment.totalAmount(),
                payment.currency());

        validateRecoveredSession(session);

        if (!payment.gatewayRef().equals(session.sessionId())) {

            throw new IllegalStateException(
                    "Recurring Checkout session identity mismatch.");
        }

        RecurringSeriesPayment latest =
                reloadPayment(payment.id());

        validateOwnership(latest, seriesId, customerId);

        if (!session.sessionId().equals(latest.gatewayRef())
                || latest.checkoutReservationToken() != null) {

            throw new IllegalStateException(
                    "Recurring Checkout session changed during retrieval.");
        }

        if (latest.status()
                == RecurringSeriesPayment.Status.CAPTURED) {

            return pendingVerification(latest);
        }

        requireInitiated(latest);

        if ("complete".equals(session.status())) {

            // Gateway session completion is not local capture evidence.
            return pendingVerification(latest);
        }

        // Open sessions must still match the original payable plan.
        // No actionable URL is exposed beyond the payment deadline.
        validatePayablePlan(latest, customerId);

        return new CheckoutResult(
                latest.id(),
                CustomerCheckoutService.CheckoutState.CHECKOUT_READY,
                session.checkoutUrl());
    }

    private void validatePayablePlan(
            RecurringSeriesPayment payment,
            String customerId) {

        if (Instant.now().isAfter(
                payment.plan().paymentDueAt())) {

            throw new IllegalStateException(
                    "Recurring payment deadline has elapsed.");
        }

        var currentPlan = planService.buildPlan(
                payment.plan().seriesId(),
                customerId);

        // The current plan is used for validation only.
        // Never replace persisted financial allocations.
        if (!payment.plan().equals(currentPlan)) {

            throw new IllegalStateException(
                    "Recurring payable visits or financial snapshots changed.");
        }

        if (Instant.now().isAfter(
                payment.plan().paymentDueAt())) {

            throw new IllegalStateException(
                    "Recurring payment deadline has elapsed.");
        }
    }

    private static void validateRecoveredSession(
            PaymentCheckoutGateway.RecoveredCheckoutSession session) {

        if (session == null
                || session.sessionId() == null
                || !session.sessionId().matches("cs_[A-Za-z0-9_]+")) {

            throw new IllegalStateException(
                    "Invalid recurring Checkout session.");
        }

        boolean completed =
                "complete".equals(session.status())
                        && ("paid".equals(session.paymentStatus())
                                || "unpaid".equals(session.paymentStatus()));

        boolean open =
                "open".equals(session.status())
                        && "unpaid".equals(session.paymentStatus())
                        && session.checkoutUrl() != null
                        && !session.checkoutUrl().isBlank();

        if (!completed && !open) {

            throw new IllegalStateException(
                    "Recurring Checkout session is not reusable.");
        }
    }

    private void releaseBeforeSubmission(
            String paymentId,
            String token,
            RuntimeException original) {

        try {

            if (!reservationService.releaseUnsubmittedReservation(
                    paymentId, token)) {

                original.addSuppressed(
                        new IllegalStateException(
                                "Recurring reservation could not be released safely."));
            }

        } catch (RuntimeException releaseFailure) {

            original.addSuppressed(releaseFailure);
        }
    }

    private RecurringSeriesPayment reloadPayment(String paymentId) {

        RecurringSeriesPayment payment =
                reservationService.findById(paymentId);

        if (payment == null) {

            throw new IllegalStateException(
                    "Recurring series payment is unavailable.");
        }

        return payment;
    }

    private static void validateOwnership(
            RecurringSeriesPayment payment,
            String seriesId,
            String customerId) {

        if (payment == null
                || !(payment.previousPaymentId() == null
                        ? RecurringSeriesPayment.initialPaymentId(seriesId)
                        : RecurringSeriesPayment.replacementPaymentId(
                                seriesId, payment.previousPaymentId()))
                        .equals(payment.id())
                || !seriesId.equals(payment.plan().seriesId())) {

            throw new IllegalStateException(
                    "Recurring series payment identity is invalid.");
        }

        if (!customerId.equals(payment.plan().customerId())) {

            throw new AccessDeniedException(
                    "Customer is not authorized to access this recurring payment.");
        }
    }

    private static void requireInitiated(
            RecurringSeriesPayment payment) {

        if (payment.status()
                != RecurringSeriesPayment.Status.INITIATED) {

            throw new IllegalStateException(
                    "Recurring series payment is not eligible for Checkout.");
        }
    }

    private static CheckoutResult pendingVerification(
            RecurringSeriesPayment payment) {

        return new CheckoutResult(
                payment.id(),
                CustomerCheckoutService.CheckoutState
                        .PAYMENT_VERIFICATION_PENDING,
                null);
    }

    private static void requireOutsideTransaction() {

        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive()) {

            throw new IllegalStateException(
                    "Recurring Checkout must run outside an active transaction.");
        }
    }

    private static String requireIdentifier(
            String value,
            String fieldName) {

        if (value == null || value.isBlank()) {

            throw new IllegalArgumentException(
                    fieldName + " must not be blank.");
        }

        return value.trim();
    }

    public record CheckoutResult(
            String paymentId,
            CustomerCheckoutService.CheckoutState state,
            String checkoutUrl) {
    }
}
