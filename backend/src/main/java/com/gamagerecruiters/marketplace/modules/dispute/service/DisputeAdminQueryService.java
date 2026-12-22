package com.gamagerecruiters.marketplace.modules.dispute.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.admin.service.PlatformSettingsService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.dispute.domain.BookingSyncState;
import com.gamagerecruiters.marketplace.modules.dispute.domain.Dispute;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeCategory;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeRules;
import com.gamagerecruiters.marketplace.modules.dispute.domain.DisputeStatus;
import com.gamagerecruiters.marketplace.modules.dispute.domain.SettlementState;
import com.gamagerecruiters.marketplace.modules.dispute.dto.AdminDisputeDetailResponse;
import com.gamagerecruiters.marketplace.modules.dispute.dto.AdminDisputeSummaryResponse;
import com.gamagerecruiters.marketplace.modules.dispute.dto.DisputeAdminSummaryResponse;
import com.gamagerecruiters.marketplace.modules.dispute.dto.DisputeChatHistoryResponse;
import com.gamagerecruiters.marketplace.modules.dispute.dto.DisputePageResponse;
import com.gamagerecruiters.marketplace.modules.dispute.mapper.DisputeMapper;
import com.gamagerecruiters.marketplace.modules.dispute.port.DisputeChatHistoryPort;
import com.gamagerecruiters.marketplace.modules.dispute.port.UserDirectoryPort;

/**
 * Admin read side of the disputes area (list with filters, summary counts, case detail). Role checks happen in the
 * controller. PENDING booking-sync records are never returned or counted.
 */
@Service
public class DisputeAdminQueryService {

    /** Ids are letters, digits, '_' and '-'; the search text must look like (the start of) one. */
    private static final Pattern SEARCH_TEXT = Pattern.compile("^[A-Za-z0-9_-]{1," + DisputeRules.MAX_SEARCH_TEXT_LENGTH + "}$");
    private static final Pattern OBJECT_ID = Pattern.compile("^[0-9a-fA-F]{24}$");

    /** Whitelisted sort keys (request value -> document field). */
    private static final Map<String, String> SORT_FIELDS = Map.of(
            "createdAt", "createdAt",
            "updatedAt", "updatedAt",
            "responseDueAt", "responseDueAt",
            "appealDeadline", "appealDeadline",
            "status", "status",
            "category", "category");
    public static final String DEFAULT_SORT = "createdAt,desc";

    private final MongoTemplate mongoTemplate;
    private final UserDirectoryPort userDirectory;
    private final Optional<DisputeChatHistoryPort> chatHistoryPort;
    private final Optional<PlatformSettingsService> platformSettings;
    private final Clock clock;

    @Autowired
    public DisputeAdminQueryService(MongoTemplate mongoTemplate,
                                    UserDirectoryPort userDirectory,
                                    Optional<DisputeChatHistoryPort> chatHistoryPort,
                                    Optional<PlatformSettingsService> platformSettings) {
        this(mongoTemplate, userDirectory, chatHistoryPort, platformSettings, Clock.systemUTC());
    }

    public DisputeAdminQueryService(MongoTemplate mongoTemplate,
                                    UserDirectoryPort userDirectory,
                                    Optional<DisputeChatHistoryPort> chatHistoryPort) {
        this(mongoTemplate, userDirectory, chatHistoryPort, Optional.empty(), Clock.systemUTC());
    }

    public DisputeAdminQueryService(MongoTemplate mongoTemplate, UserDirectoryPort userDirectory) {
        this(mongoTemplate, userDirectory, Optional.empty(), Optional.empty(), Clock.systemUTC());
    }

    DisputeAdminQueryService(MongoTemplate mongoTemplate, UserDirectoryPort userDirectory, Clock clock) {
        this(mongoTemplate, userDirectory, Optional.empty(), Optional.empty(), clock);
    }

    DisputeAdminQueryService(MongoTemplate mongoTemplate, UserDirectoryPort userDirectory,
                             Optional<DisputeChatHistoryPort> chatHistoryPort, Clock clock) {
        this(mongoTemplate, userDirectory, chatHistoryPort, Optional.empty(), clock);
    }

    DisputeAdminQueryService(MongoTemplate mongoTemplate, UserDirectoryPort userDirectory,
                             Optional<DisputeChatHistoryPort> chatHistoryPort,
                             Optional<PlatformSettingsService> platformSettings, Clock clock) {
        this.mongoTemplate = mongoTemplate;
        this.userDirectory = userDirectory;
        this.chatHistoryPort = chatHistoryPort;
        this.platformSettings = platformSettings != null ? platformSettings : Optional.empty();
        this.clock = clock;
    }

    /**
     * Admin list. {@code q} matches the case id exactly, or the start of the booking, customer or provider id.
     * {@code from}/{@code to} are inclusive UTC dates on createdAt. {@code sort} is "field" or "field,asc|desc".
     */
    public DisputePageResponse<AdminDisputeSummaryResponse> search(String status, String category, String q,
                                                              LocalDate from, LocalDate to, String sort,
                                                              int page, int size) {
        Pageable pageable = PageRequest.of(validPage(page, size), size, parseSort(sort));
        List<Criteria> filters = new ArrayList<>();
        filters.add(visible());
        if (hasText(status)) {
            filters.add(Criteria.where("status").is(parseEnum(DisputeStatus.class, status, "INVALID_STATUS_FILTER",
                    "Unknown dispute status")));
        }
        if (hasText(category)) {
            filters.add(Criteria.where("category").is(parseEnum(DisputeCategory.class, category,
                    "INVALID_CATEGORY_FILTER", "Unknown dispute category")));
        }
        if (hasText(q)) {
            filters.add(searchCriteria(q.strip()));
        }
        Criteria created = createdRange(from, to);
        if (created != null) {
            filters.add(created);
        }

        Query query = Query.query(new Criteria().andOperator(filters.toArray(Criteria[]::new)));
        long total = mongoTemplate.count(query, Dispute.class);
        List<Dispute> content = mongoTemplate.find(Query.of(query).with(pageable), Dispute.class);
        return DisputePageResponse.from(new PageImpl<>(content, pageable, total).map(DisputeMapper::toAdminSummary));
    }

    /** Current counts per open status, decisions made in the last 30 days, and settlements needing an admin. */
    public DisputeAdminSummaryResponse summary() {
        Instant since = clock.instant().minus(DisputeRules.SUMMARY_RESOLVED_WINDOW);
        return new DisputeAdminSummaryResponse(
                countStatus(DisputeStatus.UNDER_REVIEW),
                countStatus(DisputeStatus.AWAITING_RESPONSE),
                countStatus(DisputeStatus.APPEALED),
                mongoTemplate.count(Query.query(new Criteria().andOperator(visible(),
                        Criteria.where("decision.decidedAt").gte(since))), Dispute.class),
                since,
                mongoTemplate.count(Query.query(new Criteria().andOperator(visible(),
                        Criteria.where("settlement.state").in(SettlementState.MANUAL_REVIEW, SettlementState.REJECTED))),
                        Dispute.class));
    }

    public AdminDisputeDetailResponse getDetail(String disputeId) {
        Dispute dispute = mongoTemplate.findById(disputeId, Dispute.class);
        if (dispute == null || !dispute.isVisible()) {
            throw new ResourceNotFoundException("DISPUTE_NOT_FOUND", "Dispute not found");
        }
        return toAdminDetail(dispute);
    }

    public DisputeChatHistoryResponse getChatHistory(String disputeId, int page, int size) {
        int validPage = validPage(page, size);
        Dispute dispute = mongoTemplate.findById(disputeId, Dispute.class);
        if (dispute == null || !dispute.isVisible()) {
            throw new ResourceNotFoundException("DISPUTE_NOT_FOUND", "Dispute not found");
        }
        if (chatHistoryPort.isEmpty()) {
            return new DisputeChatHistoryResponse(
                    false, "Chat history will appear when messaging is connected.", List.of(), 0, size, 0, 0);
        }
        DisputeChatHistoryPort.Result result = chatHistoryPort.get().getChatHistory(dispute.getBookingId(), validPage, size);
        if (!result.available()) {
            return new DisputeChatHistoryResponse(
                    false, result.reason(), List.of(), 0, size, 0, 0);
        }

        String customerName = userDirectory.findDisplayName(dispute.getCustomerId()).orElse(null);
        String providerName = userDirectory.findDisplayName(dispute.getProviderId()).orElse(null);

        List<DisputeChatHistoryResponse.ChatMessageView> views = result.messages().stream()
                .map(msg -> {
                    String senderRole = null;
                    String senderName = null;
                    if (msg.senderId() != null && msg.senderId().equals(dispute.getCustomerId())) {
                        senderRole = "CUSTOMER";
                        senderName = customerName;
                    } else if (msg.senderId() != null && msg.senderId().equals(dispute.getProviderId())) {
                        senderRole = "PROVIDER";
                        senderName = providerName;
                    }
                    return new DisputeChatHistoryResponse.ChatMessageView(
                            msg.id(),
                            msg.senderId(),
                            senderName,
                            senderRole,
                            msg.body(),
                            msg.status(),
                            msg.flagged(),
                            msg.createdAt()
                    );
                })
                .toList();

        return new DisputeChatHistoryResponse(
                true,
                null,
                views,
                result.page(),
                result.size(),
                result.totalElements(),
                result.totalPages()
        );
    }

    /**
     * Admin view with the parties' display names (null when they cannot be read) and the signed-in admin's
     * {@link AdminDisputeDetailResponse.Actions}.
     */
    public AdminDisputeDetailResponse toAdminDetail(Dispute dispute) {
        Instant now = clock.instant();
        int configuredPenalty = platformSettings
                .map(s -> s.getInt("provider_penalty_pct", DisputeRules.PROVIDER_PENALTY_PERCENT))
                .orElse(DisputeRules.PROVIDER_PENALTY_PERCENT);
        return DisputeMapper.toAdminDetail(dispute,
                userDirectory.findDisplayName(dispute.getCustomerId()).orElse(null),
                userDirectory.findDisplayName(dispute.getProviderId()).orElse(null),
                now,
                actionsFor(dispute, CurrentUser.getUserId(), CurrentUser.getRole(), now),
                Math.max(0, Math.min(100, configuredPenalty)));
    }

    /**
     * Same rules as DisputeResolutionService: only ADMIN edits (SUPER_ADMIN is read-only); a decision is possible
     * while UNDER_REVIEW, or AWAITING_RESPONSE once the response window has passed; an appeal decision while
     * APPEALED, by an admin other than the one who made the decision.
     */
    static AdminDisputeDetailResponse.Actions actionsFor(Dispute dispute, String actorId, Role actorRole, Instant now) {
        if (actorRole != Role.ADMIN || actorId == null) {
            return new AdminDisputeDetailResponse.Actions(false, false, "VIEW_ONLY");
        }
        DisputeStatus status = dispute.getStatus();
        boolean windowPassed = dispute.getResponseDueAt() != null && !now.isBefore(dispute.getResponseDueAt());
        if (status == DisputeStatus.UNDER_REVIEW || (status == DisputeStatus.AWAITING_RESPONSE && windowPassed)) {
            return new AdminDisputeDetailResponse.Actions(true, false, null);
        }
        if (status == DisputeStatus.APPEALED) {
            boolean sameAdmin = dispute.getDecision() != null && actorId.equals(dispute.getDecision().getDecidedBy());
            return sameAdmin
                    ? new AdminDisputeDetailResponse.Actions(false, false, "SAME_ADMIN_AS_DECISION")
                    : new AdminDisputeDetailResponse.Actions(false, true, null);
        }
        if (status == DisputeStatus.RESOLVED || status == DisputeStatus.RESOLVED_FINAL
                || status == DisputeStatus.CLOSED) {
            return new AdminDisputeDetailResponse.Actions(false, false, "ALREADY_DECIDED");
        }
        return new AdminDisputeDetailResponse.Actions(false, false, "NOT_READY");
    }

    private long countStatus(DisputeStatus status) {
        return mongoTemplate.count(Query.query(new Criteria().andOperator(visible(),
                Criteria.where("status").is(status))), Dispute.class);
    }

    private static Criteria visible() {
        return Criteria.where("bookingSyncState").ne(BookingSyncState.PENDING);
    }

    private static Criteria searchCriteria(String q) {
        if (!SEARCH_TEXT.matcher(q).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SEARCH_TEXT",
                    "q must be 1 to " + DisputeRules.MAX_SEARCH_TEXT_LENGTH + " letters, digits, '_' or '-'");
        }
        // Validated above, so the prefix pattern contains no regex syntax.
        String prefix = "^" + q;
        List<Criteria> any = new ArrayList<>();
        if (OBJECT_ID.matcher(q).matches()) {
            any.add(Criteria.where("_id").is(q));
        }
        any.add(Criteria.where("bookingId").regex(prefix));
        any.add(Criteria.where("customerId").regex(prefix));
        any.add(Criteria.where("providerId").regex(prefix));
        return new Criteria().orOperator(any.toArray(Criteria[]::new));
    }

    private static Criteria createdRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "from must not be after to");
        }
        if (from == null && to == null) {
            return null;
        }
        Criteria criteria = Criteria.where("createdAt");
        if (from != null) {
            criteria = criteria.gte(from.atStartOfDay().toInstant(ZoneOffset.UTC));
        }
        if (to != null) {
            criteria = criteria.lt(to.plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC));
        }
        return criteria;
    }

    static Sort parseSort(String sort) {
        String value = hasText(sort) ? sort.strip() : DEFAULT_SORT;
        String[] parts = value.split(",", -1);
        String field = SORT_FIELDS.get(parts[0].strip());
        if (field == null || parts.length > 2) {
            throw invalidSort();
        }
        Sort.Direction direction = Sort.Direction.DESC;
        if (parts.length == 2) {
            String dir = parts[1].strip().toLowerCase(Locale.ROOT);
            if (!dir.equals("asc") && !dir.equals("desc")) {
                throw invalidSort();
            }
            direction = dir.equals("asc") ? Sort.Direction.ASC : Sort.Direction.DESC;
        }
        // Stable order for equal values.
        return Sort.by(direction, field).and(Sort.by(Sort.Direction.DESC, "_id"));
    }

    private static ApiException invalidSort() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_SORT",
                "sort must be one of " + String.join(", ", SORT_FIELDS.keySet().stream().sorted().toList())
                        + ", optionally followed by ',asc' or ',desc'");
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> type, String value, String code, String message) {
        try {
            return Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, code, message);
        }
    }

    private static int validPage(int page, int size) {
        if (page < 0 || size < 1 || size > DisputeRules.MAX_PAGE_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGE_REQUEST",
                    "page must be 0 or more and size must be between 1 and " + DisputeRules.MAX_PAGE_SIZE);
        }
        return page;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
