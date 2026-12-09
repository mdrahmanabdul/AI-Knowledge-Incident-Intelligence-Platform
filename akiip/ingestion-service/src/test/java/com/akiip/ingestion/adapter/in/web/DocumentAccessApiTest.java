package com.akiip.ingestion.adapter.in.web;

import com.akiip.ingestion.PostgresTestContainerConfig;
import com.akiip.ingestion.adapter.out.persistence.DocumentEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentRepository;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.SourceConnectorEntity;
import com.akiip.ingestion.adapter.out.persistence.SourceConnectorRepository;
import com.akiip.ingestion.adapter.out.persistence.TenantEntity;
import com.akiip.ingestion.adapter.out.persistence.TenantRepository;
import com.akiip.ingestion.domain.Classification;
import com.akiip.ingestion.domain.DocType;
import com.akiip.ingestion.domain.SourceType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Day 17 "done when": documents can be restricted to groups; listing and the ACL endpoint respect it. */
@SpringBootTest(properties = {
        "akiip.outbox.relay.enabled=false",
        "akiip.parser.enabled=false",
        "akiip.chunker.enabled=false",
        "akiip.embedder.enabled=false",
        "akiip.purger.enabled=false",
        "spring.kafka.admin.auto-create=false"
})
@Import(PostgresTestContainerConfig.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DocumentAccessApiTest {

    @Autowired WebApplicationContext context;
    @Autowired TenantRepository tenants;
    @Autowired SourceConnectorRepository sources;
    @Autowired DocumentRepository documents;
    @Autowired DocumentVersionRepository versions;

    MockMvc mvc;
    UUID tenantId;
    UUID openDocument;
    UUID sreDocument;

    @BeforeAll
    void documents() {
        TenantEntity tenant = tenants.save(new TenantEntity("ACL Payments", "acl-" + UUID.randomUUID()));
        tenantId = tenant.getId();
        SourceConnectorEntity uploads = sources.save(new SourceConnectorEntity(tenantId, SourceType.UPLOAD, "Manual uploads"));
        openDocument = document(uploads, "open.md", "Open Runbook", Set.of());
        sreDocument = document(uploads, "sre.md", "SRE Only Runbook", Set.of("sre"));
    }

    private UUID document(SourceConnectorEntity source, String name, String title, Set<String> groups) {
        DocumentEntity document = new DocumentEntity(tenantId, source.getId(), name, title, DocType.RUNBOOK,
                "text/markdown", Classification.INTERNAL);
        document.setAllowedGroups(groups);
        document = documents.save(document);
        DocumentVersionEntity v1 = versions.save(new DocumentVersionEntity(document.getId(), 1, "a".repeat(64),
                "raw/" + name, 10L));
        document.pointToVersion(v1.getId());
        return documents.save(document).getId();
    }

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void allowedGroups_roundTripThroughTheEntity() {
        assertThat(documents.findById(sreDocument).orElseThrow().getAllowedGroups()).containsExactly("sre");
        assertThat(documents.findById(openDocument).orElseThrow().getAllowedGroups()).isEmpty();
    }

    @Test
    void list_hidesRestrictedDocumentsFromOtherGroups_adminsSeeAll() throws Exception {
        mvc.perform(get("/api/v1/documents").with(user("alice", "payments-team")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].title", contains("Open Runbook")));
        mvc.perform(get("/api/v1/documents").with(user("sam", "sre")))
                .andExpect(jsonPath("$[*].title", containsInAnyOrder("Open Runbook", "SRE Only Runbook")));
        mvc.perform(get("/api/v1/documents").with(user("carol", "platform-admins")))
                .andExpect(jsonPath("$[*].title", containsInAnyOrder("Open Runbook", "SRE Only Runbook")));
        mvc.perform(get("/api/v1/documents/" + sreDocument).with(user("alice", "payments-team")))
                .andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/documents/" + sreDocument).with(user("sam", "sre")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.document.allowedGroups[0]").value("sre"))
                .andExpect(jsonPath("$.versions[0].versionNo").value(1));
    }

    @Test
    void acl_canOnlyBeChangedByPlatformAdmins() throws Exception {
        mvc.perform(put("/api/v1/documents/" + openDocument + "/acl").with(user("alice", "payments-team"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"allowedGroups\": [\"payments-team\"]}"))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/v1/documents/" + openDocument + "/acl").with(user("carol", "platform-admins"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"allowedGroups\": [\"sre\", \" payments-team \"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowedGroups", contains("payments-team", "sre")));
        assertThat(documents.findById(openDocument).orElseThrow().getAllowedGroups()).containsExactlyInAnyOrder("sre", "payments-team");

        mvc.perform(put("/api/v1/documents/" + openDocument + "/acl").with(user("carol", "platform-admins"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"allowedGroups\": [\"bad group!\"]}"))
                .andExpect(status().isBadRequest());

        mvc.perform(put("/api/v1/documents/" + openDocument + "/acl").with(user("carol", "platform-admins"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"allowedGroups\": []}"))
                .andExpect(status().isOk());
        assertThat(documents.findById(openDocument).orElseThrow().getAllowedGroups()).isEmpty();
    }

    private RequestPostProcessor user(String name, String group) {
        return jwt().jwt(token -> token.subject("sub-" + name)
                .claim("preferred_username", name)
                .claim("tenant_id", tenantId.toString())
                .claim("groups", List.of(group)))
                .authorities(new com.akiip.commons.security.KeycloakGroupsAuthoritiesConverter());   // groups -> GROUP_* like at runtime
    }
}
