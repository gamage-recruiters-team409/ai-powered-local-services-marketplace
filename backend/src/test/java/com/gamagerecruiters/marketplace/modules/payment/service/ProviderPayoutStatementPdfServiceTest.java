package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.stream.IntStream;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse.AllocationItem;

/**
 * Verifies PDF generation, financial content, pagination
 * and paid-only statement download protection.
 */
class ProviderPayoutStatementPdfServiceTest {

    private static final String PROVIDER_ID = "provider-1";
    private static final String PAYOUT_ID = "payout-1";

    private static final Instant REQUESTED_AT = Instant.parse("2026-11-20T08:00:00Z");

    private static final Instant PAID_AT = Instant.parse("2026-11-22T09:30:00Z");

    private ProviderPayoutStatementService statementService;

    private ProviderPayoutStatementPdfService pdfService;

    @BeforeEach
    void setUp() {
        statementService = mock(ProviderPayoutStatementService.class);

        pdfService = new ProviderPayoutStatementPdfService(
                statementService);
    }

    @Test
    void generatesValidPdfForVerifiedPaidPayout()
            throws IOException {

        stubPaidStatement(defaultAllocations());

        byte[] pdf = pdfService.generate(
                PROVIDER_ID, PAYOUT_ID);

        assertNotNull(pdf);
        assertTrue(pdf.length > 5);

        assertEquals(
                "%PDF-",
                new String(
                        pdf, 0, 5,
                        StandardCharsets.US_ASCII));

        try (PDDocument document = Loader.loadPDF(pdf)) {

            assertTrue(document.getNumberOfPages() >= 1);

            assertEquals(
                    "LocalServe Payout Statement",
                    document.getDocumentInformation().getTitle());
        }

        verify(statementService)
                .getDownloadableStatement(
                        PROVIDER_ID, PAYOUT_ID);

        verifyNoMoreInteractions(statementService);
    }

    @Test
    void generatesA4Pages() throws IOException {

        stubPaidStatement(defaultAllocations());

        byte[] pdf = pdfService.generate(
                PROVIDER_ID, PAYOUT_ID);

        try (PDDocument document = Loader.loadPDF(pdf)) {

            for (var page : document.getPages()) {

                assertEquals(
                        PDRectangle.A4.getWidth(),
                        page.getMediaBox().getWidth(),
                        0.01f);

                assertEquals(
                        PDRectangle.A4.getHeight(),
                        page.getMediaBox().getHeight(),
                        0.01f);
            }
        }
    }

    @Test
    void includesPayoutAndProviderIdentifiers()
            throws IOException {

        stubPaidStatement(defaultAllocations());

        String text = generateAndExtractText();

        assertTrue(text.contains("LocalServe"));
        assertTrue(text.contains("Payout Statement"));
        assertTrue(text.contains(PAYOUT_ID));
        assertTrue(text.contains(PROVIDER_ID));
        assertTrue(text.contains("Manual"));
        assertTrue(text.contains("PAID"));
        assertTrue(text.contains("LKR"));
    }

    @Test
    void includesExactFinancialAmounts()
            throws IOException {

        stubPaidStatement(defaultAllocations());

        String text = generateAndExtractText();

        assertTrue(text.contains("LKR 2,500.10"));
        assertTrue(text.contains("LKR 5,000.40"));
        assertTrue(text.contains("LKR 7,500.50"));

        assertTrue(text.contains("Final Paid Amount"));
        assertTrue(text.contains("Total allocated earnings"));
        assertTrue(text.contains("Requested amount"));
    }

    @Test
    void includesEveryBookingAndPaymentAllocation()
            throws IOException {

        stubPaidStatement(defaultAllocations());

        String text = generateAndExtractText();

        assertTrue(text.contains("booking-1"));
        assertTrue(text.contains("booking-2"));
        assertTrue(text.contains("payment-1"));
        assertTrue(text.contains("payment-2"));
        assertTrue(text.contains("Allocated amount"));
    }

    @Test
    void displaysTimestampsInSriLankaTimezone()
            throws IOException {

        stubPaidStatement(defaultAllocations());

        String text = generateAndExtractText();

        assertTrue(
                text.contains("20 Nov 2026, 13:30:00"));

        assertTrue(
                text.contains("22 Nov 2026, 15:00:00"));

        assertTrue(text.contains("Asia/Colombo"));
    }

    @Test
    void handlesMultiplePagesWithoutLosingAllocations()
            throws IOException {

        List<AllocationItem> allocations = IntStream.rangeClosed(1, 80)
                .mapToObj(index -> new AllocationItem(
                        String.format(
                                "booking-%03d",
                                index),
                        String.format(
                                "payment-%03d",
                                index),
                        new BigDecimal("100.25")))
                .toList();

        stubPaidStatement(allocations);

        byte[] pdf = pdfService.generate(
                PROVIDER_ID, PAYOUT_ID);

        try (PDDocument document = Loader.loadPDF(pdf)) {

            assertTrue(document.getNumberOfPages() > 1);

            String text = new PDFTextStripper()
                    .getText(document);

            for (AllocationItem allocation : allocations) {

                assertTrue(
                        text.contains(allocation.bookingId()),
                        "Missing booking: "
                                + allocation.bookingId());

                assertTrue(
                        text.contains(allocation.paymentId()),
                        "Missing payment: "
                                + allocation.paymentId());
            }

            assertTrue(text.contains("LKR 8,020.00"));

            for (int page = 1; page <= document.getNumberOfPages(); page++) {

                PDFTextStripper stripper = new PDFTextStripper();

                stripper.setStartPage(page);
                stripper.setEndPage(page);

                String pageText = stripper.getText(document);

                assertTrue(
                        pageText.contains("Page " + page));
            }
        }
    }

    @ParameterizedTest
    @EnumSource(value = PayoutStatus.class, names = "PAID", mode = EnumSource.Mode.EXCLUDE)
    void rejectsNonPaidStatements(PayoutStatus status) {

        BigDecimal amount = new BigDecimal("7500.50");

        BigDecimal paidAmount = status == PayoutStatus.FAILED
                ? new BigDecimal("0.00")
                : null;

        var statement = new ProviderPayoutStatementResponse(
                PAYOUT_ID,
                PROVIDER_ID,
                "MANUAL",
                "LKR",
                status,
                REQUESTED_AT,
                PAID_AT,
                null,
                defaultAllocations(),
                amount,
                amount,
                paidAmount,
                false);

        when(statementService.getDownloadableStatement(
                PROVIDER_ID, PAYOUT_ID))
                .thenReturn(statement);

        ApiException error = assertThrows(
                ApiException.class,
                () -> pdfService.generate(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(
                HttpStatus.CONFLICT,
                error.getStatus());
    }

    @Test
    void rejectsPaidStatementWhenDownloadIsUnavailable() {

        var statement = new ProviderPayoutStatementResponse(
                PAYOUT_ID,
                PROVIDER_ID,
                "MANUAL",
                "LKR",
                PayoutStatus.PAID,
                REQUESTED_AT,
                PAID_AT,
                PAID_AT,
                defaultAllocations(),
                new BigDecimal("7500.50"),
                new BigDecimal("7500.50"),
                new BigDecimal("7500.50"),
                false);

        when(statementService.getDownloadableStatement(
                PROVIDER_ID, PAYOUT_ID))
                .thenReturn(statement);

        ApiException error = assertThrows(
                ApiException.class,
                () -> pdfService.generate(
                        PROVIDER_ID, PAYOUT_ID));

        assertEquals(
                HttpStatus.CONFLICT,
                error.getStatus());
    }

    @Test
    void preservesOwnershipRejection() {

        ApiException rejection = new ApiException(
                HttpStatus.NOT_FOUND,
                "PAYOUT_NOT_FOUND",
                "Payout not found");

        when(statementService.getDownloadableStatement(
                PROVIDER_ID, PAYOUT_ID))
                .thenThrow(rejection);

        ApiException error = assertThrows(
                ApiException.class,
                () -> pdfService.generate(
                        PROVIDER_ID, PAYOUT_ID));

        assertSame(rejection, error);
    }

    @Test
    void preservesAuthenticationRejection() {

        ApiException rejection = new ApiException(
                HttpStatus.UNAUTHORIZED,
                "AUTHENTICATION_REQUIRED",
                "Authentication is required");

        when(statementService.getDownloadableStatement(
                null, PAYOUT_ID))
                .thenThrow(rejection);

        ApiException error = assertThrows(
                ApiException.class,
                () -> pdfService.generate(
                        null, PAYOUT_ID));

        assertSame(rejection, error);
    }

    @Test
    void safelyRepresentsUnsupportedIdentifierCharacters()
            throws IOException {

        stubPaidStatement(List.of(
                new AllocationItem(
                        "booking-\u0D85",
                        "payment-\uD83D\uDE00",
                        new BigDecimal("7500.50"))));

        String text = generateAndExtractText();

        assertTrue(text.contains("booking-[U+0D85]"));
        assertTrue(text.contains("payment-[U+1F600]"));
    }

    @Test
    void handlesLongIdentifiersWithoutTruncation()
            throws IOException {

        String bookingId = "booking-" + "A".repeat(200);

        stubPaidStatement(List.of(
                new AllocationItem(
                        bookingId,
                        "payment-1",
                        new BigDecimal("7500.50"))));

        String text = generateAndExtractText();

        String normalized = text.replaceAll("\\s+", "");

        assertTrue(normalized.contains(bookingId));
    }

    @Test
    void disclosesUnavailableHistoricalInformation()
            throws IOException {

        stubPaidStatement(defaultAllocations());

        String text = generateAndExtractText()
                .replaceAll("\\s+", " ");

        assertTrue(
                text.contains("Historical bank destination"));

        assertTrue(
                text.contains("penalty breakdowns"));

        assertTrue(
                text.contains(
                        "not a bank-issued transfer receipt"));
    }

    private List<AllocationItem> defaultAllocations() {

        return List.of(
                new AllocationItem(
                        "booking-1",
                        "payment-1",
                        new BigDecimal("2500.10")),

                new AllocationItem(
                        "booking-2",
                        "payment-2",
                        new BigDecimal("5000.40")));
    }

    private void stubPaidStatement(
            List<AllocationItem> allocations) {

        BigDecimal total = allocations.stream()
                .map(AllocationItem::allocatedAmount)
                .reduce(
                        new BigDecimal("0.00"),
                        BigDecimal::add);

        var statement = new ProviderPayoutStatementResponse(
                PAYOUT_ID,
                PROVIDER_ID,
                "MANUAL",
                "LKR",
                PayoutStatus.PAID,
                REQUESTED_AT,
                PAID_AT,
                PAID_AT,
                allocations,
                total,
                total,
                total,
                true);

        when(statementService.getDownloadableStatement(
                PROVIDER_ID, PAYOUT_ID))
                .thenReturn(statement);
    }

    private String generateAndExtractText()
            throws IOException {

        byte[] pdf = pdfService.generate(
                PROVIDER_ID, PAYOUT_ID);

        try (PDDocument document = Loader.loadPDF(pdf)) {

            return new PDFTextStripper()
                    .getText(document);
        }
    }
}