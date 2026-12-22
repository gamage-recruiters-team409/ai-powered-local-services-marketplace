package com.gamagerecruiters.marketplace.modules.payment.service;

import java.io.IOException;
import java.io.Writer;
import java.util.Objects;

import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Limits the number of characters written by a standalone financial report.
 *
 * <p>
 * The underlying writer remains owned by the caller and is never closed
 * by this wrapper.
 * </p>
 */
final class BoundedReportWriter extends Writer {

    private static final long MAX_REPORT_CHARACTERS = 8L * 1024 * 1024;

    private final Writer delegate;
    private final long maxCharacters;

    private long writtenCharacters;

    BoundedReportWriter(Writer delegate) {
        this(delegate, MAX_REPORT_CHARACTERS);
    }

    BoundedReportWriter(Writer delegate, long maxCharacters) {

        this.delegate = Objects.requireNonNull(
                delegate, "Writer is required");

        if (maxCharacters <= 0) {
            throw new IllegalArgumentException(
                    "Report character limit must be positive");
        }

        this.maxCharacters = maxCharacters;
    }

    @Override
    public void write(char[] buffer, int offset, int length)
            throws IOException {

        Objects.requireNonNull(buffer, "Buffer is required");

        Objects.checkFromIndexSize(
                offset, length, buffer.length);

        synchronized (lock) {

            if (length > maxCharacters - writtenCharacters) {
                throw new ApiException(
                        HttpStatus.BAD_REQUEST,
                        "EXPORT_LIMIT_EXCEEDED",
                        "Financial report exceeds the output size limit");
            }

            delegate.write(buffer, offset, length);

            writtenCharacters += length;
        }
    }

    @Override
    public void flush() throws IOException {

        synchronized (lock) {
            delegate.flush();
        }
    }

    @Override
    public void close() throws IOException {

        flush();
    }
}