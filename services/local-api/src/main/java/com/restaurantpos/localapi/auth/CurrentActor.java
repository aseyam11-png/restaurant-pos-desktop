package com.restaurantpos.localapi.auth;

import java.util.UUID;

import com.restaurantpos.localapi.auth.AuthDtos.CurrentUser;

/**
 * Request-scoped actor identity populated only after LocalTokenFilter validates
 * both the desktop's local API token and the user's persisted session.
 *
 * Trusted internal service calls and direct service tests use SYSTEM. HTTP
 * business requests without a valid user session are rejected by the filter.
 */
public final class CurrentActor {
    private static final ThreadLocal<CurrentUser> CURRENT = new ThreadLocal<>();

    private CurrentActor() {}

    public static void set(CurrentUser user) {
        if (user == null) throw new IllegalArgumentException("Current user is required.");
        CURRENT.set(user);
    }

    public static void clear() {
        CURRENT.remove();
    }

    public static String name() {
        CurrentUser user = CURRENT.get();
        return user == null ? "SYSTEM" : user.displayName();
    }

    public static String role() {
        CurrentUser user = CURRENT.get();
        return user == null ? "SYSTEM" : user.role();
    }

    public static UUID userId() {
        CurrentUser user = CURRENT.get();
        return user == null ? null : user.userId();
    }
}
