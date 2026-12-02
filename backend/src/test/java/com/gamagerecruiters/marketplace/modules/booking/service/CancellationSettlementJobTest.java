package com.gamagerecruiters.marketplace.modules.booking.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.bson.Document;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationFinancialSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationPolicySnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.CancellationSettlementStatus;
import com.gamagerecruiters.marketplace.modules.booking.port.CancellationSettlementPort;
import com.mongodb.client.result.UpdateResult;

/** Hand-over rules of the WP05 → WP07 settlement job (real MongoDB: CancellationSettlementMongoIntegrationTest). */
@ExtendWith(MockitoExtension.class)
class CancellationSettlementJobTest {

    private static final Instant NOW = Instant.parse("2026-12-02T04:30:00Z");

    @Mock
    private MongoTemplate mongoTemplate;

    /** Records each call; fails the first {@code failures} calls. */
    static final class RecordingPort implements CancellationSettlementPort {
        final List<String> calls = new ArrayList<>();
        int failures;

        @Override
        public void settleBookingCancellation(String bookingId, BigDecimal refundAmount, BigDecimal penaltyAmount,
                                              String idempotencyKey) {
            calls.add(bookingId + "|" + refundAmount.toPlainString() + "|" + penaltyAmount.toPlainString() + "|"
                    + idempotencyKey);
            if (failures > 0) {
                failures--;
                throw new IllegalStateException("WP07 temporarily unavailable");
            }
        }
    }

    private CancellationSettlementJob job(CancellationSettlementPort port) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (port != null) {
            beans.addBean("cancellationSettlementPort", port);
        }
        return new CancellationSettlementJob(mongoTemplate, beans.getBeanProvider(CancellationSettlementPort.class),
                Clock.fixed(NOW, ZoneOffset.UTC), true);
    }

    static Booking pending(String id, String refund, String penalty) {
        Booking booking = new Booking();
        booking.setId(id);
        booking.setCancellationSettlement(new CancellationFinancialSnapshot(BookingParty.CUSTOMER, NOW,
                new BigDecimal("30.00"), new BigDecimal("6500.00"), "LKR", 100, new BigDecimal(refund), 0,
                new BigDecimal(penalty), new CancellationPolicySnapshot(24, 6, 50, 30),
                CancellationSettlementStatus.PENDING, null));
        return booking;
    }

    private void givenPending(Booking... bookings) {
        when(mongoTemplate.find(any(Query.class), eq(Booking.class))).thenReturn(List.of(bookings));
    }

    private void givenMarkAccepted(long modified) {
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(Booking.class)))
                .thenReturn(UpdateResult.acknowledged(1, modified, null));
    }

    @Test
    @DisplayName("Calls WP07 with the saved amounts and the fixed key cancel-<id>, then marks ACCEPTED")
    void handsOver() {
        RecordingPort port = new RecordingPort();
        givenPending(pending("b-1", "6500.00", "0.00"));
        givenMarkAccepted(1);

        CancellationSettlementJob.Result result = job(port).run();

        assertThat(port.calls).containsExactly("b-1|6500.00|0.00|cancel-b-1");
        assertThat(result.accepted()).isEqualTo(1);
        assertThat(result.failed()).isZero();
        verify(mongoTemplate).updateFirst(any(Query.class), any(Update.class), eq(Booking.class));
    }

    @Test
    @DisplayName("WP07 failure → stays PENDING, attempt counted and next try moved 1 min ahead; the others go through")
    void failureKeepsPendingAndBacksOff() {
        RecordingPort port = new RecordingPort();
        port.failures = 1;
        givenPending(pending("b-1", "6500.00", "0.00"), pending("b-2", "6500.00", "1950.00"));
        givenMarkAccepted(1);

        CancellationSettlementJob.Result result = job(port).run();

        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.accepted()).isEqualTo(1);
        assertThat(port.calls).containsExactly("b-1|6500.00|0.00|cancel-b-1", "b-2|6500.00|1950.00|cancel-b-2");
        ArgumentCaptor<Query> queries = ArgumentCaptor.forClass(Query.class);
        ArgumentCaptor<Update> updates = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate, times(2)).updateFirst(queries.capture(), updates.capture(), eq(Booking.class));
        // First update: the retry of b-1 (only while still PENDING), not an ACCEPTED mark.
        assertThat(queries.getAllValues().get(0).getQueryObject().get("id")).isEqualTo("b-1");
        assertThat(queries.getAllValues().get(0).getQueryObject().get("cancellationSettlement.settlementStatus"))
                .isEqualTo(CancellationSettlementStatus.PENDING);
        Document retry = (Document) updates.getAllValues().get(0).getUpdateObject().get("$set");
        assertThat(retry.get("settlementAttempts")).isEqualTo(1);
        assertThat(retry.get("settlementNextAttemptAt")).isEqualTo(NOW.plusSeconds(60));
        assertThat(retry).doesNotContainKey("cancellationSettlement.settlementStatus");
    }

    @Test
    @DisplayName("Saving the ACCEPTED mark fails → counted as a failed attempt for that booking only; the next is handed over")
    void acceptedMarkFailureDoesNotBlockOthers() {
        RecordingPort port = new RecordingPort();
        Booking first = pending("b-1", "6500.00", "0.00");
        first.setSettlementAttempts(3);
        givenPending(first, pending("b-2", "6500.00", "0.00"));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(Booking.class)))
                .thenThrow(new DataAccessResourceFailureException("write failed"))   // b-1 ACCEPTED mark
                .thenReturn(UpdateResult.acknowledged(1, 1L, null))                   // b-1 retry later
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));                  // b-2 ACCEPTED mark

        CancellationSettlementJob.Result result = job(port).run();

        assertThat(port.calls).hasSize(2);
        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.accepted()).isEqualTo(1);
        ArgumentCaptor<Update> updates = ArgumentCaptor.forClass(Update.class);
        verify(mongoTemplate, times(3)).updateFirst(any(Query.class), updates.capture(), eq(Booking.class));
        Document retry = (Document) updates.getAllValues().get(1).getUpdateObject().get("$set");
        // 4th failed attempt → 8 minutes.
        assertThat(retry.get("settlementAttempts")).isEqualTo(4);
        assertThat(retry.get("settlementNextAttemptAt")).isEqualTo(NOW.plusSeconds(8 * 60));
    }

    @Test
    @DisplayName("Even saving the retry fails → that booking is due again next run, the run goes on")
    void retrySaveFailureIsContained() {
        RecordingPort port = new RecordingPort();
        port.failures = 1;
        givenPending(pending("b-1", "6500.00", "0.00"), pending("b-2", "6500.00", "0.00"));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(Booking.class)))
                .thenThrow(new DataAccessResourceFailureException("write failed"))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        CancellationSettlementJob.Result result = job(port).run();

        assertThat(result.failed()).isEqualTo(1);
        assertThat(result.accepted()).isEqualTo(1);
    }

    @Test
    @DisplayName("Back-off: 1, 2, 4 … minutes, at most 6 hours")
    void retryDelay() {
        assertThat(CancellationSettlementJob.retryDelay(1)).isEqualTo(Duration.ofMinutes(1));
        assertThat(CancellationSettlementJob.retryDelay(2)).isEqualTo(Duration.ofMinutes(2));
        assertThat(CancellationSettlementJob.retryDelay(5)).isEqualTo(Duration.ofMinutes(16));
        assertThat(CancellationSettlementJob.retryDelay(9)).isEqualTo(Duration.ofMinutes(256));
        assertThat(CancellationSettlementJob.retryDelay(10)).isEqualTo(Duration.ofHours(6));
        assertThat(CancellationSettlementJob.retryDelay(500)).isEqualTo(Duration.ofHours(6));
    }

    @Test
    @DisplayName("Already marked by another run (0 modified) → not counted twice")
    void alreadyAcceptedElsewhere() {
        givenPending(pending("b-1", "6500.00", "0.00"));
        givenMarkAccepted(0);

        assertThat(job(new RecordingPort()).run().accepted()).isZero();
    }

    @Test
    @DisplayName("WP07 not connected yet → nothing called or changed, the bookings wait as PENDING")
    void notConnected() {
        givenPending(pending("b-1", "6500.00", "0.00"));

        CancellationSettlementJob.Result result = job(null).run();

        assertThat(result.waiting()).isEqualTo(1);
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(Booking.class));
    }

    @Test
    @DisplayName("Nothing pending → no WP07 call; switched off → scheduled run does nothing")
    void nothingPending() {
        RecordingPort port = new RecordingPort();
        givenPending();

        assertThat(job(port).run()).isEqualTo(new CancellationSettlementJob.Result(0, 0, 0));
        assertThat(port.calls).isEmpty();

        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        new CancellationSettlementJob(mongoTemplate, beans.getBeanProvider(CancellationSettlementPort.class),
                Clock.fixed(NOW, ZoneOffset.UTC), false).scheduledRun();
        verify(mongoTemplate, times(1)).find(any(Query.class), eq(Booking.class));
    }

    @Test
    @DisplayName("Due query: PENDING and next attempt not in the future, longest waiting first, at most 50")
    void dueQuery() {
        Query query = CancellationSettlementJob.dueQuery(NOW);

        assertThat(query.getQueryObject().get("cancellationSettlement.settlementStatus"))
                .isEqualTo(CancellationSettlementStatus.PENDING);
        assertThat(query.getQueryObject().get("settlementNextAttemptAt"))
                .isEqualTo(new Document("$not", new Document("$gt", NOW)));
        assertThat(query.getLimit()).isEqualTo(50);
        assertThat(query.getSortObject().keySet()).containsExactly("settlementNextAttemptAt", "id");
    }
}
