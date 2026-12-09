package com.akiip.toolexecutionservice.application;

import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Tool calls and their approval workflow (Days 25-26).
 * <pre>
 *  tier 0 (read-only)   propose -> execute at once                               -> SUCCEEDED / FAILED
 *  tier 1 (change)      propose -> PENDING_CONFIRMATION -> requester confirms    -> execute
 *  tier 2 (risky)       propose -> PENDING_CONFIRMATION -> requester confirms
 *                               -> PENDING_APPROVAL -> someone ELSE in approver_groups approves -> execute
 *  any pending action can be rejected (approver) or cancelled (requester); unanswered ones EXPIRE after 30 min
 * </pre>
 * Every step is written to the hash-chained audit log. A tool runs with the token of the person whose decision
 * started it (the requester for tiers 0-1, the approver for tier 2), so the MCP server sees a real person.
 */
@Service
public class ActionService {

    private static final Logger log = LoggerFactory.getLogger(ActionService.class);

    private final ToolStore store;
    private final ToolCatalog catalog;
    private final McpClient mcp;
    private final AuditLog audit;
    private final ToolProperties properties;
    private final Clock clock;

    public ActionService(ToolStore store, ToolCatalog catalog, McpClient mcp, AuditLog audit, ToolProperties properties,
                         Clock clock) {
        this.store = store;
        this.catalog = catalog;
        this.mcp = mcp;
        this.audit = audit;
        this.properties = properties;
        this.clock = clock;
    }

    public record ProposeCommand(String tool, Map<String, Object> arguments, String reason, UUID incidentId,
                                 UUID conversationId) {
    }

    public Action propose(CurrentUser user, String token, ProposeCommand command, String idempotencyKey) {
        if (idempotencyKey != null && !idempotencyKey.isBlank()) {
            var existing = store.byIdempotencyKey(user.tenantId(), user.subject(), idempotencyKey.strip());
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        if (command.tool() == null || command.tool().isBlank()) {
            throw new IllegalArgumentException("'tool' is required.");
        }
        Tool tool = catalog.require(user, token, command.tool().strip());
        if (!tool.enabled()) {
            throw new ToolDeniedException("The tool '" + tool.name() + "' is disabled by an administrator.");
        }
        if (!tool.usableBy(user.groups())) {
            throw new ToolDeniedException("You may not use '" + tool.name() + "' (allowed groups: " + tool.allowedGroups() + ").");
        }
        Map<String, Object> arguments = command.arguments() == null ? Map.of() : command.arguments();
        List<String> problems = SchemaValidator.validate(tool.inputSchema(), arguments);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("Invalid arguments for " + tool.name() + ": " + String.join("; ", problems));
        }
        Instant now = Instant.now(clock);
        Action action = new Action(UUID.randomUUID(), user.tenantId(), tool.name(), arguments, command.reason(),
                tool.riskTier(), tool.riskTier() == 0 ? Action.Status.EXECUTING : Action.Status.PENDING_CONFIRMATION,
                user.username(), user.subject(), blankToNull(idempotencyKey), command.incidentId(),
                command.conversationId(), null, null, null, null, null, null, null, null, null,
                tool.riskTier() == 0 ? null : now.plus(properties.pendingTimeout()), now);
        store.insert(action);
        audit.append(user.tenantId(), user.username(), "ACTION_PROPOSED", action.id(),
                details("tool", tool.name(), "tier", tool.riskTier(), "arguments", arguments, "reason", command.reason()));
        return tool.riskTier() == 0 ? execute(action, tool, user.username(), token) : action;
    }

    public Action confirm(CurrentUser user, String token, UUID id) {
        Action action = get(user, id);
        if (!action.requesterSubject().equals(user.subject())) {
            throw new ToolDeniedException("Only the person who requested the action can confirm it.");
        }
        requireStatus(action, Action.Status.PENDING_CONFIRMATION);
        Instant now = Instant.now(clock);
        Action confirmed = new Action(action.id(), action.tenantId(), action.toolName(), action.arguments(),
                action.reason(), action.riskTier(),
                action.riskTier() >= 2 ? Action.Status.PENDING_APPROVAL : Action.Status.EXECUTING,
                action.requestedBy(), action.requesterSubject(), action.idempotencyKey(), action.incidentId(),
                action.conversationId(), now, null, null, null, null, null, null, null, null,
                action.riskTier() >= 2 ? now.plus(properties.pendingTimeout()) : null, action.createdAt());
        store.update(confirmed);
        audit.append(user.tenantId(), user.username(), "ACTION_CONFIRMED", id, details("tool", action.toolName()));
        if (confirmed.status() == Action.Status.EXECUTING) {
            return execute(confirmed, catalog.require(user, token, action.toolName()), user.username(), token);
        }
        return confirmed;
    }

    public Action approve(CurrentUser user, String token, UUID id, String comment) {
        Action action = get(user, id);
        requireStatus(action, Action.Status.PENDING_APPROVAL);
        Tool tool = catalog.require(user, token, action.toolName());
        if (!tool.approvableBy(user.groups())) {
            throw new ToolDeniedException("Approving '" + tool.name() + "' needs one of the groups " + tool.approverGroups() + ".");
        }
        if (action.requesterSubject().equals(user.subject())) {
            throw new ToolDeniedException("Four-eyes rule: you cannot approve your own action.");
        }
        Instant now = Instant.now(clock);
        Action approved = decided(action, Action.Status.APPROVED, user.username(), now, comment);
        store.update(approved);
        audit.append(user.tenantId(), user.username(), "ACTION_APPROVED", id,
                details("tool", action.toolName(), "requestedBy", action.requestedBy(), "comment", comment));
        return execute(approved.with(Action.Status.EXECUTING), tool, user.username(), token);
    }

    /** An approver rejects, or the requester cancels, a pending action. */
    public Action reject(CurrentUser user, UUID id, String comment) {
        Action action = get(user, id);
        if (!action.status().pending()) {
            throw new ActionStateException("The action is " + action.status() + "; only pending actions can be rejected.");
        }
        boolean requester = action.requesterSubject().equals(user.subject());
        Tool tool = store.tool(user.tenantId(), action.toolName()).orElse(null);
        if (!requester && (tool == null || !tool.approvableBy(user.groups()))) {
            throw new ToolDeniedException("Only the requester or an approver can reject this action.");
        }
        Action.Status status = requester ? Action.Status.CANCELLED : Action.Status.REJECTED;
        Action rejected = decided(action, status, user.username(), Instant.now(clock), comment);
        store.update(rejected);
        audit.append(user.tenantId(), user.username(), requester ? "ACTION_CANCELLED" : "ACTION_REJECTED", id,
                details("tool", action.toolName(), "comment", comment));
        return rejected;
    }

    public Action get(CurrentUser user, UUID id) {
        return store.action(user.tenantId(), id).orElseThrow(() -> new ResourceNotFoundException("Action", id));
    }

    /**
     * The approval inbox and history: approvers see what they can approve plus their own actions; others see their own.
     */
    public List<Action> list(CurrentUser user, Action.Status status, int limit) {
        List<Tool> tools = store.tools(user.tenantId());
        return store.actions(user.tenantId(), status, Math.max(1, Math.min(limit, 200))).stream()
                .filter(a -> a.requesterSubject().equals(user.subject())
                        || tools.stream().anyMatch(t -> t.name().equals(a.toolName()) && t.approvableBy(user.groups()))
                        || user.isMemberOf("platform-admins"))
                .toList();
    }

    @Scheduled(fixedDelayString = "${akiip.tools.expiry-check-interval:60s}", initialDelayString = "30s")
    public void expireOverdue() {
        for (Action action : store.expired(Instant.now(clock))) {
            store.update(action.with(Action.Status.EXPIRED));
            audit.append(action.tenantId(), "system", "ACTION_EXPIRED", action.id(),
                    details("tool", action.toolName(), "was", action.status().name()));
            log.info("Action {} ({}) expired while {}", action.id(), action.toolName(), action.status());
        }
    }

    private Action execute(Action action, Tool tool, String actor, String token) {
        Instant now = Instant.now(clock);
        Action result;
        try {
            McpClient.CallResult call = mcp.call(tool.serverUrl(), token, tool.name(), action.arguments());
            result = executed(action, call.isError() ? Action.Status.FAILED : Action.Status.SUCCEEDED, actor, now,
                    call.structured(), call.text(), call.isError() ? call.text() : null);
        } catch (RuntimeException e) {
            log.warn("Tool {} failed: {}", tool.name(), e.toString());
            result = executed(action, Action.Status.FAILED, actor, now, null, null, e.getMessage());
        }
        store.update(result);
        audit.append(action.tenantId(), actor, "ACTION_EXECUTED", action.id(), details("tool", tool.name(),
                "status", result.status().name(), "error", result.error(), "resultText", shorten(result.resultText())));
        return result;
    }

    private static Action executed(Action a, Action.Status status, String actor, Instant at, Map<String, Object> result,
                                   String text, String error) {
        return new Action(a.id(), a.tenantId(), a.toolName(), a.arguments(), a.reason(), a.riskTier(), status,
                a.requestedBy(), a.requesterSubject(), a.idempotencyKey(), a.incidentId(), a.conversationId(),
                a.confirmedAt(), a.decidedBy(), a.decidedAt(), a.decisionComment(), actor, at, result, text, error,
                null, a.createdAt());
    }

    private static Action decided(Action a, Action.Status status, String actor, Instant at, String comment) {
        return new Action(a.id(), a.tenantId(), a.toolName(), a.arguments(), a.reason(), a.riskTier(), status,
                a.requestedBy(), a.requesterSubject(), a.idempotencyKey(), a.incidentId(), a.conversationId(),
                a.confirmedAt(), actor, at, comment, null, null, null, null, null, null, a.createdAt());
    }

    private static void requireStatus(Action action, Action.Status expected) {
        if (action.status() != expected) {
            throw new ActionStateException("The action is " + action.status() + ", expected " + expected + ".");
        }
    }

    private static Map<String, Object> details(Object... keyValues) {
        Map<String, Object> details = new LinkedHashMap<>();
        for (int i = 0; i + 1 < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                details.put(String.valueOf(keyValues[i]), keyValues[i + 1]);
            }
        }
        return details;
    }

    private static String shorten(String text) {
        return text == null || text.length() <= 500 ? text : text.substring(0, 500) + "…";
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
