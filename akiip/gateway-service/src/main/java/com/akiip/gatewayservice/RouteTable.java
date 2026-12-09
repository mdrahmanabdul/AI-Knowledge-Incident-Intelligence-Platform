package com.akiip.gatewayservice;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Which service handles which path (Day 27). Longest prefix first. /internal/** is deliberately absent: internal
 * APIs (the LLM gateway's generate endpoint) are not reachable from outside. The one exception is the caller's own
 * LLM usage, exposed as /api/v1/usage/me.
 */
@Component
public class RouteTable {

    /** @param rewriteTo when not null, the matched prefix is replaced by this on the target */
    public record Route(String prefix, String target, String rewriteTo, String service) {

        String targetPath(String path) {
            return rewriteTo == null ? path : rewriteTo + path.substring(prefix.length());
        }
    }

    private final List<Route> routes;

    public RouteTable(EdgeProperties p) {
        routes = List.of(
                new Route("/api/v1/search", p.query(), null, "query"),
                new Route("/api/v1/query", p.query(), null, "query"),
                new Route("/api/v1/conversations", p.query(), null, "query"),
                new Route("/api/v1/messages", p.query(), null, "query"),
                new Route("/api/v1/chunks", p.query(), null, "query"),
                new Route("/api/v1/me", p.query(), null, "query"),
                new Route("/api/v1/documents", p.ingestion(), null, "ingestion"),
                new Route("/api/v1/ingestion-jobs", p.ingestion(), null, "ingestion"),
                new Route("/api/v1/incidents", p.incidents(), null, "incidents"),
                new Route("/api/v1/analytics", p.incidents(), null, "incidents"),
                new Route("/api/v1/webhooks", p.incidents(), null, "incidents"),
                new Route("/api/v1/tools", p.tools(), null, "tools"),
                new Route("/api/v1/actions", p.tools(), null, "tools"),
                new Route("/api/v1/audit", p.tools(), null, "tools"),
                new Route("/api/v1/admin", p.admin(), null, "admin"),
                new Route("/api/v1/usage/me", p.llmGateway(), "/internal/v1/usage/me", "llm-gateway"));
    }

    public Optional<Route> match(String path) {
        return routes.stream()
                .filter(r -> path.equals(r.prefix()) || path.startsWith(r.prefix() + "/"))
                .max((a, b) -> Integer.compare(a.prefix().length(), b.prefix().length()));
    }

    public List<Route> all() {
        return routes;
    }
}
