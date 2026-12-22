package com.gamagerecruiters.marketplace.modules.moderation.service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;

/**
 * CSV export of moderation cases (GET /moderation/export.csv). Formula-injection safe (same cell rule as the other WP09
 * exporters), capped at {@link #MAX_ROWS} rows, and carrying ids / refs and already-shown fields only — never content
 * text or PII. If the case store is unavailable, it surfaces 503 rather than returning a header-only file.
 */
@Service
public class ModerationCsvExporter {

    static final int MAX_ROWS = 5000;
    private static final String FORMULA_START = "=+-@\t\r";
    private static final String HEADER =
            "caseId,contentType,contentRef,targetId,reporterId,flagSource,reason,aiScore,status,decisionBy,decisionAt,createdAt";

    private static final Logger log = LoggerFactory.getLogger(ModerationCsvExporter.class);

    private final ModerationService moderationService;

    public ModerationCsvExporter(ModerationService moderationService) {
        this.moderationService = moderationService;
    }

    public record Export(byte[] content, String filename, int rows, boolean truncated) {
    }

    public Export export(String actorId, CaseStatus status, ContentType type, Double minScore, String search) {
        List<ModerationCase> rows;
        try {
            rows = moderationService.casesForExport(status, type, minScore, search, MAX_ROWS + 1);
        } catch (RuntimeException ex) {
            log.warn("event=MODERATION_EXPORT_SOURCE_UNAVAILABLE actorId={} cause={}", actorId,
                    ex.getClass().getSimpleName());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "MODERATION_EXPORT_SOURCE_UNAVAILABLE",
                    "The moderation case store is currently unavailable; please try again shortly");
        }

        boolean truncated = rows.size() > MAX_ROWS;
        List<ModerationCase> capped = truncated ? rows.subList(0, MAX_ROWS) : rows;

        StringBuilder csv = new StringBuilder(HEADER).append("\r\n");
        for (ModerationCase c : capped) {
            csv.append(String.join(",",
                    cell(c.getId()),
                    cell(name(c.getContentType())),
                    cell(c.getContentRef()),
                    cell(c.getTargetId()),
                    cell(c.getReporterId()),
                    cell(name(c.getFlagSource())),
                    cell(c.getReason()),
                    cell(c.getAiScore() == null ? "" : String.valueOf(c.getAiScore())),
                    cell(name(c.getStatus())),
                    cell(c.getDecisionBy()),
                    cell(iso(c.getDecisionAt())),
                    cell(iso(c.getCreatedAt())))).append("\r\n");
        }
        log.info("event=MODERATION_EXPORTED actorId={} rows={} truncated={}", actorId, capped.size(), truncated);
        return new Export(csv.toString().getBytes(StandardCharsets.UTF_8), "moderation-cases.csv", capped.size(),
                truncated);
    }

    private static String name(Enum<?> value) {
        return value == null ? "" : value.name();
    }

    private static String iso(Instant instant) {
        return instant == null ? "" : instant.toString();
    }

    /** One CSV cell, safe against formula injection (RFC 4180 quoting). */
    static String cell(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String text = FORMULA_START.indexOf(value.charAt(0)) >= 0 ? "'" + value : value;
        if (text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0 || text.indexOf('\r') >= 0) {
            return '"' + text.replace("\"", "\"\"") + '"';
        }
        return text;
    }
}
