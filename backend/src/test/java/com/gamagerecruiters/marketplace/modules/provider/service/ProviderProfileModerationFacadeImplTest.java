
package com.gamagerecruiters.marketplace.modules.provider.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfile;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileModerationState;
import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderProfileVisibilityStatus;
import com.gamagerecruiters.marketplace.modules.provider.dto.ProviderProfileModerationSummary;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;

@ExtendWith(MockitoExtension.class)
class ProviderProfileModerationFacadeImplTest {

    private static final String PROFILE_ID = "profile-100";
    private static final String USER_ID = "provider-user-200";

    @Mock
    private ProviderProfileRepository profileRepository;

    @Mock
    private MongoTemplate mongoTemplate;

    @InjectMocks
    private ProviderProfileModerationFacadeImpl facade;

    private ProviderProfile profile;

    @BeforeEach
    void setUp() {
        profile = new ProviderProfile();
        profile.setId(PROFILE_ID);
        profile.setUserId(USER_ID);
        profile.setDisplayName("Yara Services");
        profile.setBio(
                "Professional electrical repair and maintenance services."
        );
    }

    private void existingProfile() {
        when(profileRepository.findById(PROFILE_ID))
                .thenReturn(Optional.of(profile));
    }

    private ProviderProfileModerationState state(
            ProviderProfileVisibilityStatus visibility,
            long revision
    ) {
        ProviderProfileModerationState result =
                new ProviderProfileModerationState();

        result.setProfileId(PROFILE_ID);
        result.setVisibilityStatus(visibility);
        result.setModerationRevision(revision);

        return result;
    }

    @Test
    void legacyProfileDefaultsToVisibleWithRevisionZero() {
        existingProfile();

        ProviderProfileModerationSummary result =
                facade.getProfileForModeration(PROFILE_ID);

        assertThat(result.profileId()).isEqualTo(PROFILE_ID);
        assertThat(result.providerUserId()).isEqualTo(USER_ID);
        assertThat(result.displayName()).isEqualTo("Yara Services");
        assertThat(result.excerpt()).contains("electrical repair");
        assertThat(result.visibilityStatus())
                .isEqualTo(ProviderProfileVisibilityStatus.VISIBLE);
        assertThat(result.moderationRevision()).isZero();
    }

    @Test
    void initialHideCreatesSeparateModerationState() {
        existingProfile();

        when(mongoTemplate.insert(
                any(ProviderProfileModerationState.class)
        )).thenAnswer(invocation -> invocation.getArgument(0));

        ProviderProfileModerationSummary result =
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        "Reported misleading provider profile",
                        0
                );

        assertThat(result.visibilityStatus())
                .isEqualTo(ProviderProfileVisibilityStatus.HIDDEN);
        assertThat(result.moderationRevision()).isEqualTo(1);

        ArgumentCaptor<ProviderProfileModerationState> captor =
                ArgumentCaptor.forClass(
                        ProviderProfileModerationState.class
                );

        verify(mongoTemplate).insert(captor.capture());

        assertThat(captor.getValue().getProfileId())
                .isEqualTo(PROFILE_ID);
        assertThat(captor.getValue().getLastModeratorId())
                .isEqualTo("moderator-1");
        assertThat(captor.getValue().getLastReason())
                .isEqualTo("Reported misleading provider profile");
        assertThat(captor.getValue().getLastModeratedAt())
                .isNotNull();

        // Existing ProviderProfile is never saved by moderation.
        verify(profileRepository, never()).save(any());
    }

    @Test
    void duplicateInitialHideReturnsConflict() {
        existingProfile();

        when(mongoTemplate.insert(
                any(ProviderProfileModerationState.class)
        )).thenThrow(new DuplicateKeyException("Concurrent insert"));

        assertThatThrownBy(() ->
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        "Reported content",
                        0
                )
        ).isInstanceOf(ResponseStatusException.class)
         .satisfies(exception -> {
             ResponseStatusException response =
                     (ResponseStatusException) exception;

             assertThat(response.getStatusCode())
                     .isEqualTo(HttpStatus.CONFLICT);
         });
    }

    @Test
    void staleRevisionIsRejected() {
        existingProfile();

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.VISIBLE, 3)
        );

        assertThatThrownBy(() ->
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        "Reported content",
                        2
                )
        ).isInstanceOf(ResponseStatusException.class)
         .satisfies(exception -> {
             ResponseStatusException response =
                     (ResponseStatusException) exception;

             assertThat(response.getStatusCode())
                     .isEqualTo(HttpStatus.CONFLICT);
         });

        verify(profileRepository, never()).save(any());
    }

    @Test
    void existingVisibleProfileCanBeHiddenAtomically() {
        existingProfile();

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.VISIBLE, 4)
        );

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(ProviderProfileModerationState.class)
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.HIDDEN, 5)
        );

        ProviderProfileModerationSummary result =
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-2",
                        "New moderation decision",
                        4
                );

        assertThat(result.visibilityStatus())
                .isEqualTo(ProviderProfileVisibilityStatus.HIDDEN);
        assertThat(result.moderationRevision()).isEqualTo(5);

        ArgumentCaptor<Query> queryCaptor =
                ArgumentCaptor.forClass(Query.class);

        ArgumentCaptor<Update> updateCaptor =
                ArgumentCaptor.forClass(Update.class);

        verify(mongoTemplate).findAndModify(
                queryCaptor.capture(),
                updateCaptor.capture(),
                any(FindAndModifyOptions.class),
                eq(ProviderProfileModerationState.class)
        );

        assertThat(queryCaptor.getValue()
                .getQueryObject()
                .get("moderationRevision"))
                .isEqualTo(4L);

        Document increments = (Document) updateCaptor.getValue()
                .getUpdateObject()
                .get("$inc");

        assertThat(increments.get("moderationRevision"))
                .isEqualTo(1);

        verify(profileRepository, never()).save(any());
    }

    @Test
    void concurrentChangeDetectedByAtomicUpdateReturnsConflict() {
        existingProfile();

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.VISIBLE, 1)
        );

        // Another operation changed the revision between read and CAS.
        // MongoTemplate returns null because the query no longer matches.
        assertThatThrownBy(() ->
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        "Reported content",
                        1
                )
        ).isInstanceOf(ResponseStatusException.class)
         .satisfies(exception -> {
             assertThat(((ResponseStatusException) exception)
                     .getStatusCode())
                     .isEqualTo(HttpStatus.CONFLICT);
         });
    }

    @Test
    void restoreChangesHiddenProfileToVisible() {
        existingProfile();

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.HIDDEN, 1)
        );

        when(mongoTemplate.findAndModify(
                any(Query.class),
                any(Update.class),
                any(FindAndModifyOptions.class),
                eq(ProviderProfileModerationState.class)
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.VISIBLE, 2)
        );

        ProviderProfileModerationSummary result =
                facade.restoreProfileForModeration(
                        PROFILE_ID,
                        "moderator-2",
                        "Appeal accepted",
                        1
                );

        assertThat(result.visibilityStatus())
                .isEqualTo(ProviderProfileVisibilityStatus.VISIBLE);
        assertThat(result.moderationRevision()).isEqualTo(2);

        verify(profileRepository, never()).save(any());
    }

    @Test
    void restoringNeverHiddenProfileReturnsConflict() {
        existingProfile();

        assertThatThrownBy(() ->
                facade.restoreProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        "Appeal accepted",
                        0
                )
        ).isInstanceOf(ResponseStatusException.class)
         .satisfies(exception -> {
             assertThat(((ResponseStatusException) exception)
                     .getStatusCode())
                     .isEqualTo(HttpStatus.CONFLICT);
         });
    }

    @Test
    void hiddenProfileIsExcludedFromPublicVisibility() {
        when(profileRepository.existsById(PROFILE_ID))
                .thenReturn(true);

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.HIDDEN, 1)
        );

        assertThat(
                facade.isProfilePubliclyVisible(PROFILE_ID)
        ).isFalse();
    }

    @Test
    void legacyProfileRemainsPubliclyVisible() {
        when(profileRepository.existsById(PROFILE_ID))
                .thenReturn(true);

        assertThat(
                facade.isProfilePubliclyVisible(PROFILE_ID)
        ).isTrue();
    }

    @Test
    void userIdBasedVisibilityContractUsesCorrectIdentity() {
        when(profileRepository.findByUserId(USER_ID))
                .thenReturn(Optional.of(profile));

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.HIDDEN, 1)
        );

        assertThat(
                facade.isProviderPubliclyVisible(USER_ID)
        ).isFalse();
    }

    @Test
    void missingProfileIsNotPubliclyVisible() {
        assertThat(
                facade.isProfilePubliclyVisible("missing-profile")
        ).isFalse();

        assertThat(
                facade.isProviderPubliclyVisible("missing-user")
        ).isFalse();
    }

    @Test
    void missingProfileCannotBeModerated() {
        assertThatThrownBy(() ->
                facade.getProfileForModeration(PROFILE_ID)
        ).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void missingReasonIsRejectedBeforePersisting() {
        existingProfile();

        assertThatThrownBy(() ->
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        " ",
                        0
                )
        ).isInstanceOf(ResponseStatusException.class)
         .satisfies(exception -> {
             assertThat(((ResponseStatusException) exception)
                     .getStatusCode())
                     .isEqualTo(HttpStatus.BAD_REQUEST);
         });

        verify(profileRepository, never()).save(any());
    }

    @Test
    void alreadyHiddenProfileCannotBeHiddenAgainWithoutTransition() {
        existingProfile();

        when(mongoTemplate.findById(
                PROFILE_ID,
                ProviderProfileModerationState.class
        )).thenReturn(
                state(ProviderProfileVisibilityStatus.HIDDEN, 1)
        );

        assertThatThrownBy(() ->
                facade.hideProfileForModeration(
                        PROFILE_ID,
                        "moderator-1",
                        "Repeated decision",
                        1
                )
        ).isInstanceOf(ResponseStatusException.class)
         .satisfies(exception -> {
             assertThat(((ResponseStatusException) exception)
                     .getStatusCode())
                     .isEqualTo(HttpStatus.CONFLICT);
         });
    }
}
