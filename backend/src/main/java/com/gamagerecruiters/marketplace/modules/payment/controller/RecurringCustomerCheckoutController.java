package com.gamagerecruiters.marketplace.modules.payment.controller;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringPaymentPlan;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.*;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/payments/series/{seriesId}")
@PreAuthorize("hasRole('CUSTOMER')")
public class RecurringCustomerCheckoutController {
    private final RecurringPaymentPlanService plans;
    private final RecurringSeriesCheckoutService checkout;
    private final RecurringSeriesCheckoutReservationService reservations;
    private final PaymentRepository payments;
    private final boolean enabled;

    public RecurringCustomerCheckoutController(RecurringPaymentPlanService plans,
            RecurringSeriesCheckoutService checkout,
            RecurringSeriesCheckoutReservationService reservations,
            PaymentRepository payments,
            @Value("${app.payment.customer-checkout.enabled:false}") boolean enabled) {
        this.plans = plans;
        this.checkout = checkout;
        this.reservations = reservations;
        this.payments = payments;
        this.enabled = enabled;
    }

    @GetMapping("/quote")
    public ResponseEntity<Quote> quote(@PathVariable String seriesId) {
        String customer = customer();
        requireEnabled();
        String id = series(seriesId);
        var existing = ownedPayment(id, customer);
        RecurringPaymentPlan plan = existing == null || (existing.status() == RecurringSeriesPayment.Status.FAILED
                && existing.checkoutExpiryVerifiedAt() != null)
                ? plans.buildPlan(id, customer) : existing.plan();
        return response(new Quote(id, plan.currency(), plan.totalAmount(), plan.paymentDueAt(),
                plan.allocations().stream().map(a -> new VisitQuote(a.bookingId(), a.amount())).toList()));
    }

    @PostMapping("/checkout")
    public ResponseEntity<RecurringSeriesCheckoutService.CheckoutResult> checkout(@PathVariable String seriesId) {
        String customer = customer();
        requireEnabled();
        return response(checkout.checkout(series(seriesId), customer));
    }

    @GetMapping("/status")
    public ResponseEntity<SeriesStatus> status(@PathVariable String seriesId) {
        String customer = customer();
        String id = series(seriesId);
        var parent = ownedPayment(id, customer);
        if (parent == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "SERIES_PAYMENT_NOT_FOUND", "Recurring payment is unavailable");
        }
        var visits = parent.plan().allocations().stream().map(a -> {
            var payment = payments.findById(com.gamagerecruiters.marketplace.modules.payment.domain.BookingPaymentIdentity.recurringVisitPaymentId(a.bookingId(), parent.plan().seriesId(), parent.id())).orElseThrow(RecurringCustomerCheckoutController::inconsistent);
            if (!parent.id().equals(payment.getRecurringSeriesPaymentId())
                    || !customer.equals(payment.getCustomerId())
                    || !a.bookingId().equals(payment.getBookingId())
                    || !a.currency().equals(payment.getCurrency())
                    || payment.getAmount() == null || a.amount().compareTo(payment.getAmount()) != 0
                    || payment.getStatus() == null || payment.getRefundedAmount() == null
                    || payment.getRefundedAmount().signum() < 0
                    || payment.getRefundedAmount().compareTo(a.amount()) > 0) {
                throw inconsistent();
            }
            return new VisitStatus(a.bookingId(), payment.getId(), a.amount(), payment.getRefundedAmount(), payment.getStatus().name());
        }).toList();
        return response(new SeriesStatus(parent.id(), id, parent.status().name(), parent.currency(), parent.totalAmount(), visits));
    }

    private RecurringSeriesPayment ownedPayment(String id, String customer) {
        var payment = reservations.findById(
                RecurringSeriesPayment.initialPaymentId(id));

        while (payment != null) {
            if (!customer.equals(payment.plan().customerId())
                    || !id.equals(payment.plan().seriesId())) {
                throw new ApiException(HttpStatus.NOT_FOUND,
                        "SERIES_PAYMENT_NOT_FOUND",
                        "Recurring payment is unavailable");
            }

            if (payment.status() != RecurringSeriesPayment.Status.FAILED
                    || payment.checkoutExpiryVerifiedAt() == null) {
                return payment;
            }

            var next = reservations.findById(
                    RecurringSeriesPayment.replacementPaymentId(
                            id, payment.id()));

            if (next == null) {
                return payment;
            }

            if (!payment.id().equals(next.previousPaymentId())) {
                throw inconsistent();
            }

            payment = next;
        }

        return null;
    }

    private static ApiException inconsistent() {
        return new ApiException(HttpStatus.CONFLICT, "SERIES_PAYMENT_INCONSISTENT", "Recurring payment requires verification");
    }
    private void requireEnabled() {
        if (!enabled) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "CUSTOMER_CHECKOUT_DISABLED", "Customer Checkout is currently unavailable");
    }
    private static String customer() {
        String id = CurrentUser.getUserId();
        if (id == null || id.isBlank()) throw new ApiException(HttpStatus.UNAUTHORIZED, "AUTHENTICATION_REQUIRED", "Authentication is required");
        return id.trim();
    }
    private static String series(String id) {
        if (id == null || id.isBlank()) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SERIES_ID", "Series ID must not be blank");
        return id.trim();
    }
    private static <T> ResponseEntity<T> response(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
    public record VisitQuote(String bookingId, BigDecimal amount) {}
    public record Quote(String seriesId, String currency, BigDecimal totalAmount, Instant paymentDueAt, List<VisitQuote> visits) {}
    public record VisitStatus(String bookingId, String paymentId, BigDecimal amount, BigDecimal refundedAmount, String status) {}
    public record SeriesStatus(String paymentId, String seriesId, String parentStatus, String currency, BigDecimal totalAmount, List<VisitStatus> visits) {}
}
