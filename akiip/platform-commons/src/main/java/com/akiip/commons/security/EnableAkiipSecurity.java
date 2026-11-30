package com.akiip.commons.security;

import org.springframework.context.annotation.Import;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Put this on a service's {@code @SpringBootApplication} class to turn it into an
 * OAuth2 resource server that trusts Keycloak JWTs, with RFC 9457 error responses
 * and a {@link CurrentUser} available in controllers.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(AkiipSecurityConfiguration.class)
public @interface EnableAkiipSecurity {
}
