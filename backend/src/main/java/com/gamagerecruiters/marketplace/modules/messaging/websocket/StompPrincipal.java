package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import java.security.Principal;
import java.util.Objects;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;

/**
 * STOMP session principal backed by the authenticated user's ID and role.
 * {@link #getName()} returns {@code userId} so Spring's {@code /user/queue/...}
 * destination routing matches the user's persistent ID.
 */
public record StompPrincipal(String userId, Role role) implements Principal {

    public StompPrincipal {
        if (userId == null || userId.isBlank()) {
            throw new IllegalArgumentException("userId must not be blank");
        }
        Objects.requireNonNull(role, "role must not be null");
    }

    @Override
    public String getName() {
        return userId;
    }
}
