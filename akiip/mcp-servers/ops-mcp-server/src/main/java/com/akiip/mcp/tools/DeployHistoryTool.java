package com.akiip.mcp.tools;

import com.akiip.commons.security.CurrentUser;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * cicd.deploy_history (read-only): deploys and config changes of a service in the last hours. Demo data for the
 * fictional payments platform of the sample corpus; replace with your CI/CD system's API (GitHub Actions, Argo CD).
 */
@Component
class DeployHistoryTool implements McpTool {

    private record Change(String service, String version, String kind, String author, long minutesAgo, String description) {
    }

    private static final List<Change> CHANGES = List.of(
            new Change("upi-switch-adapter", "v2.14.0", "DEPLOY", "ci-bot (merge by priya)", 25,
                    "Raise TLS session timeout and refactor switch client configuration"),
            new Change("upi-switch-adapter", "config-381", "CONFIG_CHANGE", "arjun", 140,
                    "switch.pool.max 200 -> 180 (cost reduction)"),
            new Change("ledger-writer", "v5.2.0", "DEPLOY", "ci-bot (merge by arjun)", 190,
                    "Add fraud enrichment call per message"),
            new Change("refund-api", "v3.9.1", "DEPLOY", "ci-bot", 600, "Dependency updates"),
            new Change("partner-gateway", "v1.8.0", "DEPLOY", "ci-bot", 1500, "Renewed partner TLS certificate"));

    @Override
    public String name() {
        return "cicd.deploy_history";
    }

    @Override
    public String title() {
        return "Recent deploys and config changes";
    }

    @Override
    public String description() {
        return "Lists deployments, config changes and rollbacks of a service in the last N hours, newest first.";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return McpTool.schema(Map.of("service", McpTool.string("Service name, e.g. upi-switch-adapter"),
                "hours", McpTool.integer("How many hours back", 1, 168)), "service");
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public Result call(Map<String, Object> arguments, CurrentUser user) {
        String service = String.valueOf(arguments.get("service"));
        int hours = arguments.get("hours") instanceof Number n ? n.intValue() : 24;
        List<Map<String, Object>> changes = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Change c : CHANGES) {
            if (c.service().equals(service) && c.minutesAgo() <= hours * 60L) {
                Map<String, Object> change = new LinkedHashMap<>();
                change.put("service", c.service());
                change.put("version", c.version());
                change.put("kind", c.kind());
                change.put("author", c.author());
                change.put("at", DemoClock.minutesAgo(c.minutesAgo()));
                change.put("description", c.description());
                changes.add(change);
                text.append(change.get("at")).append(' ').append(c.kind()).append(' ').append(c.version())
                        .append(" by ").append(c.author()).append(": ").append(c.description()).append('\n');
            }
        }
        return Result.ok(changes.isEmpty() ? "No changes to " + service + " in the last " + hours + " hours." : text.toString().strip(),
                Map.of("service", service, "hours", hours, "changes", changes, "source", "demo data", "asOf", Instant.now().toString()));
    }
}
