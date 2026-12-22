package com.gamagerecruiters.marketplace.modules.payment.controller;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.payment.domain.RecurringSeriesPayment;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.*;

class RecurringCustomerCheckoutControllerTest {
    private final RecurringPaymentPlanService plans = mock(RecurringPaymentPlanService.class);
    private final RecurringSeriesCheckoutService checkout = mock(RecurringSeriesCheckoutService.class);
    private final RecurringSeriesCheckoutReservationService reservations = mock(RecurringSeriesCheckoutReservationService.class);
    private final PaymentRepository payments = mock(PaymentRepository.class);
    private RecurringCustomerCheckoutController controller(boolean enabled) {
        return new RecurringCustomerCheckoutController(plans, checkout, reservations, payments, enabled);
    }
    @Test
    void unauthenticatedRequestsAreRejected() {
        try (var auth = mockStatic(CurrentUser.class)) {
            auth.when(CurrentUser::getUserId).thenReturn(null);
            assertThrows(ApiException.class, () -> controller(true).quote("series-1"));
            assertThrows(ApiException.class, () -> controller(true).checkout("series-1"));
            assertThrows(ApiException.class, () -> controller(true).status("series-1"));
            verifyNoInteractions(plans, checkout, reservations, payments);
        }
    }
    @Test
    void disabledCheckoutRejectsQuoteAndSubmission() {
        try (var auth = mockStatic(CurrentUser.class)) {
            auth.when(CurrentUser::getUserId).thenReturn("customer-1");
            assertThrows(ApiException.class, () -> controller(false).quote("series-1"));
            assertThrows(ApiException.class, () -> controller(false).checkout("series-1"));
            verifyNoInteractions(plans, checkout, reservations, payments);
        }
    }
    @Test
    void blankSeriesIsRejectedBeforeAccess() {
        try (var auth = mockStatic(CurrentUser.class)) {
            auth.when(CurrentUser::getUserId).thenReturn("customer-1");
            assertThrows(ApiException.class, () -> controller(true).quote(" "));
            assertThrows(ApiException.class, () -> controller(true).checkout(" "));
            assertThrows(ApiException.class, () -> controller(true).status(" "));
            verifyNoInteractions(plans, checkout, reservations, payments);
        }
    }
    @Test
    void missingParentStatusIsRejectedEvenWhenCheckoutDisabled() {
        try (var auth = mockStatic(CurrentUser.class)) {
            auth.when(CurrentUser::getUserId).thenReturn("customer-1");
            assertThrows(ApiException.class, () -> controller(false).status("series-1"));
            verify(reservations).findById(RecurringSeriesPayment.initialPaymentId("series-1"));
            verifyNoInteractions(plans, checkout, payments);
        }
    }
    @Test
    void checkoutUsesAuthenticatedCustomerAndNoStore() {
        try (var auth = mockStatic(CurrentUser.class)) {
            auth.when(CurrentUser::getUserId).thenReturn("customer-1");
            var result = new RecurringSeriesCheckoutService.CheckoutResult("payment-1", CustomerCheckoutService.CheckoutState.CHECKOUT_READY, "https://checkout.stripe.com/test");
            when(checkout.checkout("series-1", "customer-1")).thenReturn(result);
            var response = controller(true).checkout(" series-1 ");
            assertSame(result, response.getBody());
            assertEquals("no-store", response.getHeaders().getCacheControl());
            verify(checkout).checkout("series-1", "customer-1");
        }
    }
}
