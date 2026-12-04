package com.gamagerecruiters.marketplace.modules.payment.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.io.StringWriter;
import java.io.Writer;

import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Verifies standalone financial report output limits and writer ownership.
 */
class BoundedReportWriterTest {

    @Test
    void acceptsOutputWithinLimit() throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 10);

        writer.write("hello");

        assertEquals("hello", delegate.toString());
    }

    @Test
    void acceptsOutputExactlyAtLimit() throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 5);

        writer.write("hello");

        assertEquals("hello", delegate.toString());
    }

    @Test
    void rejectsSingleWriteExceedingLimit() {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 5);

        assertThrows(
                ApiException.class,
                () -> writer.write("123456"));

        assertEquals("", delegate.toString());
    }

    @Test
    void enforcesCumulativeOutputLimit() throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 5);

        writer.write("123");
        writer.write("45");

        assertThrows(
                ApiException.class,
                () -> writer.write("6"));

        assertEquals("12345", delegate.toString());
    }

    @Test
    void rejectsOversizedWriteWithoutPartialAppend()
            throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 5);

        writer.write("12");

        assertThrows(
                ApiException.class,
                () -> writer.write("3456"));

        assertEquals("12", delegate.toString());

        writer.write("345");

        assertEquals("12345", delegate.toString());
    }

    @Test
    void countsOnlyRequestedCharacterRange()
            throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 3);

        writer.write(
                "abcdef".toCharArray(), 1, 3);

        assertEquals("bcd", delegate.toString());
    }

    @Test
    void countsUnicodeUsingUtf16CodeUnits()
            throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 3);

        String value = "\u0D85\uD83D\uDE00";

        writer.write(value);

        assertEquals(value, delegate.toString());

        assertThrows(
                ApiException.class,
                () -> writer.write("x"));
    }

    @Test
    void permitsEmptyWriteAtLimit() throws IOException {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 1);

        writer.write("a");
        writer.write("");

        assertEquals("a", delegate.toString());
    }

    @Test
    void rejectsInvalidCharacterRange() {

        StringWriter delegate = new StringWriter();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 10);

        assertThrows(
                IndexOutOfBoundsException.class,
                () -> writer.write(
                        new char[3], 2, 2));

        assertEquals("", delegate.toString());
    }

    @Test
    void rejectsNullDelegate() {

        assertThrows(
                NullPointerException.class,
                () -> new BoundedReportWriter(null));
    }

    @Test
    void rejectsNonPositiveLimits() {

        assertThrows(
                IllegalArgumentException.class,
                () -> new BoundedReportWriter(
                        new StringWriter(), 0));

        assertThrows(
                IllegalArgumentException.class,
                () -> new BoundedReportWriter(
                        new StringWriter(), -1));
    }

    @Test
    void flushDelegatesToUnderlyingWriter()
            throws IOException {

        Writer delegate = mock(Writer.class);

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 10);

        writer.flush();

        verify(delegate).flush();
        verify(delegate, never()).close();
    }

    @Test
    void closeDoesNotCloseCallerOwnedWriter()
            throws IOException {

        Writer delegate = mock(Writer.class);

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 10);

        writer.close();

        verify(delegate).flush();
        verify(delegate, never()).close();
    }

    @Test
    void propagatesUnderlyingWriteFailure()
            throws IOException {

        Writer delegate = mock(Writer.class);

        IOException failure = new IOException("Simulated writer failure");

        doThrow(failure)
                .when(delegate)
                .write(any(char[].class), anyInt(), anyInt());

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 10);

        IOException actual = assertThrows(
                IOException.class,
                () -> writer.write("hello"));

        assertSame(failure, actual);
    }

    @Test
    void propagatesUnderlyingFlushFailure()
            throws IOException {

        Writer delegate = mock(Writer.class);

        IOException failure = new IOException("Simulated flush failure");

        doThrow(failure).when(delegate).flush();

        BoundedReportWriter writer = new BoundedReportWriter(delegate, 10);

        IOException actual = assertThrows(
                IOException.class,
                writer::flush);

        assertSame(failure, actual);
    }
}