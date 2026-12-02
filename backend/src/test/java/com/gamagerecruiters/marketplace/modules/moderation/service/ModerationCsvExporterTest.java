package com.gamagerecruiters.marketplace.modules.moderation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;

class ModerationCsvExporterTest {

    private final ModerationService moderationService = mock(ModerationService.class);
    private final ModerationCsvExporter exporter = new ModerationCsvExporter(moderationService);

    @Test
    void returns503WhenCaseStoreUnavailable() {
        when(moderationService.casesForExport(any(), any(), any(), any(), anyInt()))
                .thenThrow(new RuntimeException("mongo down"));

        assertThatThrownBy(() -> exporter.export("mod-1", null, null, null, null))
                .isInstanceOf(ApiException.class)
                .satisfies(ex -> {
                    ApiException api = (ApiException) ex;
                    assertThat(api.getStatus().value()).isEqualTo(503);
                    assertThat(api.getErrorCode()).isEqualTo("MODERATION_EXPORT_SOURCE_UNAVAILABLE");
                });
    }

    @Test
    void neutralisesFormulaInjectionInReason() {
        ModerationCase c = ModerationCase.open(ContentType.MESSAGE, "msg-1", "author-1", "reporter-1",
                FlagSource.USER_REPORT, "=cmd|'/c calc'!A1", "note", Instant.parse("2026-12-01T00:00:00Z"));
        when(moderationService.casesForExport(any(), any(), any(), any(), anyInt())).thenReturn(List.of(c));

        ModerationCsvExporter.Export export = exporter.export("mod-1", null, null, null, null);
        String csv = new String(export.content(), StandardCharsets.UTF_8);

        // Leading '=' is neutralised with a prefixed quote so a spreadsheet never evaluates it as a formula.
        assertThat(csv).contains("'=cmd|'/c calc'!A1");
        assertThat(csv).doesNotContain(",=cmd");
        assertThat(export.rows()).isEqualTo(1);
    }

    @Test
    void escapesQuotesAndCommas() {
        assertThat(ModerationCsvExporter.cell("a,b")).isEqualTo("\"a,b\"");
        assertThat(ModerationCsvExporter.cell("she said \"hi\"")).isEqualTo("\"she said \"\"hi\"\"\"");
        assertThat(ModerationCsvExporter.cell("plain")).isEqualTo("plain");
    }
}
