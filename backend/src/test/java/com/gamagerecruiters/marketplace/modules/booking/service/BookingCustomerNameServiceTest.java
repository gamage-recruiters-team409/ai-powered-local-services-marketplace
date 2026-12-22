package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.UserPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService.UserContact;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;

@ExtendWith(MockitoExtension.class)
class BookingCustomerNameServiceTest {

    @Mock
    private BookingRepository bookingRepository;

    @Mock
    private UserInternalService userInternalService;

    private BookingCustomerNameService service;

    @BeforeEach
    void setUp() {
        service = new BookingCustomerNameService(bookingRepository, userInternalService);
        UserPrincipal principal = new UserPrincipal("prov-1", "prov-1@test.local", Role.PROVIDER);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.getAuthorities()));
    }

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static Booking booking(String id, String providerId, String customerId) {
        Booking b = new Booking();
        b.setId(id);
        b.setProviderId(providerId);
        b.setCustomerId(customerId);
        return b;
    }

    private static UserContact contact(String id, String name) {
        return new UserContact(id, name, id + "@test.local", UserStatus.ACTIVE);
    }

    @Test
    @DisplayName("Short names only for the provider's own bookings; each customer is looked up once")
    void ownBookingsOnly() {
        when(bookingRepository.findAllById(anyList())).thenReturn(List.of(
                booking("b1", "prov-1", "cust-1"),
                booking("b2", "prov-1", "cust-1"),
                booking("b3", "prov-OTHER", "cust-2")));
        when(userInternalService.getContactById("cust-1")).thenReturn(contact("cust-1", "Nimal Perera"));

        assertThat(service.customerNames(List.of("b1", "b2", "b3", "missing")))
                .containsExactly(org.assertj.core.api.Assertions.entry("b1", "Nimal P."),
                        org.assertj.core.api.Assertions.entry("b2", "Nimal P."));
        verify(userInternalService, times(1)).getContactById("cust-1");
    }

    @Test
    @DisplayName("A customer whose name cannot be read is left out, the others are still returned")
    void unreadableCustomerSkipped() {
        when(bookingRepository.findAllById(anyList())).thenReturn(List.of(
                booking("b1", "prov-1", "cust-gone"), booking("b2", "prov-1", "cust-2")));
        when(userInternalService.getContactById("cust-gone"))
                .thenThrow(new ResourceNotFoundException("USER_NOT_FOUND", "User not found"));
        when(userInternalService.getContactById("cust-2")).thenReturn(contact("cust-2", "Saman"));

        assertThat(service.customerNames(List.of("b1", "b2"))).containsOnlyKeys("b2").containsEntry("b2", "Saman");
    }

    @Test
    @DisplayName("No ids → empty map without a database call; more than 50 → 400")
    void limits() {
        assertThat(service.customerNames(List.of(" ", ""))).isEmpty();
        assertThat(service.customerNames(null)).isEmpty();
        verifyNoInteractions(bookingRepository);

        List<String> tooMany = IntStream.range(0, 51).mapToObj(i -> "b" + i).toList();
        assertThatThrownBy(() -> service.customerNames(tooMany))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo("TOO_MANY_BOOKING_IDS"));
    }

    @Test
    @DisplayName("Short name: first name + last initial")
    void shortName() {
        assertThat(BookingCustomerNameService.shortName("Nimal Kumara Perera")).isEqualTo("Nimal P.");
        assertThat(BookingCustomerNameService.shortName("  dilani  rathnayake ")).isEqualTo("dilani R.");
        assertThat(BookingCustomerNameService.shortName("Kasun")).isEqualTo("Kasun");
        assertThat(BookingCustomerNameService.shortName(" ")).isNull();
    }
}
