package com.akiip.incidentintelligenceservice.adapter.in.web;

import com.akiip.incidentintelligenceservice.application.AlertmanagerPayload;
import com.akiip.incidentintelligenceservice.application.BriefingService;
import com.akiip.incidentintelligenceservice.application.IncidentProperties;
import com.akiip.incidentintelligenceservice.application.IncidentService;
import com.akiip.incidentintelligenceservice.application.ServiceTokens;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

/**
 * POST /api/v1/webhooks/alertmanager (Day 21). Alertmanager cannot get a Keycloak token, so this path is public
 * and checked with a shared secret instead: header {@code X-AKIIP-Webhook-Token} must equal
 * akiip.incidents.webhook-token (compared in constant time). Configure Alertmanager with:
 * <pre>
 * receivers:
 *   - name: akiip
 *     webhook_configs:
 *       - url: http://host.docker.internal:8084/api/v1/webhooks/alertmanager
 *         http_config:
 *           http_headers:
 *             X-AKIIP-Webhook-Token: { values: [dev-webhook-token-change-me] }
 * </pre>
 * New incidents get a briefing in the background when akiip.incidents.auto-briefing=true (Day 22).
 */
@RestController
@RequestMapping("/api/v1/webhooks")
class AlertmanagerWebhookController {

    private static final Logger log = LoggerFactory.getLogger(AlertmanagerWebhookController.class);

    private final IncidentService incidents;
    private final BriefingService briefings;
    private final ServiceTokens serviceTokens;
    private final IncidentProperties properties;
    private final ExecutorService executor;

    AlertmanagerWebhookController(IncidentService incidents, BriefingService briefings, ServiceTokens serviceTokens,
                                  IncidentProperties properties, @Qualifier("backgroundExecutor") ExecutorService executor) {
        this.incidents = incidents;
        this.briefings = briefings;
        this.serviceTokens = serviceTokens;
        this.properties = properties;
        this.executor = executor;
    }

    @PostMapping("/alertmanager")
    ResponseEntity<?> alertmanager(@RequestHeader(value = "X-AKIIP-Webhook-Token", required = false) String token,
                                   @RequestBody AlertmanagerPayload payload) {
        if (!validToken(token)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(java.util.Map.of("error", "invalid webhook token"));
        }
        UUID tenantId = properties.webhookTenantId();
        IncidentService.AlertResult result = incidents.ingest(tenantId, payload);
        if (properties.autoBriefing()) {
            for (UUID id : result.opened()) {
                executor.execute(() -> {
                    try {
                        briefings.brief(tenantId, id, "incident-bot", serviceTokens.token());
                    } catch (RuntimeException e) {
                        log.warn("Automatic briefing of incident {} failed: {}", id, e.toString());
                    }
                });
            }
        }
        return ResponseEntity.ok(result);
    }

    private boolean validToken(String token) {
        String expected = properties.webhookToken();
        if (expected == null || expected.isBlank() || token == null) {
            return false;
        }
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), token.getBytes(StandardCharsets.UTF_8));
    }
}
