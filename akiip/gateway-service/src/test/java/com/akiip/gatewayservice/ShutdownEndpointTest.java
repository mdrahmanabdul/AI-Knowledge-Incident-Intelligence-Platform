package com.akiip.gatewayservice;

import com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Graceful stop (samples/stop-backend.ps1): POST /actuator/shutdown is mapped and only platform admins get through.
 * A successful POST would really close this test's application context, so the admin case uses GET: 405 proves the
 * endpoint is exposed with its POST operation and that the admin passed the security check (404 = not exposed).
 */
@SpringBootTest(properties = "akiip.edge.web-app-dir=")
class ShutdownEndpointTest {

    @Autowired WebApplicationContext context;

    @Test
    void onlyPlatformAdmins_reachTheShutdownEndpoint() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        mvc.perform(post("/actuator/shutdown")).andExpect(status().isUnauthorized());
        mvc.perform(post("/actuator/shutdown").with(user("alice", "sre"))).andExpect(status().isForbidden());
        mvc.perform(get("/actuator/shutdown").with(user("carol", "platform-admins"))).andExpect(status().isMethodNotAllowed());
    }

    private static RequestPostProcessor user(String name, String group) {
        return jwt().jwt(t -> t.subject("sub-" + name).claim("preferred_username", name)
                        .claim("tenant_id", "00000000-0000-0000-0000-000000000001").claim("groups", List.of(group)))
                .authorities(new KeycloakGroupsAuthoritiesConverter());
    }
}
