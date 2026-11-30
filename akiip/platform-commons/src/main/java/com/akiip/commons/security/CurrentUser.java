package com.akiip.commons.security;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Who is calling, taken from the validated Keycloak JWT. This is the "tenant context":
 * every query and write must be scoped to {@link #tenantId()}.
 *
 * <p>Use it in a controller by simply declaring a parameter: {@code CurrentUser user}.
 */
public record CurrentUser(String subject, String username, String email, UUID tenantId, Set<String> groups) {

    public static final String TENANT_CLAIM = "tenant_id";
    public static final String GROUPS_CLAIM = "groups";
    public static final String USERNAME_CLAIM = "preferred_username";
    public static final String EMAIL_CLAIM = "email";

    public CurrentUser {
        groups = groups == null ? Set.of() : Set.copyOf(groups);
    }

    /** Builds the user from a JWT. A token without a valid tenant_id is rejected (403). */
    public static CurrentUser from(Jwt jwt) {
        String tenant = jwt.getClaimAsString(TENANT_CLAIM);
        if (tenant == null || tenant.isBlank()) {
            throw new MissingTenantException("The access token has no '" + TENANT_CLAIM + "' claim.");
        }
        UUID tenantId;
        try {
            tenantId = UUID.fromString(tenant);
        } catch (IllegalArgumentException e) {
            throw new MissingTenantException("The '" + TENANT_CLAIM + "' claim is not a valid UUID.");
        }
        List<String> groups = jwt.getClaimAsStringList(GROUPS_CLAIM);
        return new CurrentUser(
                jwt.getSubject(),
                jwt.getClaimAsString(USERNAME_CLAIM),
                jwt.getClaimAsString(EMAIL_CLAIM),
                tenantId,
                groups == null ? Set.of() : Set.copyOf(groups));
    }

    /** The user of the current request (for code that is not a controller). */
    public static CurrentUser fromSecurityContext() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication instanceof JwtAuthenticationToken jwtAuthentication) {
            return from(jwtAuthentication.getToken());
        }
        throw new AuthenticationCredentialsNotFoundException("No authenticated JWT user in this request.");
    }

    public boolean isMemberOf(String group) {
        return groups.contains(group);
    }
}
