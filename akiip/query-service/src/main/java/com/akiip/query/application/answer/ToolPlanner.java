package com.akiip.query.application.answer;

import com.akiip.query.application.port.out.LlmPort;
import com.akiip.query.application.port.out.LlmRequest;
import com.akiip.query.application.port.out.ToolExecutionPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Step 7 of the platform, inside answers (Day 25): decides whether a tool would help answer the question.
 * The LLM (purpose PLAN) sees the user's tools and replies with JSON {"tool": ..., "arguments": {...}} or
 * {"tool": null}. The model only <i>chooses</i>: tool-execution-service enforces permissions, schemas and tiers, so
 * a read-only tool runs, while anything that changes a system becomes a proposal the user must confirm.
 */
@Component
public class ToolPlanner {

    private static final Logger log = LoggerFactory.getLogger(ToolPlanner.class);
    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
    };

    static final String SYSTEM_PROMPT = """
            You decide if a tool is needed to answer an engineer's question.
            Choose a tool only if the question asks about the CURRENT state of a system (a metric now, recent deploys,
            pod status) or explicitly asks to perform an action (restart, create a ticket). For questions answered by
            documentation (how to fix, what causes, what does X mean) choose no tool.
            Reply with JSON only, no explanation:
            {"tool": "<tool name>", "arguments": {<arguments matching the tool's schema>}}
            or {"tool": null}""";

    private final LlmPort llm;
    private final JsonMapper json;

    public ToolPlanner(LlmPort llm, JsonMapper json) {
        this.llm = llm;
        this.json = json;
    }

    public record Plan(String tool, Map<String, Object> arguments) {
    }

    public Optional<Plan> plan(String question, List<ToolExecutionPort.ToolInfo> tools) {
        if (tools.isEmpty()) {
            return Optional.empty();
        }
        StringBuilder catalogue = new StringBuilder("Tools:\n");
        for (ToolExecutionPort.ToolInfo tool : tools) {
            catalogue.append("- ").append(tool.name()).append(": ").append(tool.description())
                    .append(tool.riskTier() > 0 ? " (changes a system)" : " (read-only)")
                    .append(" Arguments schema: ").append(json.writeValueAsString(tool.inputSchema().getOrDefault("properties", Map.of())))
                    .append('\n');
        }
        try {
            String reply = llm.generate(LlmRequest.of("PLAN", SYSTEM_PROMPT, catalogue + "\nQuestion: " + question, 0.0)).text();
            return parse(reply, tools);
        } catch (RuntimeException e) {
            log.warn("Tool planning failed, answering without tools: {}", e.toString());
            return Optional.empty();
        }
    }

    Optional<Plan> parse(String reply, List<ToolExecutionPort.ToolInfo> tools) {
        if (reply == null) {
            return Optional.empty();
        }
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return Optional.empty();
        }
        try {
            JsonNode node = json.readTree(reply.substring(start, end + 1));
            String tool = node.path("tool").isString() ? node.get("tool").asString().strip() : null;
            if (tool == null || tool.isEmpty() || tools.stream().noneMatch(t -> t.name().equals(tool))) {
                return Optional.empty();
            }
            Map<String, Object> arguments = node.path("arguments").isObject()
                    ? json.convertValue(node.get("arguments"), MAP) : Map.of();
            return Optional.of(new Plan(tool, arguments));
        } catch (RuntimeException e) {
            log.debug("Unparseable tool plan: {}", reply);
            return Optional.empty();
        }
    }
}
