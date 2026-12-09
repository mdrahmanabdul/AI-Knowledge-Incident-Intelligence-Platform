package com.akiip.incidentintelligenceservice.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.UUID;

/**
 * akiip.incidents.* (explained in application.properties).
 *
 * @param webhookToken       shared secret Alertmanager sends in the X-AKIIP-Webhook-Token header
 * @param webhookTenantId    tenant that incidents from this Alertmanager belong to
 * @param autoBriefing       write a briefing as soon as an alert opens a new incident (needs the service account)
 * @param slackWebhookUrl    Slack incoming webhook to post briefings to; empty = off
 * @param queryServiceUrl    search (runbooks, postmortems)
 * @param llmGatewayUrl      text generation
 * @param toolServiceUrl     recent deploys through the tool execution service (Day 25); empty = skip
 * @param ingestionServiceUrl publishing postmortems to the knowledge base (Day 23)
 * @param similarLookbackDays how far back similar incidents are searched
 */
@ConfigurationProperties(prefix = "akiip.incidents")
public record IncidentProperties(String webhookToken,
                                 @DefaultValue("00000000-0000-0000-0000-000000000001") UUID webhookTenantId,
                                 @DefaultValue("false") boolean autoBriefing,
                                 @DefaultValue("") String slackWebhookUrl,
                                 @DefaultValue("http://localhost:8081") String queryServiceUrl,
                                 @DefaultValue("http://localhost:8083") String llmGatewayUrl,
                                 @DefaultValue("") String toolServiceUrl,
                                 @DefaultValue("http://localhost:8082") String ingestionServiceUrl,
                                 @DefaultValue("730") int similarLookbackDays) {
}
