
package com.gamagerecruiters.marketplace.modules.provider.service;

import java.time.Instant;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileModerationState;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileVisibilityStatus;
import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderProfileModerationSummary;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

@Service
public class ProviderProfileModerationFacadeImpl
        implements ProviderProfileModerationFacade {

    private static final int MAX_REASON_LENGTH = 1000;
    private static final int MAX_EXCERPT_LENGTH = 280;

    private final ProviderProfileRepository profileRepository;
    private final MongoTemplate mongoTemplate;

    public ProviderProfileModerationFacadeImpl(
            ProviderProfileRepository profileRepository,
            MongoTemplate mongoTemplate
    ) {
        this.profileRepository = profileRepository;
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public ProviderProfileModerationSummary getProfileForModeration(
            String profileId
    ) {
        ProviderProfile profile = requireProfile(profileId);

        ProviderProfileModerationState state =
                findModerationState(profile.getId());

        return toSummary(profile, state);
    }

    @Override
    public ProviderProfileModerationSummary hideProfileForModeration(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision
    ) {
        return changeVisibility(
                profileId,
                moderatorId,
                reason,
                expectedRevision,
                ProviderProfileVisibilityStatus.HIDDEN
        );
    }

    @Override
    public ProviderProfileModerationSummary restoreProfileForModeration(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision
    ) {
        return changeVisibility(
                profileId,
                moderatorId,
                reason,
                expectedRevision,
                ProviderProfileVisibilityStatus.VISIBLE
        );
    }

    @Override
    public boolean isProfilePubliclyVisible(String profileId) {
        if (profileId == null || profileId.isBlank()) {
            return false;
        }

        String normalizedId = profileId.trim();

        // A deleted or nonexistent profile is never publicly visible.
        if (!profileRepository.existsById(normalizedId)) {
            return false;
        }

        ProviderProfileModerationState state =
                findModerationState(normalizedId);

        // Profiles without a moderation state are legacy-visible.
        // A malformed existing state is treated as hidden.
        return state == null
                || state.getVisibilityStatus()
                        == ProviderProfileVisibilityStatus.VISIBLE;
    }

    @Override
    public boolean isProviderPubliclyVisible(
            String providerUserId
    ) {
        if (providerUserId == null
                || providerUserId.isBlank()) {
            return false;
        }

        return profileRepository
                .findByUserId(providerUserId.trim())
                .map(profile -> {
                    ProviderProfileModerationState state =
                            findModerationState(profile.getId());

                    return state == null
                            || state.getVisibilityStatus()
                                    == ProviderProfileVisibilityStatus.VISIBLE;
                })
                .orElse(false);
    }

    /**
     * Persist a moderation transition using a dedicated state document.
     *
     * Initial hide:
     * - Missing legacy moderation state means VISIBLE at revision 0.
     * - Insert HIDDEN at revision 1.
     * - MongoDB's unique _id prevents two first-time decisions.
     *
     * Subsequent transitions:
     * - Atomically compare expectedRevision and current visibility.
     * - Increment revision only when the transition succeeds.
     *
     * No ProviderProfile document is saved or updated.
     */
    private ProviderProfileModerationSummary changeVisibility(
            String profileId,
            String moderatorId,
            String reason,
            long expectedRevision,
            ProviderProfileVisibilityStatus targetStatus
    ) {
        ProviderProfile profile = requireProfile(profileId);

        String normalizedModeratorId =
                requireText(moderatorId, "Moderator ID");

        String normalizedReason =
                requireText(reason, "Moderation reason");

        if (normalizedReason.length() > MAX_REASON_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Moderation reason must not exceed 1000 characters"
            );
        }

        if (expectedRevision < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Moderation revision cannot be negative"
            );
        }

        String normalizedProfileId = profile.getId();

        ProviderProfileModerationState current =
                findModerationState(normalizedProfileId);

        // First moderation action for an existing legacy profile.
        if (current == null) {
            if (expectedRevision != 0) {
                throw revisionConflict();
            }

            if (targetStatus
                    != ProviderProfileVisibilityStatus.HIDDEN) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "Profile is not hidden"
                );
            }

            ProviderProfileModerationState initial =
                    new ProviderProfileModerationState();

            initial.setProfileId(normalizedProfileId);
            initial.setVisibilityStatus(
                    ProviderProfileVisibilityStatus.HIDDEN
            );
            initial.setModerationRevision(1);
            initial.setLastModeratorId(normalizedModeratorId);
            initial.setLastReason(normalizedReason);
            initial.setLastModeratedAt(Instant.now());

            try {
                ProviderProfileModerationState inserted =
                        mongoTemplate.insert(initial);

                return toSummary(profile, inserted);

            } catch (DuplicateKeyException exception) {
                // Another moderator created the state first.
                throw revisionConflict();
            }
        }

        // Reject stale moderation decisions before attempting a write.
        if (current.getModerationRevision()
                != expectedRevision) {
            throw revisionConflict();
        }

        // Do not create unnecessary revisions for repeated actions.
        if (current.getVisibilityStatus() == targetStatus) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    targetStatus
                            == ProviderProfileVisibilityStatus.HIDDEN
                            ? "Profile is already hidden"
                            : "Profile is already visible"
            );
        }

        /*
         * A single MongoDB findAndModify operation is atomic.
         *
         * Include both revision and current visibility to prevent
         * concurrent decisions from overwriting each other.
         */
        Query query = Query.query(
                Criteria.where("_id").is(normalizedProfileId)
                        .and("moderationRevision")
                        .is(expectedRevision)
                        .and("visibilityStatus")
                        .is(current.getVisibilityStatus())
        );

        Update update = new Update()
                .set("visibilityStatus", targetStatus)
                .inc("moderationRevision", 1)
                .set("lastModeratorId", normalizedModeratorId)
                .set("lastReason", normalizedReason)
                .set("lastModeratedAt", Instant.now());

        ProviderProfileModerationState updated =
                mongoTemplate.findAndModify(
                        query,
                        update,
                        FindAndModifyOptions.options().returnNew(true),
                        ProviderProfileModerationState.class
                );

        if (updated == null) {
            // A concurrent moderator changed the state.
            throw revisionConflict();
        }

        return toSummary(profile, updated);
    }

    private ProviderProfile requireProfile(String profileId) {
        String normalizedId =
                requireText(profileId, "Provider profile ID");

        return profileRepository
                .findById(normalizedId)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "PROVIDER_PROFILE_NOT_FOUND",
                        "Provider profile not found"
                ));
    }

    private ProviderProfileModerationState findModerationState(
            String profileId
    ) {
        return mongoTemplate.findById(
                profileId,
                ProviderProfileModerationState.class
        );
    }

    private ProviderProfileModerationSummary toSummary(
            ProviderProfile profile,
            ProviderProfileModerationState state
    ) {
        ProviderProfileVisibilityStatus status =
                state == null
                        ? ProviderProfileVisibilityStatus.VISIBLE
                        : state.getVisibilityStatus();

        // Fail closed if an existing state is malformed.
        if (status == null) {
            status = ProviderProfileVisibilityStatus.HIDDEN;
        }

        long revision = state == null
                ? 0
                : state.getModerationRevision();

        return new ProviderProfileModerationSummary(
                profile.getId(),
                profile.getUserId(),
                profile.getDisplayName(),
                createExcerpt(profile.getBio()),
                status,
                revision
        );
    }

    private String createExcerpt(String bio) {
        if (bio == null || bio.isBlank()) {
            return "";
        }

        String normalized = bio.trim()
                .replaceAll("\\s+", " ");

        if (normalized.length() <= MAX_EXCERPT_LENGTH) {
            return normalized;
        }

        return normalized.substring(0, MAX_EXCERPT_LENGTH);
    }

    private String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    fieldName + " is required"
            );
        }

        return value.trim();
    }

    private ResponseStatusException revisionConflict() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Provider profile moderation state changed. "
                        + "Refresh and try again"
        );
    }
}
