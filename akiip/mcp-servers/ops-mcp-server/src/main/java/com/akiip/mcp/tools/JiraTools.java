package com.akiip.mcp.tools;

import com.akiip.commons.security.CurrentUser;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** jira.create_ticket (write, not destructive). SIMULATED: returns a ticket key; wire Jira's REST API to make it real. */
@Component
class JiraTools implements McpTool {

    private final AtomicInteger next = new AtomicInteger(1200);

    @Override
    public String name() {
        return "jira.create_ticket";
    }

    @Override
    public String title() {
        return "Create a ticket";
    }

    @Override
    public String description() {
        return "Creates a ticket (e.g. a postmortem action item) in a Jira project. Simulated.";
    }

    @Override
    public Map<String, Object> inputSchema() {
        return McpTool.schema(Map.of("project", McpTool.string("Project key, e.g. PAY"),
                "summary", McpTool.string("One-line summary"),
                "description", McpTool.string("Details")), "project", "summary");
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public Result call(Map<String, Object> arguments, CurrentUser user) {
        String key = arguments.get("project") + "-" + next.incrementAndGet();
        return Result.ok("Created " + key + ": " + arguments.get("summary") + " (simulated)",
                Map.of("key", key, "reporter", user.username(), "source", "simulated"));
    }
}
