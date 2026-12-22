package com.gamagerecruiters.marketplace.modules.review.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;

/**
 * Display names for review cards (provider list S11, moderation S14/S15), read through the auth module's
 * cross-module {@link UserInternalService}. A missing or unreadable user simply has no name (null);
 * it never fails the request.
 */
@Component
public class ReviewPeople {

    private final UserInternalService userInternalService;

    public ReviewPeople(UserInternalService userInternalService) {
        this.userInternalService = userInternalService;
    }

    /** User ID -> name, for the distinct non-null IDs given. Users that cannot be read are left out. */
    public Map<String, String> namesOf(Collection<String> userIds) {
        Map<String, String> names = new HashMap<>();
        userIds.stream().filter(Objects::nonNull).distinct().forEach(id -> {
            String name = nameOf(id);
            if (name != null) {
                names.put(id, name);
            }
        });
        return names;
    }

    /**
     * The IDs (of those given) whose name contains {@code text}, case-insensitive; read in one call. Empty when the
     * names cannot be read (the search then matches the review text only).
     */
    public Set<String> idsWithNameContaining(Collection<String> userIds, String text) {
        Set<String> matches = new LinkedHashSet<>();
        if (userIds == null || userIds.isEmpty() || text == null || text.isBlank()) {
            return matches;
        }
        String needle = text.trim().toLowerCase(Locale.ROOT);
        try {
            Set<String> ids = new LinkedHashSet<>();
            userIds.stream().filter(Objects::nonNull).forEach(ids::add);
            userInternalService.getContactsByIds(ids).forEach((id, contact) -> {
                if (contact != null && contact.fullName() != null
                        && contact.fullName().toLowerCase(Locale.ROOT).contains(needle)) {
                    matches.add(id);
                }
            });
        } catch (RuntimeException notAvailable) {
            return Set.of();
        }
        return matches;
    }

    public String nameOf(String userId) {
        if (userId == null) {
            return null;
        }
        try {
            User user = userInternalService.getById(userId);
            return user == null ? null : user.getName();
        } catch (RuntimeException notAvailable) {
            return null;
        }
    }
}
