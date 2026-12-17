package com.gamagerecruiters.marketplace.common.http;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ContentDispositionHeadersTest {

    @Test
    void attachmentPreservesSafeExportFilename() {
        assertThat(ContentDispositionHeaders.attachment("audit-log-2026-11-30.csv"))
                .isEqualTo("attachment; filename=\"audit-log-2026-11-30.csv\"");
    }

    @Test
    void attachmentReplacesHeaderInjectionCharacters() {
        String header = ContentDispositionHeaders.attachment("report.csv\r\nX-Injected: \"yes\"");

        assertThat(header).isEqualTo("attachment; filename=\"report.csv__X-Injected___yes_\"");
        assertThat(header).doesNotContain("\r", "\n", "\"yes\"");
    }

    @Test
    void attachmentLimitsFilenameLength() {
        String header = ContentDispositionHeaders.attachment("a".repeat(300));

        assertThat(header).hasSize("attachment; filename=\"".length() + 255 + 1);
    }
}
