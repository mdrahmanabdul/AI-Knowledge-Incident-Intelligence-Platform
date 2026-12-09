package com.akiip.toolexecutionservice.adapter.in.web;

import com.akiip.commons.security.BearerToken;
import com.akiip.commons.security.CurrentUser;
import com.akiip.toolexecutionservice.application.Action;
import com.akiip.toolexecutionservice.application.ActionService;
import com.akiip.toolexecutionservice.application.AuditLog;
import com.akiip.toolexecutionservice.application.Tool;
import com.akiip.toolexecutionservice.application.ToolCatalog;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Tools and actions (Days 25-26).
 * <pre>
 * GET  /api/v1/tools                          tools I may use (tier, schema)
 * POST /api/v1/tools/sync                     re-read the MCP servers (platform admins)
 * GET  /api/v1/tools/admin                    all tools with settings (platform admins, Day 26)
 * PATCH /api/v1/tools/{name}                  enable/disable, risk tier, allowed and approver groups (platform admins)
 * POST /api/v1/actions                        {"tool", "arguments", "reason", "incidentId"} + Idempotency-Key header
 * GET  /api/v1/actions?status=PENDING_APPROVAL   approval inbox / my actions
 * GET  /api/v1/actions/{id}
 * POST /api/v1/actions/{id}/confirm           requester confirms (tier 1-2)
 * POST /api/v1/actions/{id}/approve           {"comment"}: another person from approver_groups (tier 2)
 * POST /api/v1/actions/{id}/reject            {"comment"}: approver rejects, or requester cancels
 * GET  /api/v1/audit?limit=100                hash-chained audit log (platform admins)
 * GET  /api/v1/audit/verify                   recomputes the chain
 * </pre>
 */
@RestController
class ToolController {

    private final ToolCatalog catalog;
    private final ActionService actions;
    private final AuditLog audit;

    ToolController(ToolCatalog catalog, ActionService actions, AuditLog audit) {
        this.catalog = catalog;
        this.actions = actions;
        this.audit = audit;
    }

    @GetMapping("/api/v1/tools")
    List<Tool> tools(CurrentUser user) {
        return catalog.visibleTo(user, token());
    }

    /** Day 26: all tools with their settings, disabled ones included (platform admins). */
    @GetMapping("/api/v1/tools/admin")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    List<Tool> allTools(CurrentUser user) {
        return catalog.all(user);
    }

    /** Day 26: {"enabled": false} / {"riskTier": 2, "approverGroups": ["sre"]} / {"allowedGroups": [...]} */
    @PatchMapping("/api/v1/tools/{name}")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    Tool configure(CurrentUser user, @PathVariable String name, @RequestBody ToolCatalog.Settings settings) {
        return catalog.configure(user, name, settings);
    }

    @PostMapping("/api/v1/tools/sync")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    Map<String, Object> sync(CurrentUser user) {
        return Map.of("tools", catalog.sync(user, token()));
    }

    @PostMapping("/api/v1/actions")
    Action propose(CurrentUser user, @RequestBody ActionService.ProposeCommand command,
                   @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return actions.propose(user, token(), command, idempotencyKey);
    }

    @GetMapping("/api/v1/actions")
    List<Action> list(CurrentUser user, @RequestParam(required = false) String status,
                      @RequestParam(defaultValue = "50") int limit) {
        Action.Status parsed;
        try {
            parsed = status == null || status.isBlank() ? null : Action.Status.valueOf(status.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown status '" + status + "'.");
        }
        return actions.list(user, parsed, limit);
    }

    @GetMapping("/api/v1/actions/{id}")
    Action get(CurrentUser user, @PathVariable UUID id) {
        return actions.get(user, id);
    }

    @PostMapping("/api/v1/actions/{id}/confirm")
    Action confirm(CurrentUser user, @PathVariable UUID id) {
        return actions.confirm(user, token(), id);
    }

    @PostMapping("/api/v1/actions/{id}/approve")
    Action approve(CurrentUser user, @PathVariable UUID id, @RequestBody(required = false) Decision decision) {
        return actions.approve(user, token(), id, decision == null ? null : decision.comment());
    }

    @PostMapping("/api/v1/actions/{id}/reject")
    Action reject(CurrentUser user, @PathVariable UUID id, @RequestBody(required = false) Decision decision) {
        return actions.reject(user, id, decision == null ? null : decision.comment());
    }

    @GetMapping("/api/v1/audit")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    List<AuditLog.Entry> audit(CurrentUser user, @RequestParam(defaultValue = "100") int limit) {
        return audit.recent(user.tenantId(), Math.max(1, Math.min(limit, 1000)));
    }

    @GetMapping("/api/v1/audit/verify")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    Map<String, Object> verify(CurrentUser user) {
        Long broken = audit.firstBrokenLink(user.tenantId());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("intact", broken == null);
        result.put("firstBrokenEventId", broken);
        return result;
    }

    private static String token() {
        return BearerToken.current().orElseThrow(() -> new IllegalStateException("No bearer token in this request"));
    }

    public record Decision(String comment) {
    }
}
