package com.gamagerecruiters.marketplace.modules.booking.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.security.OwnershipChecker;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingDeclineReason;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingParty;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingPriceSnapshot;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingSeries;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CancelSeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.CreateBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.CreateSeriesRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.DeclineBookingRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDecisionResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesDetailsResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewRequest;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesPreviewResponse;
import com.gamagerecruiters.marketplace.modules.booking.dto.SeriesResponse;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.listing.dto.PriceSnapshotResponse;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

/**
 * Recurring bookings (C-10, UC-13): one {@link BookingSeries} + one normal booking per visit.
 * <ul>
 *   <li>Preview: generates the dates and checks each slot; nothing saved.</li>
 *   <li>Create: the customer's final list of visits, all or nothing – in one MongoDB transaction that claims the
 *       provider booking guard (the same serialisation as single bookings), every slot is re-checked before any
 *       visit is saved. All visits share one response deadline, based on the first visit.</li>
 *   <li>The provider accepts or declines the whole series once; single-visit decisions are refused for series
 *       visits, so a series is never half accepted. Accepted visits share one payment deadline.</li>
 * </ul>
 * One notification per series action (for the first visit), not one per visit.
 */
@Service
public class BookingSeriesServiceImpl implements BookingSeriesService {

    private static final Logger log = LoggerFactory.getLogger(BookingSeriesServiceImpl.class);
    private static final DateTimeFormatter LOCAL_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter VISIT_LABEL = DateTimeFormatter.ofPattern("EEE d MMM HH:mm", Locale.ENGLISH);

    private final BookingRequestServiceImpl requestService;
    private final BookingRepository bookingRepository;
    private final MongoTemplate mongoTemplate;
    private final SlotService slotService;
    private final ProviderBookingGuard providerBookingGuard;
    private final BookingReferenceGenerator referenceGenerator;
    private final ProviderVerificationFacade providerVerification;
    private final BookingPaymentPolicy paymentPolicy;
    private final SeriesPolicy seriesPolicy;
    private final BookingNotifier notifier;
    private final CancellationTracker cancellationTracker;
    private final CancellationPolicy cancellationPolicy;
    private final Clock clock;

    @Autowired
    public BookingSeriesServiceImpl(BookingRequestServiceImpl requestService, BookingRepository bookingRepository,
                                    MongoTemplate mongoTemplate, SlotService slotService,
                                    ProviderBookingGuard providerBookingGuard,
                                    BookingReferenceGenerator referenceGenerator,
                                    ProviderVerificationFacade providerVerification,
                                    BookingPaymentPolicy paymentPolicy, SeriesPolicy seriesPolicy,
                                    BookingNotifier notifier, CancellationTracker cancellationTracker,
                                    CancellationPolicy cancellationPolicy) {
        this(requestService, bookingRepository, mongoTemplate, slotService, providerBookingGuard, referenceGenerator,
                providerVerification, paymentPolicy, seriesPolicy, notifier, cancellationTracker, cancellationPolicy,
                Clock.systemUTC());
    }

    BookingSeriesServiceImpl(BookingRequestServiceImpl requestService, BookingRepository bookingRepository,
                             MongoTemplate mongoTemplate, SlotService slotService,
                             ProviderBookingGuard providerBookingGuard, BookingReferenceGenerator referenceGenerator,
                             ProviderVerificationFacade providerVerification, BookingPaymentPolicy paymentPolicy,
                             SeriesPolicy seriesPolicy, BookingNotifier notifier,
                             CancellationTracker cancellationTracker, CancellationPolicy cancellationPolicy,
                             Clock clock) {
        this.requestService = requestService;
        this.bookingRepository = bookingRepository;
        this.mongoTemplate = mongoTemplate;
        this.slotService = slotService;
        this.providerBookingGuard = providerBookingGuard;
        this.referenceGenerator = referenceGenerator;
        this.providerVerification = providerVerification;
        this.paymentPolicy = paymentPolicy;
        this.seriesPolicy = seriesPolicy;
        this.notifier = notifier;
        this.cancellationTracker = cancellationTracker;
        this.cancellationPolicy = cancellationPolicy;
        this.clock = clock;
    }

    // ---------- preview ----------

    @Override
    public SeriesPreviewResponse preview(SeriesPreviewRequest request) {
        String customerId = currentUserId();
        int visits = request.visits();
        if (visits < SeriesPolicy.MIN_VISITS || visits > seriesPolicy.maxVisits()) {
            throw badRequest("INVALID_VISIT_COUNT", "A recurring booking has " + SeriesPolicy.MIN_VISITS + " to "
                    + seriesPolicy.maxVisits() + " visits");
        }
        ZonedDateTime first = request.firstSlotStart().atZone(SlotServiceImpl.BUSINESS_ZONE);
        LocalDate lastAllowed = first.toLocalDate().plusMonths(seriesPolicy.maxMonths());
        List<Instant> starts = new ArrayList<>();
        for (int i = 0; i < visits; i++) {
            LocalDate date = request.frequency().dateOf(first.toLocalDate(), i);
            if (date.isAfter(lastAllowed)) {
                throw badRequest("SERIES_TOO_LONG", "With this frequency at most " + i + " visits fit within "
                        + seriesPolicy.maxMonths() + " months");
            }
            starts.add(date.atTime(first.toLocalTime()).atZone(SlotServiceImpl.BUSINESS_ZONE).toInstant());
        }

        PriceSnapshotResponse listing = requestService.checkBookable(customerId, request.providerId(),
                request.listingId(), request.addOnIds(), 0);
        int duration = BookingDurationPolicy.toScheduledMinutes(listing.totalDurationMin());

        List<SeriesPreviewResponse.Visit> result = new ArrayList<>();
        for (int i = 0; i < starts.size(); i++) {
            Instant start = starts.get(i);
            ZonedDateTime local = start.atZone(SlotServiceImpl.BUSINESS_ZONE);
            boolean available = slotService.isSlotAvailable(request.providerId(), start, duration);
            result.add(new SeriesPreviewResponse.Visit(i + 1, start, LOCAL_DATE.format(local),
                    LOCAL_TIME.format(local), LOCAL_TIME.format(local.plusMinutes(duration)), available));
        }
        return new SeriesPreviewResponse(request.providerId(), request.listingId(), request.frequency(), duration,
                listing.totalPrice(), BookingPriceSnapshot.PLATFORM_CURRENCY, seriesPolicy.maxVisits(), seriesPolicy.maxMonths(),
                result.stream().filter(SeriesPreviewResponse.Visit::available).count(), result);
    }

    // ---------- create ----------

    @Override
    public SeriesResponse create(CreateSeriesRequest request) {
        String customerId = currentUserId();
        List<Instant> starts = validateVisits(request.visitStarts());
        // Gates of a normal booking request, counting every visit against the cancellation limit.
        PriceSnapshotResponse listing = requestService.checkBookable(customerId, request.providerId(),
                request.listingId(), request.addOnIds(), starts.size());

        Created created = createInTransactionWithRetry(customerId, request, starts, listing);

        log.info("event=SERIES_CREATED ref={} provider={} visits={}", created.series().getRef(),
                created.series().getProviderId(), created.visits().size());
        notifier.requestReceived(created.visits().get(0));
        notifier.bookingCreated(created.visits().get(0));
        return toResponse(created);
    }

    /** Sorted, 2..max visits, one per day, all within max-months of the first. */
    List<Instant> validateVisits(List<Instant> visitStarts) {
        List<Instant> starts = new ArrayList<>(visitStarts);
        starts.sort(Comparator.naturalOrder());
        if (starts.size() < SeriesPolicy.MIN_VISITS || starts.size() > seriesPolicy.maxVisits()) {
            throw badRequest("INVALID_VISIT_COUNT", "A recurring booking has " + SeriesPolicy.MIN_VISITS + " to "
                    + seriesPolicy.maxVisits() + " visits");
        }
        LocalDate firstDate = starts.get(0).atZone(SlotServiceImpl.BUSINESS_ZONE).toLocalDate();
        LocalDate lastAllowed = firstDate.plusMonths(seriesPolicy.maxMonths());
        Set<LocalDate> days = new HashSet<>();
        for (Instant start : starts) {
            LocalDate date = start.atZone(SlotServiceImpl.BUSINESS_ZONE).toLocalDate();
            if (!days.add(date)) {
                throw badRequest("DUPLICATE_VISIT_DAY", "Only one visit per day is allowed in a recurring booking");
            }
            if (date.isAfter(lastAllowed)) {
                throw badRequest("SERIES_TOO_LONG", "All visits must be within " + seriesPolicy.maxMonths()
                        + " months of the first visit");
            }
        }
        return starts;
    }

    private record Created(BookingSeries series, List<Booking> visits) {
    }

    private Created createInTransactionWithRetry(String customerId, CreateSeriesRequest request, List<Instant> starts,
                                                 PriceSnapshotResponse listing) {
        int duration = BookingDurationPolicy.toScheduledMinutes(listing.totalDurationMin());
        int referenceCollisions = 0;
        providerBookingGuard.ensureExists(request.providerId(), now());
        requestService.ensureCustomerGuard(customerId, now());
        for (int attempt = 1; attempt <= BookingRequestServiceImpl.MAX_TRANSACTION_ATTEMPTS; attempt++) {
            Instant now = now();
            try {
                return requestService.transactions().execute(status -> {
                    providerBookingGuard.claim(request.providerId(), now);
                    // Customer-level limit inside the same transaction, counting every visit (PR #73 review F1).
                    requestService.claimCustomerAndCheckLimit(customerId, starts.size(), now);
                    for (int i = 0; i < starts.size(); i++) {
                        if (!slotService.isSlotAvailable(request.providerId(), starts.get(i), duration)) {
                            throw new ResourceConflictException("SERIES_SLOT_UNAVAILABLE", "Visit " + (i + 1)
                                    + " (" + VISIT_LABEL.format(starts.get(i).atZone(SlotServiceImpl.BUSINESS_ZONE))
                                    + ") is no longer available. Please pick another time or skip it.");
                        }
                    }
                    BookingSeries series = new BookingSeries();
                    series.setRef(referenceGenerator.nextSeries(now));
                    series.setCustomerId(customerId);
                    series.setProviderId(request.providerId());
                    series.setListingId(request.listingId());
                    series.setFrequency(request.frequency());
                    series.setVisits(starts.size());
                    series.setFirstSlotStart(starts.get(0));
                    series.setCreatedAt(now);
                    BookingSeries savedSeries = mongoTemplate.insert(series);

                    // One answer for the whole series: the deadline of the first visit (C-02).
                    Instant deadline = BookingRequestServiceImpl.responseDeadline(now, starts.get(0));
                    List<Booking> visits = new ArrayList<>();
                    for (Instant start : starts) {
                        Booking booking = requestService.newBooking(customerId, new CreateBookingRequest(
                                request.providerId(), request.listingId(), start, request.addOnIds(),
                                request.address(), request.notes()), listing, now);
                        booking.setSeriesId(savedSeries.getId());
                        booking.setResponseDeadline(deadline);
                        if (!visits.isEmpty()) {
                            // One chat per series (keyed by the series id): only the first visit links it.
                            booking.setConversationLinkPending(null);
                            booking.setConversationSyncAttempts(null);
                            booking.setConversationSyncNextAttemptAt(null);
                        }
                        booking.setRef(referenceGenerator.next(now));
                        visits.add(bookingRepository.insert(booking));
                    }
                    return new Created(savedSeries, visits);
                });
            } catch (RuntimeException e) {
                if (BookingRequestServiceImpl.isTransientTransactionError(e)) {
                    requestService.pauseBeforeRetry();
                } else if (e instanceof DuplicateKeyException) {
                    // A reference collision (refs are unique): retry with new references.
                    if (++referenceCollisions >= BookingRequestServiceImpl.MAX_REFERENCE_ATTEMPTS) {
                        throw new IllegalStateException("Could not generate unique booking references", e);
                    }
                } else {
                    throw e;
                }
            }
        }
        throw new ResourceConflictException("BOOKING_BUSY",
                "Another booking for this provider is being processed. Please try again.");
    }

    // ---------- provider decision ----------

    @Override
    public SeriesDecisionResponse accept(String seriesId) {
        String providerId = currentUserId();
        Instant now = now();
        BookingSeries series = loadForProvider(seriesId, providerId);
        List<Booking> pending = pendingVisits(series, now);
        if (!providerVerification.isApprovedProvider(providerId)) {
            throw new ResourceConflictException("PROVIDER_NOT_BOOKABLE",
                    "Your provider account cannot accept bookings right now");
        }
        // One payment for the series: one deadline, from the earliest visit (24 h, capped before it starts).
        Instant paymentDueAt = paymentPolicy.paymentDueAt(now, pending.get(0).getSlotStart());
        if (!paymentDueAt.isAfter(now)) {
            throw new ResourceConflictException("TOO_LATE_TO_ACCEPT",
                    "The first visit starts too soon for the customer to pay in time");
        }

        List<Booking> saved = saveAllInTransaction(pending, booking -> {
            booking.changeStatus(BookingStatus.AWAITING_PAYMENT, providerId, "Series accepted by provider", now);
            booking.setAcceptedAt(now);
            booking.setPaymentDueAt(paymentDueAt);
        });
        log.info("event=SERIES_ACCEPTED ref={} visits={} paymentDueAt={}", series.getRef(), saved.size(),
                paymentDueAt);
        notifier.accepted(saved.get(0));
        return new SeriesDecisionResponse(series.getId(), series.getRef(), BookingStatus.AWAITING_PAYMENT,
                saved.stream().map(Booking::getId).toList(), now, paymentDueAt);
    }

    @Override
    public SeriesDecisionResponse decline(String seriesId, DeclineBookingRequest request) {
        String providerId = currentUserId();
        String note = request.note() == null || request.note().isBlank() ? null : request.note().trim();
        if (request.reason() == BookingDeclineReason.OTHER && note == null) {
            throw badRequest("DECLINE_NOTE_REQUIRED", "Please describe the reason when you choose Other");
        }
        if (request.reason() != BookingDeclineReason.OTHER && note != null) {
            throw badRequest("DECLINE_NOTE_NOT_ALLOWED", "A note is only allowed when the reason is Other");
        }
        Instant now = now();
        BookingSeries series = loadForProvider(seriesId, providerId);
        List<Booking> pending = pendingVisits(series, now);
        String reason = "Series declined: " + (note == null ? request.reason().getLabel() : "Other - " + note);

        List<Booking> saved = saveAllInTransaction(pending,
                booking -> booking.changeStatus(BookingStatus.DECLINED, providerId, reason, now));
        log.info("event=SERIES_DECLINED ref={} visits={} reason={}", series.getRef(), saved.size(), request.reason());
        notifier.declined(saved.get(0), request.reason());
        return new SeriesDecisionResponse(series.getId(), series.getRef(), BookingStatus.DECLINED,
                saved.stream().map(Booking::getId).toList(), null, null);
    }

    // ---------- details (S10) ----------

    private static final Set<BookingStatus> UNPAID_FUTURE = EnumSet.of(
            BookingStatus.PENDING_PROVIDER, BookingStatus.AWAITING_PAYMENT);
    private static final Set<BookingStatus> PAID_FUTURE = EnumSet.of(
            BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS);
    private static final Set<BookingStatus> FINISHED_OK = EnumSet.of(
            BookingStatus.COMPLETED, BookingStatus.REFUNDED, BookingStatus.PARTIALLY_REFUNDED);
    private static final Set<BookingStatus> CANCELLED = EnumSet.of(
            BookingStatus.CANCELLED_BY_CUSTOMER, BookingStatus.CANCELLED_BY_PROVIDER);

    @Override
    public SeriesDetailsResponse details(String seriesId) {
        String userId = currentUserId();
        BookingSeries series = loadForParticipant(seriesId, userId);
        List<Booking> visits = bookingRepository.findBySeriesIdOrderBySlotStartAsc(series.getId());
        BookingParty party = userId.equals(series.getCustomerId()) ? BookingParty.CUSTOMER : BookingParty.PROVIDER;
        Instant now = now();

        List<SeriesDetailsResponse.Visit> rows = new ArrayList<>();
        int index = 0;
        for (Booking b : visits) {
            ZonedDateTime local = b.getSlotStart().atZone(SlotServiceImpl.BUSINESS_ZONE);
            rows.add(new SeriesDetailsResponse.Visit(++index, b.getId(), b.getRef(), b.getSlotStart(), b.getSlotEnd(),
                    LOCAL_DATE.format(local), LOCAL_TIME.format(local), b.getStatus(),
                    BookingCancellationServiceImpl.refusal(b, party) == null));
        }
        List<Booking> future = futureOpenVisits(visits, now);
        boolean canCancelFuture = party == BookingParty.CUSTOMER && !future.isEmpty()
                && future.stream().noneMatch(b -> PAID_FUTURE.contains(b.getStatus()));
        String title = visits.isEmpty() || visits.get(0).getPriceSnapshot() == null ? null
                : visits.get(0).getPriceSnapshot().serviceTitle();
        return new SeriesDetailsResponse(series.getId(), series.getRef(), seriesStatus(visits),
                series.getFrequency(), series.getCustomerId(), series.getProviderId(), series.getListingId(), title,
                visits.size(),
                (int) visits.stream().filter(b -> FINISHED_OK.contains(b.getStatus())).count(),
                (int) visits.stream().filter(b -> b.getStatus().isOpen()).count(),
                (int) visits.stream().filter(b -> CANCELLED.contains(b.getStatus())).count(),
                canCancelFuture, rows);
    }

    /** Worked out from the visits (agreed decision D), never stored. */
    static String seriesStatus(List<Booking> visits) {
        if (visits.stream().anyMatch(b -> b.getStatus().isOpen())) {
            return "ACTIVE";
        }
        if (visits.stream().anyMatch(b -> FINISHED_OK.contains(b.getStatus()))) {
            return "COMPLETED";
        }
        if (visits.stream().anyMatch(b -> CANCELLED.contains(b.getStatus()))) {
            return "CANCELLED";
        }
        return "DECLINED";
    }

    private static List<Booking> futureOpenVisits(List<Booking> visits, Instant now) {
        return visits.stream().filter(b -> b.getSlotStart().isAfter(now)
                && (UNPAID_FUTURE.contains(b.getStatus()) || PAID_FUTURE.contains(b.getStatus()))).toList();
    }

    // ---------- cancel all future visits (UC-13 A3) ----------

    @Override
    public CancelSeriesResponse cancelFutureVisits(String seriesId, CancelBookingRequest request) {
        String customerId = currentUserId();
        BookingSeries series = loadForParticipant(seriesId, customerId);
        if (!customerId.equals(series.getCustomerId())) {
            throw new AccessDeniedException(
                    "Only the customer can cancel all future visits");
        }
        String note = BookingCancellationServiceImpl.validatedNote(request, BookingParty.CUSTOMER);
        Instant now = now();
        List<Booking> future = futureOpenVisits(bookingRepository.findBySeriesIdOrderBySlotStartAsc(series.getId()),
                now);
        if (future.isEmpty()) {
            throw new ResourceConflictException("NOTHING_TO_CANCEL", "This recurring booking has no future visits");
        }
        if (future.stream().anyMatch(b -> PAID_FUTURE.contains(b.getStatus()))) {
            throw new ResourceConflictException("PAID_CANCELLATION_UNAVAILABLE",
                    "Some future visits are already paid. Please cancel the paid visits one by one from their booking page.");
        }
        boolean withdrawal = future.stream().allMatch(b -> b.getStatus() == BookingStatus.PENDING_PROVIDER);
        String label = note == null ? request.reason().getLabel() : "Other - " + note;

        // One time for all visits: the whole action counts as ONE cancellation (agreed decision A).
        List<Booking> saved = saveAllInTransaction(future, booking -> booking.changeStatus(
                BookingStatus.CANCELLED_BY_CUSTOMER, customerId,
                (booking.getStatus() == BookingStatus.PENDING_PROVIDER ? "Withdrawn by customer (all future visits): "
                        : "Cancelled by customer (all future visits): ") + label, now));
        log.info("event=SERIES_CANCELLED ref={} visits={} reason={}", series.getRef(), saved.size(), request.reason());
        if (withdrawal) {
            notifier.withdrawn(saved.get(0));
        } else {
            notifier.cancelled(saved.get(0), BookingParty.CUSTOMER);
        }
        long count = cancellationTracker.count(customerId, BookingParty.CUSTOMER, now);
        if (count == cancellationPolicy.warningThreshold()) {
            // UC-06 A5: once, when the count reaches the threshold (agreed with WP06: no count in the event).
            notifier.cancellationWarning(customerId, saved.get(0));
            log.info("event=CANCELLATION_WARNING_SENT party=CUSTOMER count={} windowDays={}", count,
                    cancellationPolicy.windowDays());
        }
        return new CancelSeriesResponse(series.getId(), series.getRef(), saved.stream().map(Booking::getId).toList(),
                now, count, cancellationPolicy.windowDays());
    }

    private BookingSeries loadForParticipant(String seriesId, String userId) {
        BookingSeries series = mongoTemplate.findById(seriesId, BookingSeries.class);
        if (series == null) {
            throw new ResourceNotFoundException("SERIES_NOT_FOUND", "Recurring booking not found");
        }
        if (!userId.equals(series.getCustomerId()) && !userId.equals(series.getProviderId())) {
            throw new AccessDeniedException(
                    "Access denied: you are not part of this recurring booking");
        }
        return series;
    }

    /** The series' visits still waiting for the provider, earliest first; 409 when none or the deadline passed. */
    private List<Booking> pendingVisits(BookingSeries series, Instant now) {
        List<Booking> pending = mongoTemplate.find(Query.query(Criteria.where("seriesId").is(series.getId())
                .and("status").is(BookingStatus.PENDING_PROVIDER)), Booking.class);
        if (pending.isEmpty()) {
            throw new ResourceConflictException("SERIES_NOT_PENDING",
                    "This recurring booking has no visits waiting for your answer");
        }
        pending.sort(Comparator.comparing(Booking::getSlotStart));
        Instant deadline = pending.get(0).getResponseDeadline();
        if (deadline != null && now.isAfter(deadline)) {
            throw new ResourceConflictException("RESPONSE_DEADLINE_PASSED",
                    "The response time for this request has passed");
        }
        return pending;
    }

    /** All visits change together or none (a visit changed meanwhile → nothing saved, 409). */
    private List<Booking> saveAllInTransaction(List<Booking> visits, Consumer<Booking> change) {
        try {
            return requestService.transactions().execute(status -> {
                List<Booking> saved = new ArrayList<>();
                for (Booking booking : visits) {
                    change.accept(booking);
                    saved.add(bookingRepository.save(booking));
                }
                return saved;
            });
        } catch (OptimisticLockingFailureException e) {
            throw updateConflict();
        } catch (RuntimeException e) {
            if (BookingRequestServiceImpl.isTransientTransactionError(e)) {
                throw updateConflict();
            }
            throw e;
        }
    }

    private static ResourceConflictException updateConflict() {
        return new ResourceConflictException("BOOKING_UPDATE_CONFLICT",
                "A visit of this recurring booking was updated at the same time. Please reload and try again.");
    }

    private BookingSeries loadForProvider(String seriesId, String providerId) {
        BookingSeries series = mongoTemplate.findById(seriesId, BookingSeries.class);
        if (series == null) {
            throw new ResourceNotFoundException("SERIES_NOT_FOUND", "Recurring booking not found");
        }
        OwnershipChecker.assertOwner(providerId, series.getProviderId());
        return series;
    }

    // ---------- helpers ----------

    private SeriesResponse toResponse(Created created) {
        List<BookingResponse> visits = created.visits().stream().map(requestService::toResponse).toList();
        return new SeriesResponse(created.series().getId(), created.series().getRef(),
                created.series().getFrequency(), created.series().getFirstSlotStart(),
                created.visits().get(0).getResponseDeadline(), visits);
    }

    /**
     * Current time at MongoDB precision (milliseconds), so the times returned by the API are exactly the stored
     * ones (an Instant with nanoseconds would be cut to milliseconds when saved).
     */
    private Instant now() {
        return Instant.now(clock).truncatedTo(ChronoUnit.MILLIS);
    }

    private static ApiException badRequest(String code, String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, code, message);
    }

    private static String currentUserId() {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required");
        }
        return userId;
    }
}
