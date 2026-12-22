package com.gamagerecruiters.marketplace.modules.payment.service;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;

import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Enforces resource limits for one synchronous reconciliation export.
 * Exceeding a limit rejects the entire export rather than truncating it.
 */
public final class ReconciliationExportBudget {

    static final int MAX_RECORDS = 50_000;
    static final long MAX_ARCHIVE_BYTES = 25L * 1024 * 1024;

    private int records;

    /**
     * Includes one additional record to detect an exceeded limit.
     */
    int queryLimit() {
        return MAX_RECORDS - records + 1;
    }

    void consumeRecord() {
        if (records >= MAX_RECORDS) {
            throw limitExceeded();
        }

        records++;
    }

    public static OutputStream limitArchive(OutputStream delegate) {
        Objects.requireNonNull(delegate);

        return new OutputStream() {

            private long written;

            private void checkCapacity(int length) {
                if (length > MAX_ARCHIVE_BYTES - written) {
                    throw limitExceeded();
                }
            }

            @Override
            public void write(int value) throws IOException {
                checkCapacity(1);
                delegate.write(value);
                written++;
            }

            @Override
            public void write(
                    byte[] bytes,
                    int offset,
                    int length) throws IOException {

                Objects.checkFromIndexSize(
                        offset, length, bytes.length);

                checkCapacity(length);
                delegate.write(bytes, offset, length);
                written += length;
            }

            @Override
            public void flush() throws IOException {
                delegate.flush();
            }

            @Override
            public void close() throws IOException {
                delegate.flush();
            }
        };
    }

    private static ApiException limitExceeded() {
        return new ApiException(
                HttpStatus.BAD_REQUEST,
                "EXPORT_LIMIT_EXCEEDED",
                "Reconciliation export exceeds the record or archive "
                        + "size limit. Select a shorter reporting interval.");
    }
}