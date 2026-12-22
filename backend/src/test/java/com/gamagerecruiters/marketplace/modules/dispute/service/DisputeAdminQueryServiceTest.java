package com.gamagerecruiters.marketplace.modules.dispute.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.dto.DisputeChatHistoryResponse;
import com.gamagerecruiters.marketplace.modules.dispute.port.DisputeChatHistoryPort;
import com.gamagerecruiters.marketplace.modules.dispute.port.UserDirectoryPort;

/** Input checks of the admin list; nothing reaches the database when the input is invalid. */
@ExtendWith(MockitoExtension.class)
class DisputeAdminQueryServiceTest {

    @Mock
    private MongoTemplate mongoTemplate;
    @Mock
    private UserDirectoryPort userDirectory;

    private Throwable search(String status, String category, String q, LocalDate from, LocalDate to, String sort,
                             int page, int size) {
        DisputeAdminQueryService service = new DisputeAdminQueryService(mongoTemplate, userDirectory);
        return catchThrowable(() -> service.search(status, category, q, from, to, sort, page, size));
    }

    private static void assertBadRequest(Throwable thrown, String code) {
        assertThat(thrown).isInstanceOf(ApiException.class);
        assertThat(((ApiException) thrown).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(((ApiException) thrown).getErrorCode()).isEqualTo(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {"password", "createdAt,sideways", "createdAt,asc,extra", "$where", "description"})
    @DisplayName("sort: only whitelisted fields and asc/desc -> otherwise 400 INVALID_SORT")
    void sortWhitelist(String sort) {
        assertBadRequest(search(null, null, null, null, null, sort, 0, 20), "INVALID_SORT");
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    @DisplayName("sort: default createdAt desc, then _id for a stable order")
    void defaultSort() {
        assertThat(DisputeAdminQueryService.parseSort(null))
                .isEqualTo(Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "_id")));
        assertThat(DisputeAdminQueryService.parseSort("status,asc").getOrderFor("status").getDirection())
                .isEqualTo(Sort.Direction.ASC);
    }

    @ParameterizedTest
    @ValueSource(strings = {".*", "a b", "x{1}", "$ne",
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    @DisplayName("q: only id-like text (letters, digits, '_', '-', max 64) -> otherwise 400 INVALID_SEARCH_TEXT")
    void searchTextIsSafe(String q) {
        assertBadRequest(search(null, null, q, null, null, null, 0, 20), "INVALID_SEARCH_TEXT");
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    @DisplayName("filters: unknown status/category, from after to, page limits -> 400")
    void otherFilters() {
        assertBadRequest(search("WAITING", null, null, null, null, null, 0, 20), "INVALID_STATUS_FILTER");
        assertBadRequest(search(null, "BANANA", null, null, null, null, 0, 20), "INVALID_CATEGORY_FILTER");
        assertBadRequest(search(null, null, null, LocalDate.parse("2026-11-10"), LocalDate.parse("2026-11-01"),
                null, 0, 20), "INVALID_DATE_RANGE");
        assertBadRequest(search(null, null, null, null, null, null, -1, 20), "INVALID_PAGE_REQUEST");
        assertBadRequest(search(null, null, null, null, null, null, 0, 101), "INVALID_PAGE_REQUEST");
        verifyNoInteractions(mongoTemplate);
    }

    @Test
    @DisplayName("getChatHistory returns WP06 messages with resolved customer/provider sender roles")
    void getChatHistoryMapsParticipantsAndMessages() {
        Dispute dispute = org.mockito.Mockito.mock(Dispute.class);
        org.mockito.Mockito.when(dispute.isVisible()).thenReturn(true);
        org.mockito.Mockito.when(dispute.getBookingId()).thenReturn("bk-1");
        org.mockito.Mockito.when(dispute.getCustomerId()).thenReturn("cust-1");
        org.mockito.Mockito.when(dispute.getProviderId()).thenReturn("prov-1");
        org.mockito.Mockito.when(mongoTemplate.findById("dsp-1", Dispute.class)).thenReturn(dispute);
        org.mockito.Mockito.when(userDirectory.findDisplayName("cust-1")).thenReturn(Optional.of("Nimal Perera"));
        org.mockito.Mockito.when(userDirectory.findDisplayName("prov-1")).thenReturn(Optional.of("CleanPro"));

        DisputeChatHistoryPort chatPort = org.mockito.Mockito.mock(DisputeChatHistoryPort.class);
        Instant msgTime = Instant.parse("2026-12-04T10:00:00Z");
        org.mockito.Mockito.when(chatPort.getChatHistory("bk-1", 0, 50)).thenReturn(
                DisputeChatHistoryPort.Result.available(
                        List.of(new DisputeChatHistoryPort.ChatMessage(
                                "m-1", "cust-1", "Where are you?", "SENT", false, msgTime)),
                        0, 50, 1, 1));

        DisputeAdminQueryService service = new DisputeAdminQueryService(
                mongoTemplate, userDirectory, Optional.of(chatPort), Clock.fixed(msgTime, ZoneOffset.UTC));

        DisputeChatHistoryResponse res = service.getChatHistory("dsp-1", 0, 50);
        assertThat(res.available()).isTrue();
        assertThat(res.messages()).hasSize(1);
        assertThat(res.messages().get(0).senderName()).isEqualTo("Nimal Perera");
        assertThat(res.messages().get(0).senderRole()).isEqualTo("CUSTOMER");
        assertThat(res.messages().get(0).body()).isEqualTo("Where are you?");
    }
}
