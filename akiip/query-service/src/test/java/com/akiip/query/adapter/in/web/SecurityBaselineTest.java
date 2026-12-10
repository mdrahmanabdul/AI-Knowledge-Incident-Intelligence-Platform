package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Day 4 "done when": unauthenticated -> 401 problem+json; a token with group claims reaches the controller.
 *
 * jwt() creates a fake, already-validated token, so no Keycloak is needed for these tests.
 * (Real signature/issuer/audience checks are done by Spring Security against Keycloak at runtime.)
 */
// The health check of PostgreSQL is switched off: this test is about security (health is public),
// and must not fail with 503 just because the compose database is not running.
@SpringBootTest(properties = "management.health.db.enabled=false")
class SecurityBaselineTest {

    private static final String TENANT = "00000000-0000-0000-0000-000000000001";

    @Autowired
    WebApplicationContext context;

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void requestWithoutToken_isRejectedWith401ProblemJson() throws Exception {
        mvc.perform(get("/api/v1/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().exists("WWW-Authenticate"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().string(containsString("\"status\":401")))
                .andExpect(content().string(containsString("problems/unauthorized")));
    }

    @Test
    void tokenWithGroups_reachesController_andExposesTenantAndGroups() throws Exception {
        mvc.perform(get("/api/v1/me").with(user("alice", TENANT, "payments-team", "sre")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("\"username\":\"alice\"")))
                .andExpect(content().string(containsString(TENANT)))
                .andExpect(content().string(containsString("sre")));
    }

    @Test
    void tokenWithoutTenant_isRejectedWith403ProblemJson() throws Exception {
        mvc.perform(get("/api/v1/me").with(user("mallory", null, "payments-team")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().string(containsString("missing-tenant")));
    }

    @Test
    void adminEndpoint_allowsPlatformAdmins() throws Exception {
        mvc.perform(get("/api/v1/admin/ping").with(user("carol", TENANT, "platform-admins")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("carol")));
    }

    @Test
    void adminEndpoint_rejectsOtherGroupsWith403ProblemJson() throws Exception {
        mvc.perform(get("/api/v1/admin/ping").with(user("bob", TENANT, "payments-team")))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(content().string(containsString("\"status\":403")));
    }

    @Test
    void healthEndpoint_isPublic() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void shutdownEndpoint_isOnlyForPlatformAdmins() throws Exception {
        // only the "no" paths: a successful call would stop this test's application context
        mvc.perform(post("/actuator/shutdown")).andExpect(status().isUnauthorized());
        mvc.perform(post("/actuator/shutdown").with(user("alice", TENANT, "sre"))).andExpect(status().isForbidden());
    }

    @Test
    void unknownUrl_returns404ProblemJson() throws Exception {
        mvc.perform(get("/api/v1/does-not-exist").with(user("alice", TENANT, "sre")))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
    }

    /** A fake Keycloak access token with the same claims our realm issues, mapped by our real converter. */
    private static RequestPostProcessor user(String username, String tenant, String... groups) {
        return jwt()
                .jwt(token -> {
                    token.subject("sub-" + username)
                            .claim("preferred_username", username)
                            .claim("email", username + "@akiip.local")
                            .claim("groups", List.of(groups));
                    if (tenant != null) {
                        token.claim("tenant_id", tenant);
                    }
                })
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }
}
