package com.akiip.incidentintelligenceservice;

import com.akiip.incidentintelligenceservice.application.KnowledgeClient;
import com.akiip.incidentintelligenceservice.application.ServiceTokens;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/** Fakes for query-service, llm-gateway-service, the tool service, ingestion-service and Keycloak. */
@TestConfiguration(proxyBeanMethods = false)
public class FakeKnowledgeConfig {

    @Bean
    @Primary
    FakeKnowledge fakeKnowledge() {
        return new FakeKnowledge();
    }

    @Bean
    @Primary
    ServiceTokens fakeServiceTokens() {
        return () -> "bot-token";
    }

    public static class FakeKnowledge implements KnowledgeClient {
        public final UUID runbookDocument = UUID.randomUUID();
        public final UUID postmortemDocument = UUID.randomUUID();
        public volatile boolean llmDown;
        public final List<String> prompts = new CopyOnWriteArrayList<>();
        public final List<String> tokens = new CopyOnWriteArrayList<>();
        public final List<String> published = new CopyOnWriteArrayList<>();

        @Override
        public List<Hit> search(String token, String query, List<String> docTypes, int limit) {
            tokens.add(token);
            List<Hit> hits = new ArrayList<>();
            if (docTypes.contains("RUNBOOK")) {
                hits.add(new Hit(UUID.randomUUID(), runbookDocument, "runbook-upi-switch-timeout", "RUNBOOK",
                        "UPI Switch Timeout Runbook > Mitigation", "Restart one adapter pod at a time.", 0.9));
            } else {
                hits.add(new Hit(UUID.randomUUID(), postmortemDocument, "postmortem-2026-03-switch-outage", "POSTMORTEM",
                        "Postmortem > Root cause", "TLS session cache set to zero.", 0.7));
            }
            return hits;
        }

        @Override
        public String chunkContext(String token, UUID chunkId) {
            return "Full section: restart one adapter pod at a time; raise switch.pool.max from 200 to 300.";
        }

        @Override
        public Generated generate(String token, String purpose, String system, String user, double temperature, int maxTokens) {
            if (llmDown) {
                throw new IllegalStateException("localhost:8083 is not reachable (ConnectException)");
            }
            prompts.add(purpose + "|" + user);
            return purpose.equals("BRIEFING")
                    ? new Generated("## Likely runbook\nUPI switch runbook [1].\n## Next steps\nRestart one pod at a time [1] and check [9].", "fake")
                    : new Generated("# Postmortem: UPI timeouts\n## Summary\nTimeouts. TODO: confirm", "fake");
        }

        @Override
        public List<Change> recentChanges(String token, String service, int hours) {
            return List.of(new Change(service, "v2.14.0", "DEPLOY", "ci-bot", "2026-12-09T09:40:00Z",
                    "Raised TLS session timeout"));
        }

        @Override
        public UUID publishDocument(String token, String filename, String title, String docType, String markdown) {
            published.add(filename + "|" + docType);
            return UUID.randomUUID();
        }
    }
}
