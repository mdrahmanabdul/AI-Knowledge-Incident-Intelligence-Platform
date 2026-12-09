package com.akiip.toolexecutionservice.application;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * akiip.tools.* (explained in application.properties).
 *
 * @param servers                MCP endpoints whose tools are offered
 * @param tiers                  risk tier per tool name, overriding the default from the MCP annotations
 * @param writeAllowedGroups     who may call tier 1-2 tools of a newly synced tool (admins can change it later)
 * @param approverGroups         who may approve tier 2 actions of a newly synced tool
 * @param pendingTimeout         unanswered confirmations / approvals expire after this
 */
@ConfigurationProperties(prefix = "akiip.tools")
public record ToolProperties(@DefaultValue("http://localhost:8087/mcp") List<String> servers,
                             Map<String, Integer> tiers,
                             @DefaultValue({"sre", "platform-admins"}) List<String> writeAllowedGroups,
                             @DefaultValue("sre") List<String> approverGroups,
                             @DefaultValue("30m") Duration pendingTimeout) {

    public ToolProperties {
        tiers = tiers == null ? Map.of() : Map.copyOf(tiers);
    }
}
