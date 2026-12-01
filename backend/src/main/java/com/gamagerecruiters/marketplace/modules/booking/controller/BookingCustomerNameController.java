package com.gamagerecruiters.marketplace.modules.booking.controller;

import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingCustomerNameService;

/** Customer short names for the provider's booking screens. */
@RestController
@RequestMapping(ApiPaths.API_V1 + "/bookings")
public class BookingCustomerNameController {

    private final BookingCustomerNameService nameService;

    public BookingCustomerNameController(BookingCustomerNameService nameService) {
        this.nameService = nameService;
    }

    /** GET /api/v1/bookings/customer-names?bookingIds=b1,b2 → { "b1": "Nimal P.", "b2": "Saman K." } */
    @GetMapping("/customer-names")
    @PreAuthorize("hasRole('PROVIDER')")
    public ResponseEntity<Map<String, String>> customerNames(@RequestParam(required = false) List<String> bookingIds) {
        return ResponseEntity.ok(nameService.customerNames(bookingIds));
    }
}
