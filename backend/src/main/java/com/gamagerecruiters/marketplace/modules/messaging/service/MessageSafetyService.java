package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.common.exception.ApiException;

/**
 * Per-user sliding-window send rate limiting and deterministic spam safety checks (FR-MSG-007).
 * Never logs, exposes, or retains readable message bodies in memory or error responses.
 */
@Service
public class MessageSafetyService {

    private static final int CLEANUP_INTERVAL_OPS = 100;
    private static final int MAX_RECENT_MESSAGES_PER_USER = 20;
    private static final Pattern MULTI_WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern URL_PATTERN = Pattern.compile(
            "(?i)(?:https?://[^\\s<>\"']+|www\\.[^\\s<>\"']+"
                    + "|(?<![\\w@.-])[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.(?:com|net|org|io|lk|co|info|biz|xyz|me)(?:/[^\\s<>\"']*)?(?![\\w.-]))");
    private static final HexFormat HEX = HexFormat.of();

    public enum SpamVerdict {
        ALLOW,
        FLAG_BORDERLINE,
        REJECT
    }

    public record SpamCheckResult(SpamVerdict verdict, String errorCode, String reason) {
        public static SpamCheckResult allow() {
            return new SpamCheckResult(SpamVerdict.ALLOW, null, null);
        }

        public static SpamCheckResult flagBorderline(String reason) {
            return new SpamCheckResult(SpamVerdict.FLAG_BORDERLINE, "MESSAGE_SPAM_BORDERLINE", reason);
        }

        public static SpamCheckResult reject(String errorCode, String reason) {
            return new SpamCheckResult(SpamVerdict.REJECT, errorCode, reason);
        }
    }

    private final boolean rateLimitEnabled;
    private final int maxMessagesPerWindow;
    private final long windowSeconds;
    private final int maxTrackedUsers;

    private final boolean spamEnabled;
    private final int spamMaxLength;
    private final int spamBorderlineLength;
    private final long repeatWindowSeconds;
    private final int repeatMessageFlagThreshold;
    private final int repeatMessageRejectThreshold;
    private final int maxUrlsFlagThreshold;
    private final int maxUrlsRejectThreshold;
    private final int repeatCharFlagThreshold;
    private final int repeatCharRejectThreshold;

    private final Clock clock;
    private final ConcurrentMap<String, UserSafetyState> userStates = new ConcurrentHashMap<>();
    private final AtomicInteger trackedUserSlots = new AtomicInteger();
    private final AtomicLong operationCounter = new AtomicLong();

    @Autowired
    public MessageSafetyService(
            @Value("${app.messaging.rate-limit.enabled:true}") boolean rateLimitEnabled,
            @Value("${app.messaging.rate-limit.max-messages:20}") int maxMessagesPerWindow,
            @Value("${app.messaging.rate-limit.window-seconds:60}") long windowSeconds,
            @Value("${app.messaging.rate-limit.max-tracked-users:10000}") int maxTrackedUsers,
            @Value("${app.messaging.spam.enabled:true}") boolean spamEnabled,
            @Value("${app.messaging.spam.max-length:2000}") int spamMaxLength,
            @Value("${app.messaging.spam.borderline-length:1500}") int spamBorderlineLength,
            @Value("${app.messaging.spam.repeat-window-seconds:600}") long repeatWindowSeconds,
            @Value("${app.messaging.spam.repeat-message-flag:3}") int repeatMessageFlagThreshold,
            @Value("${app.messaging.spam.repeat-message-reject:4}") int repeatMessageRejectThreshold,
            @Value("${app.messaging.spam.max-urls-flag:3}") int maxUrlsFlagThreshold,
            @Value("${app.messaging.spam.max-urls-reject:5}") int maxUrlsRejectThreshold,
            @Value("${app.messaging.spam.repeat-char-flag:8}") int repeatCharFlagThreshold,
            @Value("${app.messaging.spam.repeat-char-reject:15}") int repeatCharRejectThreshold,
            Optional<Clock> clock
    ) {
        this.rateLimitEnabled = rateLimitEnabled;
        this.maxMessagesPerWindow = Math.max(1, maxMessagesPerWindow);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.maxTrackedUsers = Math.max(1, maxTrackedUsers);
        this.spamEnabled = spamEnabled;
        this.spamMaxLength = Math.max(1, spamMaxLength);
        this.spamBorderlineLength = Math.max(1, spamBorderlineLength);
        this.repeatWindowSeconds = Math.max(1L, repeatWindowSeconds);
        this.repeatMessageFlagThreshold = Math.max(2, repeatMessageFlagThreshold);
        this.repeatMessageRejectThreshold = Math.max(this.repeatMessageFlagThreshold, repeatMessageRejectThreshold);
        this.maxUrlsFlagThreshold = Math.max(1, maxUrlsFlagThreshold);
        this.maxUrlsRejectThreshold = Math.max(this.maxUrlsFlagThreshold, maxUrlsRejectThreshold);
        this.repeatCharFlagThreshold = Math.max(2, repeatCharFlagThreshold);
        this.repeatCharRejectThreshold = Math.max(this.repeatCharFlagThreshold, repeatCharRejectThreshold);
        this.clock = (clock != null && clock.isPresent()) ? clock.get() : Clock.systemUTC();
    }

    public static MessageSafetyService createDefault() {
        return createForTest(true, 20, 60L, 10000, true, Clock.systemUTC());
    }

    public static MessageSafetyService createForTest(
            boolean rateLimitEnabled,
            int maxMessagesPerWindow,
            long windowSeconds,
            int maxTrackedUsers,
            boolean spamEnabled,
            Clock clock
    ) {
        return new MessageSafetyService(
                rateLimitEnabled, maxMessagesPerWindow, windowSeconds, maxTrackedUsers,
                spamEnabled, 2000, 1500, 600L, 3, 4, 3, 5, 8, 15,
                Optional.ofNullable(clock)
        );
    }

    /**
     * Enforces a per-user sliding-window rate limit on sending messages.
     * Throws HTTP 429 with a Retry-After hint in the message when exceeded.
     */
    public void checkRateLimit(String userId) {
        if (!rateLimitEnabled || userId == null || userId.isBlank()) {
            return;
        }
        Instant now = clock.instant();
        maybePeriodicCleanup(now);

        long[] retryAfterHolder = new long[1];
        mutateUserStateAtomically(userId, now, state -> {
            state.pruneRateLimit(now, windowSeconds);
            if (state.sendTimestamps.size() >= maxMessagesPerWindow) {
                retryAfterHolder[0] = computeRetryAfterSeconds(now, state.sendTimestamps.peekFirst());
                return;
            }
            state.sendTimestamps.addLast(now);
            state.lastActivityAt = now;
        });

        if (retryAfterHolder[0] > 0) {
            throw new ApiException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "MESSAGE_RATE_LIMITED",
                    "Too many messages sent. Please retry after " + retryAfterHolder[0] + " seconds."
            );
        }
    }

    /**
     * Evaluates deterministic spam rules on the original (unmasked) trimmed body and records
     * a SHA-256 fingerprint of non-rejected messages for consecutive-duplicate detection.
     */
    public SpamCheckResult checkAndRecordSpam(String userId, String body) {
        if (!spamEnabled || body == null) {
            return SpamCheckResult.allow();
        }
        Instant now = clock.instant();
        maybePeriodicCleanup(now);

        if (body.length() > spamMaxLength) {
            return SpamCheckResult.reject(
                    "MESSAGE_SPAM_TOO_LONG",
                    "Message rejected by safety rules: message exceeds the allowed length."
            );
        }

        int urlCount = countUrls(body);
        if (urlCount >= maxUrlsRejectThreshold) {
            return SpamCheckResult.reject(
                    "MESSAGE_SPAM_EXCESSIVE_LINKS",
                    "Message rejected by safety rules: message contains too many links."
            );
        }

        int maxRepeatedRun = maxRepeatedNonWhitespaceRun(body);
        if (maxRepeatedRun >= repeatCharRejectThreshold) {
            return SpamCheckResult.reject(
                    "MESSAGE_SPAM_REPEATED_CHARS",
                    "Message rejected by safety rules: excessive repeated characters."
            );
        }

        int[] consecutiveMatchesHolder = new int[]{1};
        if (userId != null && !userId.isBlank()) {
            String contentFingerprint = fingerprint(normalizeForRepeatCheck(body));
            mutateUserStateAtomically(userId, now, state -> {
                state.pruneRecentMessages(now, repeatWindowSeconds);
                int consecutive = 1 + state.countTrailingIdentical(contentFingerprint);
                consecutiveMatchesHolder[0] = consecutive;
                if (consecutive >= repeatMessageRejectThreshold) {
                    state.lastActivityAt = now;
                    return;
                }
                state.recordMessage(contentFingerprint, now);
            });
        }

        int consecutiveMatches = consecutiveMatchesHolder[0];
        if (consecutiveMatches >= repeatMessageRejectThreshold) {
            return SpamCheckResult.reject(
                    "MESSAGE_SPAM_REPEATED",
                    "Message rejected by safety rules: repeated identical messages are not allowed."
            );
        }

        if (body.length() > spamBorderlineLength
                || urlCount >= maxUrlsFlagThreshold
                || consecutiveMatches >= repeatMessageFlagThreshold
                || maxRepeatedRun >= repeatCharFlagThreshold) {
            return SpamCheckResult.flagBorderline("Message flagged by deterministic spam safety rules.");
        }

        return SpamCheckResult.allow();
    }

    int trackedUserCount() {
        return userStates.size();
    }

    int reservedSlotCount() {
        return trackedUserSlots.get();
    }

    List<String> recentFingerprintsForUser(String userId) {
        List<String> result = new ArrayList<>();
        userStates.computeIfPresent(userId, (key, state) -> {
            for (RecentMessage recent : state.recentMessages) {
                result.add(recent.contentFingerprint());
            }
            return state;
        });
        return List.copyOf(result);
    }

    void purgeExpired(Instant now) {
        long retentionSeconds = Math.max(windowSeconds, repeatWindowSeconds);
        Instant cutoff = now.minusSeconds(retentionSeconds);
        for (String userId : userStates.keySet()) {
            userStates.computeIfPresent(userId, (key, state) -> {
                state.pruneRateLimit(now, windowSeconds);
                state.pruneRecentMessages(now, repeatWindowSeconds);
                if (state.isIdleBefore(cutoff)) {
                    trackedUserSlots.updateAndGet(c -> Math.max(0, c - 1));
                    return null;
                }
                return state;
            });
        }
    }

    private void maybePeriodicCleanup(Instant now) {
        if (operationCounter.incrementAndGet() % CLEANUP_INTERVAL_OPS == 0) {
            purgeExpired(now);
        }
    }

    private void mutateUserStateAtomically(String userId, Instant now, Consumer<UserSafetyState> mutator) {
        boolean[] mutatedExisting = new boolean[1];
        userStates.computeIfPresent(userId, (key, existing) -> {
            mutatedExisting[0] = true;
            mutator.accept(existing);
            return existing;
        });
        if (mutatedExisting[0]) {
            return;
        }
        insertAndMutateWithCapacityReservation(userId, now, mutator);
    }

    private void insertAndMutateWithCapacityReservation(
            String userId,
            Instant now,
            Consumer<UserSafetyState> mutator
    ) {
        if (trackedUserSlots.get() >= maxTrackedUsers) {
            purgeExpired(now);
        }

        while (true) {
            int current = trackedUserSlots.get();
            if (current >= maxTrackedUsers) {
                long retryAfter = earliestRateLimitRetrySeconds(now);
                throw new ApiException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "MESSAGE_RATE_LIMITED",
                        "Messaging service is temporarily busy. Please retry after " + retryAfter + " seconds."
                );
            }
            if (trackedUserSlots.compareAndSet(current, current + 1)) {
                break;
            }
        }

        boolean[] newlyInserted = new boolean[1];
        try {
            userStates.compute(userId, (key, existing) -> {
                if (existing == null) {
                    newlyInserted[0] = true;
                    UserSafetyState created = new UserSafetyState(now);
                    mutator.accept(created);
                    return created;
                }
                newlyInserted[0] = false;
                mutator.accept(existing);
                return existing;
            });
        } finally {
            if (!newlyInserted[0]) {
                trackedUserSlots.updateAndGet(c -> Math.max(0, c - 1));
            }
        }
    }

    private long earliestRateLimitRetrySeconds(Instant now) {
        Instant[] earliestHolder = new Instant[1];
        for (String userId : userStates.keySet()) {
            userStates.computeIfPresent(userId, (key, state) -> {
                state.pruneRateLimit(now, windowSeconds);
                Instant head = state.sendTimestamps.peekFirst();
                if (head != null && (earliestHolder[0] == null || head.isBefore(earliestHolder[0]))) {
                    earliestHolder[0] = head;
                }
                return state;
            });
        }
        return earliestHolder[0] == null ? windowSeconds : computeRetryAfterSeconds(now, earliestHolder[0]);
    }

    private long computeRetryAfterSeconds(Instant now, Instant oldestInWindow) {
        if (oldestInWindow == null) {
            return windowSeconds;
        }
        Duration remaining = Duration.between(now, oldestInWindow.plusSeconds(windowSeconds));
        long seconds = remaining.toSeconds();
        if (remaining.toMillisPart() > 0) {
            seconds += 1;
        }
        return Math.max(1L, seconds);
    }

    private static int countUrls(String text) {
        Matcher matcher = URL_PATTERN.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private static int maxRepeatedNonWhitespaceRun(String text) {
        int maxRun = 0;
        int currentRun = 0;
        int prevCodePoint = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isWhitespace(cp)) {
                currentRun = 0;
                prevCodePoint = -1;
                continue;
            }
            if (cp == prevCodePoint) {
                currentRun++;
            } else {
                prevCodePoint = cp;
                currentRun = 1;
            }
            if (currentRun > maxRun) {
                maxRun = currentRun;
            }
        }
        return maxRun;
    }

    private static String normalizeForRepeatCheck(String body) {
        return MULTI_WHITESPACE.matcher(body.trim()).replaceAll(" ").toLowerCase(Locale.ROOT);
    }

    private static String fingerprint(String normalizedBody) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(normalizedBody.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private static final class UserSafetyState {
        private final Deque<Instant> sendTimestamps = new ArrayDeque<>();
        private final Deque<RecentMessage> recentMessages = new ArrayDeque<>();
        private Instant lastActivityAt;

        private UserSafetyState(Instant now) {
            this.lastActivityAt = now;
        }

        private void pruneRateLimit(Instant now, long windowSeconds) {
            Instant cutoff = now.minusSeconds(windowSeconds);
            while (!sendTimestamps.isEmpty() && !sendTimestamps.peekFirst().isAfter(cutoff)) {
                sendTimestamps.removeFirst();
            }
        }

        private void pruneRecentMessages(Instant now, long repeatWindowSeconds) {
            Instant cutoff = now.minusSeconds(repeatWindowSeconds);
            while (!recentMessages.isEmpty() && !recentMessages.peekFirst().sentAt().isAfter(cutoff)) {
                recentMessages.removeFirst();
            }
        }

        private int countTrailingIdentical(String contentFingerprint) {
            int matches = 0;
            Iterator<RecentMessage> descending = recentMessages.descendingIterator();
            while (descending.hasNext()) {
                if (descending.next().contentFingerprint().equals(contentFingerprint)) {
                    matches++;
                } else {
                    break;
                }
            }
            return matches;
        }

        private void recordMessage(String contentFingerprint, Instant now) {
            while (recentMessages.size() >= MAX_RECENT_MESSAGES_PER_USER) {
                recentMessages.removeFirst();
            }
            recentMessages.addLast(new RecentMessage(contentFingerprint, now));
            lastActivityAt = now;
        }

        private boolean isIdleBefore(Instant cutoff) {
            return sendTimestamps.isEmpty()
                    && recentMessages.isEmpty()
                    && !lastActivityAt.isAfter(cutoff);
        }
    }

    private record RecentMessage(String contentFingerprint, Instant sentAt) {
    }
}
