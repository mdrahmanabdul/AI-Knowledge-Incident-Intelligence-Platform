package com.akiip.commons.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Collection;
import java.util.List;

/**
 * Maps the Keycloak {@code groups} claim (e.g. ["payments-team","sre"]) to Spring Security
 * authorities {@code GROUP_payments-team}, {@code GROUP_sre}.
 */
public class KeycloakGroupsAuthoritiesConverter implements Converter<Jwt, Collection<GrantedAuthority>> {

    public static final String GROUP_PREFIX = "GROUP_";

    @Override
    public Collection<GrantedAuthority> convert(Jwt jwt) {
        List<String> groups = jwt.getClaimAsStringList(CurrentUser.GROUPS_CLAIM);
        if (groups == null) {
            return List.of();
        }
        return groups.stream()
                .<GrantedAuthority>map(group -> new SimpleGrantedAuthority(GROUP_PREFIX + group))
                .toList();
    }
}
