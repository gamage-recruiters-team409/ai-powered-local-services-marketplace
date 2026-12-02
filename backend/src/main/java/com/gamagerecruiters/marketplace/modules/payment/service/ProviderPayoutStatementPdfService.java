package com.gamagerecruiters.marketplace.modules.payment.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.payment.domain.PayoutStatus;
import com.gamagerecruiters.marketplace.modules.payment.dto.ProviderPayoutStatementResponse;

/**
 * Generates an on-demand PDF for a verified, paid provider payout.
 * No financial records or generated files are persisted.
 */
@Service
public class ProviderPayoutStatementPdfService {

    private static final float MARGIN = 42;
    private static final float CONTENT_WIDTH = PDRectangle.A4.getWidth() - (2 * MARGIN);

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter
            .ofPattern("dd MMM yyyy, HH:mm:ss", Locale.ENGLISH)
            .withZone(ZoneId.of("Asia/Colombo"));

    /**
     * Retrieves an ownership-verified statement before rendering.
     */
    private final ProviderPayoutStatementService statementService;

    public ProviderPayoutStatementPdfService(
            ProviderPayoutStatementService statementService) {

        this.statementService = statementService;
    }

    public byte[] generate(
            String authenticatedUserId,
            String payoutId) {

        ProviderPayoutStatementResponse statement = statementService.getDownloadableStatement(
                authenticatedUserId, payoutId);

        if (statement.status() != PayoutStatus.PAID
                || !statement.downloadAvailable()
                || statement.paidAt() == null
                || statement.paidAmount() == null) {

            throw new ApiException(
                    HttpStatus.CONFLICT,
                    "PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
                    "Only confirmed paid payouts can be downloaded");
        }

        try (PDDocument document = new PDDocument();
                ByteArrayOutputStream output = new ByteArrayOutputStream()) {

            document.getDocumentInformation()
                    .setTitle("LocalServe Payout Statement");

            document.getDocumentInformation()
                    .setAuthor("LocalServe");

            try (StatementLayout layout = new StatementLayout(document)) {

                layout.openPage();

                layout.payoutInformation(statement);

                layout.space(12);

                layout.payoutTimeline(statement);

                layout.space(12);

                layout.heading("Itemized Earnings Included");

                layout.paragraph(
                        "The amounts below represent the actual portions "
                                + "of booking earnings allocated to this payout.");

                layout.space(8);

                layout.allocationTable(statement);

                layout.space(12);

                layout.ensureSpace(85);
                layout.heading("Penalty Deductions & Balance Adjustments");

                layout.informationBox(
                        "Historical bank destination, separate approval "
                                + "timestamps and penalty breakdowns are not "
                                + "available in the verified payout record.");

                layout.space(12);

                layout.payoutSummary(statement);

                layout.space(10);

                layout.paragraph(
                        "This statement reflects the confirmed payout "
                                + "and its verified financial allocations. "
                                + "It is not a bank-issued transfer receipt.");
            }

            document.save(output);

            return output.toByteArray();

        } catch (IOException | IllegalArgumentException exception) {

            throw new ApiException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "PAYOUT_STATEMENT_GENERATION_FAILED",
                    "Unable to generate payout statement");
        }
    }

    private static String formatDate(Instant value) {
        return value == null
                ? "Not available"
                : DATE_FORMAT.format(value);
    }

    private static String money(
            String currency,
            BigDecimal amount) {

        return currency + " "
                + String.format(Locale.US, "%,.2f", amount);
    }

    /**
     * Handles A4 layout, text wrapping and automatic pagination.
     */
    private static final class StatementLayout
            implements AutoCloseable {

        private final PDDocument document;

        private final PDFont regular = new PDType1Font(
                Standard14Fonts.FontName.HELVETICA);

        private final PDFont bold = new PDType1Font(
                Standard14Fonts.FontName.HELVETICA_BOLD);

        private PDPageContentStream stream;

        private float y;

        private int pageNumber;

        private StatementLayout(PDDocument document) {
            this.document = document;
        }

        private void openPage() throws IOException {

            finishPage();

            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);

            stream = new PDPageContentStream(document, page);
            pageNumber++;

            float top = PDRectangle.A4.getHeight() - 42;
            float right = MARGIN + CONTENT_WIDTH;

            roundedCard(MARGIN, top - 27, 27, 27, 5,
                    0, 128, 128, 0, 128, 128);

            setFillColor(255, 255, 255);
            writeText("LS", bold, 10, MARGIN + 7, top - 17);

            setFillColor(20, 35, 55);
            writeText("Local", bold, 16, MARGIN + 35, top - 13);

            setFillColor(0, 128, 128);
            writeText("Serve", bold, 16,
                    MARGIN + 35 + textWidth("Local", bold, 16),
                    top - 13);

            setFillColor(100, 116, 139);
            writeText("AI-Powered Local Services Marketplace",
                    regular, 7, MARGIN + 35, top - 25);

            setFillColor(0, 128, 128);
            rightText("PAYOUT STATEMENT", bold, 14, right, top - 13);

            setFillColor(100, 116, 139);
            rightText("Provider Earnings & Payouts",
                    regular, 8, right, top - 25);

            paidBadge(right - 39, top - 44);

            setStrokeColor(0, 128, 128);
            stream.setLineWidth(1);
            stream.moveTo(MARGIN, top - 56);
            stream.lineTo(right, top - 56);
            stream.stroke();

            setFillColor(20, 35, 55);
            y = top - 76;
        }

        private void ensureSpace(float required)
                throws IOException {

            if (y - required < 65) {
                openPage();
            }
        }

        private void heading(String value) throws IOException {

            ensureSpace(36);

            setFillColor(20, 35, 55);
            writeText(value, bold, 11, MARGIN, y);

            setStrokeColor(0, 128, 128);
            stream.setLineWidth(1);
            stream.moveTo(MARGIN, y - 5);
            stream.lineTo(MARGIN + 20, y - 5);
            stream.stroke();

            y -= 20;
        }

        private void field(String label, String value)
                throws IOException {

            String displayValue = printableText(value);
            float labelWidth = 155;
            float valueWidth = CONTENT_WIDTH - labelWidth;

            if (textWidth(label, bold, 10) <= labelWidth - 12
                    && textWidth(displayValue, regular, 10) <= valueWidth) {

                ensureSpace(22);

                writeText(label, bold, 10, MARGIN, y);

                writeText(
                        displayValue,
                        regular,
                        10,
                        MARGIN + labelWidth,
                        y);

                y -= 19;
                return;
            }

            // Preserve long identifiers using the existing wrapping logic.
            ensureSpace(35);
            line(label, true, 9);
            line(displayValue, false, 10);
            space(3);
        }

        private void payoutInformation(
                ProviderPayoutStatementResponse statement)
                throws IOException {

            float width = (CONTENT_WIDTH - 30) / 3;

            String type = statement.payoutType() == null
                    || statement.payoutType().isBlank()
                    ? "Not available"
                    : statement.payoutType().substring(0, 1)
                            .toUpperCase(Locale.ROOT)
                            + statement.payoutType().substring(1)
                                    .toLowerCase(Locale.ROOT);

            String[] labels = {
                    "Payout reference", "Payout type", "Payout status",
                    "Provider ID", "Currency", "Destination"
            };

            String[] values = {
                    statement.payoutId(), type, statement.status().name(),
                    statement.providerId(), statement.currency(),
                    "Not available"
            };

            java.util.List<java.util.List<String>> lines =
                    new java.util.ArrayList<>();

            for (String value : values) {
                lines.add(wrapAllocationCell(
                        printableText(value), bold, 9, width - 12));
            }

            int firstRows = Math.max(lines.get(0).size(),
                    Math.max(lines.get(1).size(), lines.get(2).size()));

            int secondRows = Math.max(lines.get(3).size(),
                    Math.max(lines.get(4).size(), lines.get(5).size()));

            float firstHeight = 29 + firstRows * 11;
            float secondHeight = 29 + secondRows * 11;
            float height = firstHeight + secondHeight;

            ensureSpace(height + 12);

            float top = y;
            float bottom = top - height;

            roundedCard(MARGIN, bottom, CONTENT_WIDTH, height, 7,
                    246, 248, 250, 222, 230, 238);

            for (int i = 0; i < labels.length; i++) {

                float x = MARGIN + 15 + (i % 3) * width;
                float labelY = top - 17
                        - (i < 3 ? 0 : firstHeight);

                setFillColor(100, 116, 139);
                writeText(labels[i], regular, 8, x, labelY);

                if (i == 2) {
                    paidBadge(x, labelY - 19);
                    continue;
                }

                if (i == 0) {
                    setFillColor(0, 128, 128);
                } else {
                    setFillColor(20, 35, 55);
                }

                float textY = labelY - 13;

                for (String valueLine : lines.get(i)) {
                    writeText(valueLine, bold, 9, x, textY);
                    textY -= 11;
                }
            }

            setStrokeColor(222, 230, 238);
            stream.setLineWidth(0.5f);
            stream.moveTo(MARGIN + 15, top - firstHeight);
            stream.lineTo(MARGIN + CONTENT_WIDTH - 15,
                    top - firstHeight);
            stream.stroke();

            y = bottom - 12;
        }

        private void payoutTimeline(
                ProviderPayoutStatementResponse statement)
                throws IOException {

            ensureSpace(112);
            heading("Payout Timeline");

            String[] labels = {
                    "Requested", "Last updated",
                    "Paid", "Time zone"
            };

            String[] values = {
                    formatDate(statement.requestedAt()),
                    formatDate(statement.updatedAt()),
                    formatDate(statement.paidAt()),
                    "Asia/Colombo (Sri Lanka)"
            };

            for (int i = 0; i < labels.length; i++) {

                float x = MARGIN + (i % 2) * CONTENT_WIDTH / 2;
                float labelY = y - (i / 2) * 33;

                setFillColor(100, 116, 139);
                writeText(labels[i], regular, 8, x, labelY);

                setFillColor(20, 35, 55);
                writeText(values[i], bold, 9, x, labelY - 13);
            }

            y -= 65;
        }

        private void allocationTable(
                ProviderPayoutStatementResponse statement)
                throws IOException {

            float bookingWidth = 170;
            float paymentWidth = 170;
            float amountWidth = CONTENT_WIDTH - bookingWidth - paymentWidth;

            float[] widths = {
                    bookingWidth,
                    paymentWidth,
                    amountWidth
            };

            String[] headers = {
                    "Booking ID",
                    "Payment ID",
                    "Allocated amount"
            };

            // Draw the table header.
            ensureSpace(40);
            drawAllocationTableHeader(widths, headers);

            int allocationNumber = 0;

            for (ProviderPayoutStatementResponse.AllocationItem allocation
                    : statement.allocations()) {

                String[] values = {
                        printableText(allocation.bookingId()),
                        printableText(allocation.paymentId()),
                        money(statement.currency(), allocation.allocatedAmount())
                };

                java.util.List<String>[] cellLines = new java.util.List[3];

                for (int column = 0; column < 3; column++) {
                    cellLines[column] = wrapAllocationCell(
                            values[column],
                            column == 2 ? bold : regular,
                            column == 2 ? 8 : 7,
                            widths[column] - 16);
                }

                int maxLines = Math.max(
                        cellLines[0].size(),
                        Math.max(
                                cellLines[1].size(),
                                cellLines[2].size()));

                float rowHeight = Math.max(26, maxLines * 11 + 12);

                if (y - rowHeight < 65) {
                    openPage();
                    drawAllocationTableHeader(widths, headers);
                }

                float rowTop = y;
                float rowBottom = rowTop - rowHeight;

                // Alternating row backgrounds.
                if (allocationNumber % 2 == 0) {
                    setFillColor(244, 248, 247);
                } else {
                    setFillColor(255, 255, 255);
                }

                stream.addRect(
                        MARGIN,
                        rowBottom,
                        CONTENT_WIDTH,
                        rowHeight);
                stream.fill();

                setStrokeColor(220, 230, 228);
                stream.setLineWidth(0.5f);

                stream.moveTo(MARGIN, rowBottom);
                stream.lineTo(MARGIN + CONTENT_WIDTH, rowBottom);
                stream.stroke();

                setFillColor(35, 45, 55);

                float columnX = MARGIN;

                for (int column = 0; column < 3; column++) {

                    if (column == 2) {
                        setFillColor(232, 247, 244);
                        stream.addRect(columnX, rowBottom,
                                widths[column], rowHeight);
                        stream.fill();
                        setFillColor(0, 128, 128);
                    } else {
                        setFillColor(20, 35, 55);
                    }

                    float textY = rowTop - 16;

                    for (String cellLine : cellLines[column]) {
                        writeText(
                                cellLine,
                                column == 2 ? bold : regular,
                                column == 2 ? 8 : 7,
                                columnX + 8,
                                textY);

                        textY -= 11;
                    }

                    columnX += widths[column];
                }

                setFillColor(35, 45, 55);

                y = rowBottom;
                allocationNumber++;
            }

            y -= 12;
        }

        private void drawAllocationTableHeader(
                float[] widths,
                String[] headers) throws IOException {

            float height = 24;
            float bottom = y - height;

            setFillColor(246, 248, 250);
            stream.addRect(MARGIN, bottom, CONTENT_WIDTH, height);
            stream.fill();

            setStrokeColor(222, 230, 238);
            stream.setLineWidth(0.5f);
            stream.addRect(MARGIN, bottom, CONTENT_WIDTH, height);
            stream.stroke();

            setFillColor(100, 116, 139);

            float x = MARGIN;

            for (int i = 0; i < headers.length; i++) {
                writeText(headers[i], bold, 8, x + 8, bottom + 8);
                x += widths[i];
            }

            setFillColor(20, 35, 55);
            y = bottom;
        }

        private java.util.List<String> wrapAllocationCell(
                String value,
                PDFont font,
                float fontSize,
                float maxWidth) throws IOException {

            java.util.List<String> lines = new java.util.ArrayList<>();
            StringBuilder current = new StringBuilder();

            for (String word : value.split(" +")) {

                if (word.isEmpty()) {
                    continue;
                }

                String candidate = current.length() == 0
                        ? word
                        : current + " " + word;

                if (textWidth(candidate, font, fontSize) <= maxWidth) {
                    current.setLength(0);
                    current.append(candidate);
                    continue;
                }

                if (current.length() > 0) {
                    lines.add(current.toString());
                    current.setLength(0);
                }

                for (int index = 0; index < word.length(); index++) {

                    String candidateCharacter =
                            current.toString() + word.charAt(index);

                    if (textWidth(candidateCharacter, font, fontSize)
                            > maxWidth && current.length() > 0) {

                        lines.add(current.toString());
                        current.setLength(0);
                    }

                    current.append(word.charAt(index));
                }
            }

            if (current.length() > 0) {
                lines.add(current.toString());
            }

            if (lines.isEmpty()) {
                lines.add("Not available");
            }

            return lines;
        }
        private void informationBox(String message)
                throws IOException {

            var lines = wrapAllocationCell(
                    printableText(message),
                    regular, 8, CONTENT_WIDTH - 24);

            float height = 16 + lines.size() * 11;

            ensureSpace(height + 8);

            roundedCard(MARGIN, y - height,
                    CONTENT_WIDTH, height, 5,
                    246, 248, 250, 222, 230, 238);

            setFillColor(20, 35, 55);

            float textY = y - 13;

            for (String value : lines) {
                writeText(value, regular, 8, MARGIN + 12, textY);
                textY -= 11;
            }

            y -= height + 8;
        }

        private void payoutSummary(
                ProviderPayoutStatementResponse statement)
                throws IOException {

            float width = CONTENT_WIDTH * 0.57f;
            float height = 103;

            ensureSpace(height + 10);

            float right = MARGIN + CONTENT_WIDTH;
            float x = right - width;
            float top = y;
            float bottom = top - height;

            roundedCard(x, bottom, width, height, 7,
                    232, 247, 244, 190, 232, 225);

            setFillColor(100, 116, 139);
            writeText("Requested amount", regular, 8,
                    x + 14, top - 20);

            setFillColor(20, 35, 55);
            rightText(money(statement.currency(),
                    statement.requestedAmount()),
                    regular, 9, right - 14, top - 20);

            setFillColor(100, 116, 139);
            writeText("Total allocated earnings", regular, 8,
                    x + 14, top - 40);

            setFillColor(20, 35, 55);
            rightText(money(statement.currency(),
                    statement.totalAllocatedAmount()),
                    regular, 9, right - 14, top - 40);

            setStrokeColor(190, 232, 225);
            stream.setLineWidth(0.6f);
            stream.moveTo(x + 14, top - 53);
            stream.lineTo(right - 14, top - 53);
            stream.stroke();

            setFillColor(0, 128, 128);
            writeText("Final Paid Amount", bold, 9,
                    x + 14, bottom + 32);

            paidBadge(x + 14, bottom + 10);

            setFillColor(0, 128, 128);

            String amount = money(statement.currency(),
                    statement.paidAmount());

            float size = 16;

            while (size > 8
                    && textWidth(amount, bold, size) > width - 28) {
                size--;
            }

            rightText(amount, bold, size,
                    right - 14, bottom + 12);

            setFillColor(20, 35, 55);
            y = bottom - 10;
        }

        private void rightText(String value, PDFont font,
                float size, float right, float baseline)
                throws IOException {

            writeText(value, font, size,
                    right - textWidth(value, font, size), baseline);
        }

        private void paidBadge(float x, float bottom)
                throws IOException {

            roundedCard(x, bottom, 39, 14, 7,
                    220, 252, 231, 220, 252, 231);

            setFillColor(22, 101, 52);
            writeText("PAID", bold, 7, x + 10, bottom + 4);
        }

        private void roundedCard(
                float x, float bottom, float width, float height,
                float radius,
                int red, int green, int blue,
                int borderRed, int borderGreen, int borderBlue)
                throws IOException {

            float r = Math.min(radius,
                    Math.min(width, height) / 2);

            float k = r * 0.55228475f;
            float right = x + width;
            float top = bottom + height;

            setFillColor(red, green, blue);
            setStrokeColor(borderRed, borderGreen, borderBlue);
            stream.setLineWidth(0.6f);

            stream.moveTo(x + r, bottom);
            stream.lineTo(right - r, bottom);

            stream.curveTo(right - r + k, bottom,
                    right, bottom + r - k, right, bottom + r);

            stream.lineTo(right, top - r);

            stream.curveTo(right, top - r + k,
                    right - r + k, top, right - r, top);

            stream.lineTo(x + r, top);

            stream.curveTo(x + r - k, top,
                    x, top - r + k, x, top - r);

            stream.lineTo(x, bottom + r);

            stream.curveTo(x, bottom + r - k,
                    x + r - k, bottom, x + r, bottom);

            stream.closePath();
            stream.fillAndStroke();

            setFillColor(20, 35, 55);
        }

        private void paragraph(String value)
                throws IOException {

            line(value, false, 10);
        }

        /**
         * Wraps normal text at word boundaries. Tokens wider than
         * the page are split without truncating their contents.
         */
        private void line(
                String value,
                boolean emphasized,
                float size) throws IOException {

            PDFont font = emphasized ? bold : regular;

            String text = printableText(value);

            StringBuilder current = new StringBuilder();

            for (String word : text.split(" +")) {

                if (word.isEmpty()) {
                    continue;
                }

                String candidate = current.length() == 0
                        ? word
                        : current.toString() + " " + word;

                if (textWidth(candidate, font, size)
                        <= CONTENT_WIDTH) {

                    current.setLength(0);
                    current.append(candidate);
                    continue;
                }

                if (current.length() > 0) {

                    drawLine(current.toString(), font, size);
                    current.setLength(0);
                }

                if (textWidth(word, font, size)
                        <= CONTENT_WIDTH) {

                    current.append(word);
                    continue;
                }

                // Preserve long financial identifiers without truncation.
                for (int index = 0; index < word.length(); index++) {

                    char character = word.charAt(index);

                    String fragment =
                            current.toString() + character;

                    if (textWidth(fragment, font, size)
                            > CONTENT_WIDTH
                            && current.length() > 0) {

                        drawLine(current.toString(), font, size);
                        current.setLength(0);
                    }

                    current.append(character);
                }
            }

            if (current.length() > 0) {
                drawLine(current.toString(), font, size);
            }
        }

        private float textWidth(
                String value,
                PDFont font,
                float size) throws IOException {

            return font.getStringWidth(value) / 1000f * size;
        }

        private void drawLine(
                String value,
                PDFont font,
                float size) throws IOException {

            ensureSpace(size + 8);

            writeText(value, font, size, MARGIN, y);

            y -= size + 6;
        }

        /**
         * Sets PDF fill color using standard 0-255 RGB values.
         */
        private void setFillColor(int red, int green, int blue) throws IOException {
            stream.setNonStrokingColor(
                    red / 255f,
                    green / 255f,
                    blue / 255f);
        }

        /**
         * Sets PDF stroke color using standard 0-255 RGB values.
         */
        private void setStrokeColor(int red, int green, int blue) throws IOException {
            stream.setStrokingColor(
                    red / 255f,
                    green / 255f,
                    blue / 255f);
        }
        private void writeText(
                String value,
                PDFont font,
                float size,
                float x,
                float positionY) throws IOException {

            stream.beginText();

            stream.setFont(font, size);

            stream.newLineAtOffset(x, positionY);

            stream.showText(value);

            stream.endText();
        }

        private void rule() throws IOException {

            ensureSpace(10);

            stream.setLineWidth(0.5f);

            stream.moveTo(MARGIN, y);

            stream.lineTo(MARGIN + CONTENT_WIDTH, y);

            stream.stroke();

            // Separate the rule from the next text baseline.
            y -= 14;
        }

        private void space(float amount) {
            y -= amount;
        }

        /**
         * Escapes unsupported characters instead of silently removing
         * them from financial identifiers.
         */
        private static String printableText(String value) {

            if (value == null) {
                return "Not available";
            }

            StringBuilder result = new StringBuilder();

            value.codePoints().forEach(codePoint -> {

                if (codePoint >= 32 && codePoint <= 126) {

                    result.appendCodePoint(codePoint);

                } else {

                    result.append(
                            String.format(
                                    Locale.ROOT,
                                    "[U+%04X]",
                                    codePoint));
                }
            });

            return result.toString();
        }

        private void finishPage() throws IOException {

            if (stream == null) {
                return;
            }

            try {

                writeText(
                        "LocalServe | Provider Payout Statement",
                        regular,
                        8,
                        MARGIN,
                        32);

                writeText(
                        "Page " + pageNumber,
                        regular,
                        8,
                        PDRectangle.A4.getWidth() - 85,
                        32);

            } finally {

                stream.close();

                stream = null;
            }
        }

        @Override
        public void close() throws IOException {
            finishPage();
        }
    }
}