package com.akiip.commons.security;

import com.akiip.commons.web.ProblemDetailsExceptionHandler;
import com.akiip.commons.web.RequestContextMdcFilter;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * The security baseline shared by every AKIIP service (Day 4, design doc §14.1).
 *
 * <ul>
 *   <li>Stateless REST API: no sessions, no cookies, so CSRF protection is not needed.</li>
 *   <li>Every request needs a valid Keycloak JWT (signature, issuer, expiry, audience),
 *       except the public paths in {@link AkiipSecurityProperties}.</li>
 *   <li>Keycloak "groups" become authorities named {@code GROUP_<name>}, usable in
 *       {@code @PreAuthorize("hasAuthority('GROUP_sre')")}.</li>
 *   <li>401/403 and all errors are returned as RFC 9457 {@code application/problem+json}.</li>
 * </ul>
 *
 * Imported via {@link EnableAkiipSecurity} (a normal user configuration, so Spring Boot's
 * default security auto-configuration sees our {@link SecurityFilterChain} and backs off).
 * Signature, issuer and audience checks are configured by Spring Boot from
 * {@code spring.security.oauth2.resourceserver.jwt.*} properties.
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
@EnableConfigurationProperties(AkiipSecurityProperties.class)
public class AkiipSecurityConfiguration {

    @Bean
    SecurityFilterChain akiipSecurityFilterChain(HttpSecurity http,
                                                 AkiipSecurityProperties properties,
                                                 JwtAuthenticationConverter akiipJwtAuthenticationConverter,
                                                 ProblemJsonAuthenticationEntryPoint authenticationEntryPoint,
                                                 ProblemJsonAccessDeniedHandler accessDeniedHandler) throws Exception {
        if (!properties.corsAllowedOrigins().isEmpty()) {
            // Day 27: browsers may call this service from the web app's origin (pre-flight OPTIONS without a token)
            org.springframework.web.cors.CorsConfiguration cors = new org.springframework.web.cors.CorsConfiguration();
            cors.setAllowedOrigins(properties.corsAllowedOrigins());
            cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
            cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept", "Idempotency-Key", "Last-Event-ID",
                    "X-Request-Id"));
            cors.setExposedHeaders(List.of("Location", "Retry-After", "RateLimit-Limit", "RateLimit-Remaining", "X-Request-Id"));
            cors.setMaxAge(3600L);
            org.springframework.web.cors.UrlBasedCorsConfigurationSource source =
                    new org.springframework.web.cors.UrlBasedCorsConfigurationSource();
            source.registerCorsConfiguration("/**", cors);
            http.cors(c -> c.configurationSource(source));
        }
        http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Graceful stop (samples/stop-backend.ps1): platform admins only, never public
                        .requestMatchers("/actuator/shutdown").hasAuthority("GROUP_platform-admins")
                        .requestMatchers(properties.publicPaths().toArray(String[]::new)).permitAll()
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(akiipJwtAuthenticationConverter))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        return http.build();
    }

    /** JWT -> Authentication: principal name = preferred_username, authorities = GROUP_* from "groups". */
    @Bean
    JwtAuthenticationConverter akiipJwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakGroupsAuthoritiesConverter());
        converter.setPrincipalClaimName(CurrentUser.USERNAME_CLAIM);
        return converter;
    }

    @Bean
    ProblemJsonAuthenticationEntryPoint problemJsonAuthenticationEntryPoint() {
        return new ProblemJsonAuthenticationEntryPoint();
    }

    @Bean
    ProblemJsonAccessDeniedHandler problemJsonAccessDeniedHandler() {
        return new ProblemJsonAccessDeniedHandler();
    }

    /** Turns exceptions thrown by controllers into RFC 9457 problem+json responses. */
    @Bean
    ProblemDetailsExceptionHandler problemDetailsExceptionHandler() {
        return new ProblemDetailsExceptionHandler();
    }

    /** Lets controllers declare a {@code CurrentUser user} parameter. */
    @Bean
    WebMvcConfigurer currentUserArgumentResolverConfigurer() {
        return new WebMvcConfigurer() {
            @Override
            public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                resolvers.add(new CurrentUserArgumentResolver());
            }
        };
    }

    /** Adds tenantId + user to the logging MDC for every authenticated request. */
    @Bean
    RequestContextMdcFilter requestContextMdcFilter() {
        return new RequestContextMdcFilter();
    }
}
