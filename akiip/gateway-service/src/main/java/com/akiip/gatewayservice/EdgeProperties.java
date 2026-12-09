package com.akiip.gatewayservice;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * akiip.edge.* (Day 27).
 *
 * @param query / ingestion / incidents / tools / admin / llmGateway  base URLs of the services
 * @param requestsPerMinute     per user, for most calls
 * @param llmRequestsPerMinute  per user, for calls that run the LLM (answers, briefings, postmortems)
 * @param llmPaths              path patterns that count as LLM calls ("*" = one path segment)
 * @param timeout               longest wait for a service (streamed answers included)
 * @param webAppDir             folder of the built web app (web-app/dist) to serve at /; empty = don't serve it
 */
@ConfigurationProperties(prefix = "akiip.edge")
public record EdgeProperties(@DefaultValue("http://localhost:8081") String query,
                             @DefaultValue("http://localhost:8082") String ingestion,
                             @DefaultValue("http://localhost:8084") String incidents,
                             @DefaultValue("http://localhost:8085") String tools,
                             @DefaultValue("http://localhost:8086") String admin,
                             @DefaultValue("http://localhost:8083") String llmGateway,
                             @DefaultValue("120") int requestsPerMinute,
                             @DefaultValue("20") int llmRequestsPerMinute,
                             @DefaultValue({"/api/v1/query", "/api/v1/conversations/*/messages", "/api/v1/incidents/*/briefing",
                                     "/api/v1/incidents/*/postmortem-draft"}) List<String> llmPaths,
                             @DefaultValue("180s") Duration timeout,
                             @DefaultValue("") String webAppDir) {
}
