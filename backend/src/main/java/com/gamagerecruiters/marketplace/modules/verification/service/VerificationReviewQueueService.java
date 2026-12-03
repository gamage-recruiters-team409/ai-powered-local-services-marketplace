package com.gamagerecruiters.marketplace.modules.verification.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerification;
import com.gamagerecruiters.marketplace.modules.verification.domain.ProviderVerificationStatus;
import com.gamagerecruiters.marketplace.modules.verification.dto.AdminVerificationReviewQueueItemResponse;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository.ProviderDocumentCount;

/**
 * Read-only WP02 Admin review queue.
 *
 * Provider profile records and document counts are loaded
 * in batches to avoid repeated database round trips.
 *
 * Existing status selection, sorting, response fields,
 * authorization and Admin decision workflows are preserved.
 */
@Service
public class VerificationReviewQueueService {

    private static final Logger LOGGER =
            LoggerFactory.getLogger(VerificationReviewQueueService.class);

    private static final List<ProviderVerificationStatus> REVIEW_QUEUE_STATUSES =
            List.of(
                    ProviderVerificationStatus.SUBMITTED,
                    ProviderVerificationStatus.UNDER_REVIEW,
                    ProviderVerificationStatus.RESUBMISSION_REQUESTED,
                    ProviderVerificationStatus.APPROVED,
                    ProviderVerificationStatus.REJECTED
            );

    private final ProviderVerificationRepository providerVerificationRepository;
    private final ProviderProfileRepository providerProfileRepository;
    private final VerificationDocumentRepository verificationDocumentRepository;
    private final UserInternalService userInternalService;

    public VerificationReviewQueueService(
            ProviderVerificationRepository providerVerificationRepository,
            ProviderProfileRepository providerProfileRepository,
            VerificationDocumentRepository verificationDocumentRepository,
            UserInternalService userInternalService
    ) {
        this.providerVerificationRepository = providerVerificationRepository;
        this.providerProfileRepository = providerProfileRepository;
        this.verificationDocumentRepository = verificationDocumentRepository;
        this.userInternalService = userInternalService;
    }

    /**
     * Includes submitted, under-review, resubmission-requested,
     * approved and rejected cases in the existing repository sort order.
     *
     * Does not modify verification records.
     */
    public List<AdminVerificationReviewQueueItemResponse> getReviewQueue() {

        long started = System.nanoTime();

        List<ProviderVerification> verifications =
                providerVerificationRepository
                        .findAllByStatusInOrderBySubmittedAtAsc(
                                REVIEW_QUEUE_STATUSES
                        );

        long afterVerifications = System.nanoTime();

        if (verifications.isEmpty()) {
            return List.of();
        }

        Set<String> uniqueProviderIds = new LinkedHashSet<>();

        for (ProviderVerification verification : verifications) {
            String providerId = verification.getProviderId();

            if (providerId != null && !providerId.isBlank()) {
                uniqueProviderIds.add(providerId);
            }
        }

        List<String> providerIds = new ArrayList<>(uniqueProviderIds);

        Map<String, ProviderProfile> profiles =
                loadProfiles(providerIds);

        long afterProfiles = System.nanoTime();

        Map<String, Long> documentCounts =
                loadDocumentCounts(providerIds);

        long afterDocumentCounts = System.nanoTime();

        // One WP01 batch lookup for all distinct provider user IDs.
        Map<String, UserInternalService.UserContact> contactsByUserId =
                loadContacts(profiles);

        long afterContacts = System.nanoTime();

        List<AdminVerificationReviewQueueItemResponse> result =
                verifications.stream()
                        .map(verification -> toQueueItem(
                                verification,
                                profiles,
                                documentCounts,
                                contactsByUserId
                        ))
                        .toList();

        long finished = System.nanoTime();

        long totalMs = elapsedMs(started, finished);

        if (totalMs >= 10000) {
            LOGGER.warn(
                    "WP02 review queue slow: cases={}, total={}ms, "
                            + "verifications={}ms, profiles={}ms, "
                            + "documentCounts={}ms, contacts={}ms, enrichment={}ms",
                    result.size(),
                    totalMs,
                    elapsedMs(started, afterVerifications),
                    elapsedMs(afterVerifications, afterProfiles),
                    elapsedMs(afterProfiles, afterDocumentCounts),
                    elapsedMs(afterDocumentCounts, afterContacts),
                    elapsedMs(afterContacts, finished)
            );
        }

        return result;
    }

    /**
     * Existing data can reference either the MongoDB
     * ProviderProfile document ID or the provider USER ID.
     *
     * First preserve document-ID matching.
     * Only unresolved IDs use the existing user-ID lookup.
     */
    private Map<String, ProviderProfile> loadProfiles(
            List<String> providerIds
    ) {
        Map<String, ProviderProfile> profiles = new HashMap<>();

        if (providerIds.isEmpty()) {
            return profiles;
        }

        Set<String> requestedIds = new HashSet<>(providerIds);

        for (ProviderProfile profile :
                providerProfileRepository.findAllById(providerIds)) {

            if (profile == null || profile.getId() == null) {
                continue;
            }

            if (requestedIds.contains(profile.getId())) {
                profiles.putIfAbsent(profile.getId(), profile);
            }
        }

        List<String> unresolvedIds = providerIds.stream()
                .filter(id -> !profiles.containsKey(id))
                .toList();

        if (!unresolvedIds.isEmpty()) {
            Set<String> unresolvedSet = new HashSet<>(unresolvedIds);

            for (ProviderProfile profile :
                    providerProfileRepository.findAllByUserIdIn(
                            unresolvedIds
                    )) {

                if (profile == null || profile.getUserId() == null) {
                    continue;
                }

                if (unresolvedSet.contains(profile.getUserId())) {
                    profiles.putIfAbsent(
                            profile.getUserId(),
                            profile
                    );
                }
            }
        }

        return profiles;
    }

    /**
     * Single grouped MongoDB query instead of one count query
     * for every verification case.
     */
    private Map<String, Long> loadDocumentCounts(
            List<String> providerIds
    ) {
        Map<String, Long> counts = new HashMap<>();

        if (providerIds == null || providerIds.isEmpty()) {
            return counts;
        }

        List<ProviderDocumentCount> rows =
                verificationDocumentRepository
                        .countGroupedByProviderIds(providerIds);

        for (ProviderDocumentCount row : rows) {
            if (row == null
                    || row.providerId() == null
                    || row.providerId().isBlank()) {
                continue;
            }

            counts.put(
                    row.providerId(),
                    row.documentCount()
            );
        }

        return counts;
    }

    /**
     * Resolves contact information once for all distinct provider user IDs.
     * Missing users are omitted by WP01; an absent entry means no email.
     */
    private Map<String, UserInternalService.UserContact> loadContacts(
            Map<String, ProviderProfile> profiles
    ) {
        Set<String> userIds = new LinkedHashSet<>();

        for (ProviderProfile profile : profiles.values()) {
            if (profile == null) {
                continue;
            }

            String userId = profile.getUserId();
            if (userId != null && !userId.isBlank()) {
                userIds.add(userId);
            }
        }

        if (userIds.isEmpty()) {
            return Map.of();
        }

        Map<String, UserInternalService.UserContact> contacts =
                userInternalService.getContactsByIds(userIds);

        // The WP01 contract returns a non-null map. Also tolerate null
        // from legacy mocks without changing the queue's null-email behavior.
        return contacts == null ? Map.of() : contacts;
    }

    /**
     * Builds the same API response as the original implementation.
     */
    private AdminVerificationReviewQueueItemResponse toQueueItem(
            ProviderVerification verification,
            Map<String, ProviderProfile> profiles,
            Map<String, Long> documentCounts,
            Map<String, UserInternalService.UserContact> contactsByUserId
    ) {
        String providerId = verification.getProviderId();

        ProviderProfile profile = profiles.get(providerId);

        String email = null;

        if (profile != null) {
            String userId = profile.getUserId();

            if (userId != null && !userId.isBlank()) {
                UserInternalService.UserContact contact =
                        contactsByUserId.get(userId);

                // A missing map entry is normal for deleted/legacy users.
                email = contact == null ? null : contact.email();
            }
        }

        return new AdminVerificationReviewQueueItemResponse(
                providerId,
                verification.getId(),
                profile == null
                        ? "Provider profile unavailable"
                        : profile.getDisplayName(),
                email,
                profile == null
                        ? null
                        : profile.getProviderType(),
                profile == null
                        ? null
                        : profile.getDistrict(),
                profile == null
                        ? null
                        : profile.getCity(),
                profile == null
                        ? List.of()
                        : profile.getCategoryIds(),
                verification.getStatus(),
                verification.getSubmittedAt(),
                documentCounts.getOrDefault(providerId, 0L)
        );
    }

    private static long elapsedMs(
            long start,
            long finish
    ) {
        return TimeUnit.NANOSECONDS.toMillis(finish - start);
    }
}
