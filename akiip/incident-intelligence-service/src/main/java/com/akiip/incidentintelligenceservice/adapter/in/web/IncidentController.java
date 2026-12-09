package com.akiip.incidentintelligenceservice.adapter.in.web;

import com.akiip.commons.security.BearerToken;
import com.akiip.commons.security.CurrentUser;
import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.incidentintelligenceservice.application.BriefingService;
import com.akiip.incidentintelligenceservice.application.IncidentService;
import com.akiip.incidentintelligenceservice.application.IncidentStore;
import com.akiip.incidentintelligenceservice.application.PostmortemService;
import com.akiip.incidentintelligenceservice.application.SimilarityService;
import com.akiip.incidentintelligenceservice.domain.Incident;
import com.akiip.incidentintelligenceservice.domain.IncidentEvent;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * Incidents (Days 21-23). Every call is scoped to the caller's tenant; calls to other services (search, LLM,
 * tools, publishing) forward the caller's token, so their permissions and quotas apply.
 * <pre>
 * GET   /api/v1/incidents?status=TRIGGERED&amp;service=upi-switch-adapter&amp;limit=50
 * POST  /api/v1/incidents                         open one by hand
 * GET   /api/v1/incidents/{id}
 * PATCH /api/v1/incidents/{id}                    status, severity, root cause, resolution ...
 * POST  /api/v1/incidents/{id}/notes              {"message": "..."}
 * GET   /api/v1/incidents/{id}/timeline
 * GET   /api/v1/incidents/{id}/similar?limit=5    past incidents + postmortems/reports
 * POST  /api/v1/incidents/similar                 {"text": "alert or error text"}
 * POST  /api/v1/incidents/{id}/briefing           copilot briefing (Day 22)
 * GET   /api/v1/incidents/{id}/briefing           the latest briefing
 * POST  /api/v1/incidents/{id}/postmortem-draft?publish=false   (Day 23)
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/incidents")
class IncidentController {

    private final IncidentService incidents;
    private final SimilarityService similarity;
    private final BriefingService briefings;
    private final PostmortemService postmortems;
    private final IncidentStore store;

    IncidentController(IncidentService incidents, SimilarityService similarity, BriefingService briefings,
                       PostmortemService postmortems, IncidentStore store) {
        this.incidents = incidents;
        this.similarity = similarity;
        this.briefings = briefings;
        this.postmortems = postmortems;
        this.store = store;
    }

    @GetMapping
    List<Incident> list(CurrentUser user, @RequestParam(required = false) String status,
                        @RequestParam(required = false) String service, @RequestParam(defaultValue = "50") int limit) {
        return incidents.list(user, status, service, limit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Incident create(CurrentUser user, @RequestBody IncidentService.CreateCommand command) {
        return incidents.create(user, command);
    }

    @GetMapping("/{id}")
    Incident get(CurrentUser user, @PathVariable UUID id) {
        return incidents.get(user, id);
    }

    @PatchMapping("/{id}")
    Incident update(CurrentUser user, @PathVariable UUID id, @RequestBody IncidentService.UpdateCommand command) {
        return incidents.update(user, id, command);
    }

    @PostMapping("/{id}/notes")
    @ResponseStatus(HttpStatus.CREATED)
    IncidentEvent note(CurrentUser user, @PathVariable UUID id, @RequestBody NoteRequest request) {
        return incidents.addNote(user, id, request.message());
    }

    @GetMapping("/{id}/timeline")
    List<IncidentEvent> timeline(CurrentUser user, @PathVariable UUID id) {
        return incidents.timeline(user, id);
    }

    @GetMapping("/{id}/similar")
    SimilarityService.Similar similar(CurrentUser user, @PathVariable UUID id, @RequestParam(defaultValue = "5") int limit) {
        return similarity.forIncident(incidents.get(user, id), token(), Math.max(1, Math.min(limit, 20)));
    }

    @PostMapping("/similar")
    SimilarityService.Similar similarToText(CurrentUser user, @RequestBody SimilarRequest request) {
        return similarity.forText(user, token(), request.text(), request.limit() == null ? 5 : Math.max(1, Math.min(request.limit(), 20)));
    }

    @PostMapping("/{id}/briefing")
    IncidentStore.Briefing brief(CurrentUser user, @PathVariable UUID id) {
        incidents.get(user, id);
        return briefings.brief(user.tenantId(), id, user.username(), token());
    }

    @GetMapping("/{id}/briefing")
    IncidentStore.Briefing latestBriefing(CurrentUser user, @PathVariable UUID id) {
        incidents.get(user, id);
        return store.latestBriefing(user.tenantId(), id)
                .orElseThrow(() -> new ResourceNotFoundException("Briefing of incident", id));
    }

    @PostMapping("/{id}/postmortem-draft")
    IncidentStore.PostmortemDraft postmortem(CurrentUser user, @PathVariable UUID id,
                                             @RequestParam(defaultValue = "false") boolean publish) {
        incidents.get(user, id);
        return postmortems.draft(user.tenantId(), id, user.username(), token(), publish);
    }

    private static String token() {
        return BearerToken.current().orElseThrow(() -> new IllegalStateException("No bearer token in this request"));
    }

    public record NoteRequest(String message) {
    }

    public record SimilarRequest(String text, Integer limit) {
    }
}
