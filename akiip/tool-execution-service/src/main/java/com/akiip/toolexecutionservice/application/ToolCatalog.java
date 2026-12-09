package com.akiip.toolexecutionservice.application;

import com.akiip.commons.security.CurrentUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The tool catalogue of a tenant (Day 25), synced from the configured MCP servers. The first time a tenant's user
 * asks for tools, the catalogue is filled with that user's token; platform admins can re-sync later.
 *
 * <p>Default risk tier of a new tool: read-only = 0, destructive = 2, any other write = 1 (or akiip.tools.tiers.*).
 */
@Service
public class ToolCatalog {

    private static final Logger log = LoggerFactory.getLogger(ToolCatalog.class);

    private final ToolStore store;
    private final McpClient mcp;
    private final ToolProperties properties;
    private final AuditLog audit;
    private final Clock clock;

    public ToolCatalog(ToolStore store, McpClient mcp, ToolProperties properties, AuditLog audit, Clock clock) {
        this.store = store;
        this.mcp = mcp;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
    }

    /** Tools the user may call (synced first if the tenant has none yet). */
    public List<Tool> visibleTo(CurrentUser user, String token) {
        List<Tool> tools = store.tools(user.tenantId());
        if (tools.isEmpty()) {
            sync(user, token);
            tools = store.tools(user.tenantId());
        }
        return tools.stream().filter(t -> t.enabled() && t.usableBy(user.groups())).toList();
    }

    public Tool require(CurrentUser user, String token, String name) {
        if (store.tools(user.tenantId()).isEmpty()) {
            sync(user, token);
        }
        return store.tool(user.tenantId(), name)
                .orElseThrow(() -> new IllegalArgumentException("Unknown tool '" + name + "'."));
    }

    /** Every tool of the tenant, also disabled ones (admin view). */
    public List<Tool> all(CurrentUser user) {
        return store.tools(user.tenantId());
    }

    public record Settings(Boolean enabled, Integer riskTier, List<String> allowedGroups, List<String> approverGroups) {
    }

    /**
     * Day 26: an admin changes a tool's settings. Safety rule: a tool that changes systems can never be tier 0
     * (it would run without anyone confirming), and a tier 2 tool needs at least one approver group.
     */
    public Tool configure(CurrentUser user, String name, Settings settings) {
        Tool tool = store.tool(user.tenantId(), name)
                .orElseThrow(() -> new IllegalArgumentException("Unknown tool '" + name + "'."));
        boolean enabled = settings.enabled() == null ? tool.enabled() : settings.enabled();
        int tier = settings.riskTier() == null ? tool.riskTier() : settings.riskTier();
        Set<String> allowed = settings.allowedGroups() == null ? tool.allowedGroups() : Set.copyOf(settings.allowedGroups());
        Set<String> approvers = settings.approverGroups() == null ? tool.approverGroups() : Set.copyOf(settings.approverGroups());
        if (tier < 0 || tier > 2) {
            throw new IllegalArgumentException("riskTier must be 0, 1 or 2.");
        }
        if (tier == 0 && !tool.readOnly()) {
            throw new IllegalArgumentException(name + " changes systems, so it cannot be tier 0 (run without confirmation).");
        }
        if (tier == 2 && approvers.isEmpty()) {
            throw new IllegalArgumentException("A tier 2 tool needs at least one approver group.");
        }
        store.updateSettings(user.tenantId(), name, enabled, tier, allowed, approvers);
        audit.append(user.tenantId(), user.username(), "TOOL_SETTINGS_CHANGED", null, Map.of("tool", name,
                "enabled", enabled, "riskTier", tier, "allowedGroups", allowed.stream().sorted().toList(),
                "approverGroups", approvers.stream().sorted().toList()));
        return store.tool(user.tenantId(), name).orElseThrow();
    }

    /** Reads tools/list of every server and stores new or changed tools. Returns the number of tools seen. */
    public int sync(CurrentUser user, String token) {
        int seen = 0;
        List<String> failures = new ArrayList<>();
        for (String server : properties.servers()) {
            try {
                for (McpClient.ServerTool t : mcp.listTools(server, token)) {
                    int tier = properties.tiers().getOrDefault(t.name(), t.readOnly() ? 0 : t.destructive() ? 2 : 1);
                    store.upsertFromServer(new Tool(UUID.randomUUID(), user.tenantId(), t.name(), server, t.title(),
                            t.description(), t.inputSchema(), t.readOnly(), t.destructive(), tier, true,
                            tier == 0 ? Set.of() : Set.copyOf(properties.writeAllowedGroups()),
                            Set.copyOf(properties.approverGroups()), Instant.now(clock)));
                    seen++;
                }
            } catch (RuntimeException e) {
                log.warn("Syncing tools from {} failed: {}", server, e.toString());
                failures.add(server + ": " + e.getMessage());
            }
        }
        audit.append(user.tenantId(), user.username(), "TOOLS_SYNCED", null, Map.of("tools", seen, "failures", failures));
        if (seen == 0 && !failures.isEmpty()) {
            throw new IllegalStateException("No MCP server could be reached: " + String.join("; ", failures));
        }
        return seen;
    }
}
