package com.gamagerecruiters.marketplace.modules.payment.service;

import java.util.Locale;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Executes an explicitly selected Stripe payment reconciliation operation.
 *
 * Disabled by default and restricted to a single configured payment.
 * Remove the operational configuration after the recovery attempt.
 */
@Component
@ConditionalOnProperty(
        prefix = "app.payment.stripe.payment-reconciliation",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = false)
public class StripePaymentReconciliationRunner implements ApplicationRunner {

    private static final Logger log =
            LoggerFactory.getLogger(StripePaymentReconciliationRunner.class);

    private final StripePaymentReconciliationService reconciliationService;
    private final String paymentId;
    private final Operation operation;

    private enum Operation {
        RECONCILE,
        EXPIRE_CHECKOUT
    }

    public StripePaymentReconciliationRunner(
            StripePaymentReconciliationService reconciliationService,
            @Value("${app.payment.stripe.payment-reconciliation.payment-id:}")
            String paymentId,
            @Value("${app.payment.stripe.payment-reconciliation.operation:}")
            String operation) {

        this.reconciliationService =
                Objects.requireNonNull(reconciliationService);

        if (paymentId == null || paymentId.isBlank()) {
            throw new IllegalArgumentException(
                    "An explicit payment ID is required for reconciliation");
        }

        if (operation == null || operation.isBlank()) {
            throw new IllegalArgumentException(
                    "An explicit payment reconciliation operation is required");
        }

        this.paymentId = paymentId.trim();

        try {
            this.operation = Operation.valueOf(
                    operation.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException(
                    "Unsupported payment reconciliation operation",
                    exception);
        }
    }

    /**
     * Executes one operator-selected reconciliation attempt.
     * Unresolved financial states require operational investigation.
     */
    @Override
    public void run(ApplicationArguments args) {

        var result = switch (operation) {
            case RECONCILE ->
                    reconciliationService.reconcilePayment(paymentId);

            case EXPIRE_CHECKOUT ->
                    reconciliationService.expireCheckout(paymentId);
        };

        Objects.requireNonNull(
                result, "Payment reconciliation result is required");

        switch (result) {
            case CAPTURED, ALREADY_CAPTURED,
                    REFUND_SUCCEEDED, CHECKOUT_EXPIRED,
                    CHECKOUT_ALREADY_FINALIZED ->
                    log.info(
                            "Payment reconciliation attempt completed: operation={}, result={}",
                            operation, result);

            default ->
                    log.warn(
                            "Payment reconciliation requires further investigation: operation={}, result={}",
                            operation, result);
        }
    }
}