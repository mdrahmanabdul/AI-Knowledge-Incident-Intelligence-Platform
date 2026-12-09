package com.akiip.incidentintelligenceservice.application;

import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.incidentintelligenceservice.domain.Incident;
import com.akiip.incidentintelligenceservice.domain.IncidentEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Postmortem drafts (Day 23). The incident's facts, its timeline and the copilot briefing become a blameless
 * postmortem in the same structure as the existing ones (Summary, Impact, Timeline, Root cause, What went well,
 * What went wrong, Action items). With {@code publish=true} the draft is uploaded to ingestion-service as a
 * POSTMORTEM document: the next similar incident finds it. That closes the loop from incident to knowledge.
 */
@Service
public class PostmortemService {

    private static final Logger log = LoggerFactory.getLogger(PostmortemService.class);
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");

    static final String SYSTEM_PROMPT = """
            You write blameless postmortems for a payments company. Use ONLY the facts given. Markdown with exactly:
            # Postmortem: <title>, <date>
            Severity, duration and customer impact in one line.
            ## Summary
            ## Timeline (IST)
            ## Root cause
            ## What went well
            ## What went wrong
            ## Action items
            Write "TODO: confirm" where a fact is missing; never invent numbers, names or causes.
            Action items: numbered, each with an owner placeholder like (owner: TBD). Blame systems and processes, not people.""";

    private final IncidentStore store;
    private final KnowledgeClient knowledge;
    private final Clock clock;

    public PostmortemService(IncidentStore store, KnowledgeClient knowledge, Clock clock) {
        this.store = store;
        this.knowledge = knowledge;
        this.clock = clock;
    }

    public IncidentStore.PostmortemDraft draft(UUID tenantId, UUID incidentId, String actor, String token, boolean publish) {
        Incident incident = store.find(tenantId, incidentId)
                .orElseThrow(() -> new ResourceNotFoundException("Incident", incidentId));
        List<IncidentEvent> timeline = store.timeline(tenantId, incidentId);
        String briefing = store.latestBriefing(tenantId, incidentId).map(IncidentStore.Briefing::content).orElse(null);

        String content;
        String model = null;
        try {
            KnowledgeClient.Generated generated = knowledge.generate(token, "POSTMORTEM", SYSTEM_PROMPT,
                    facts(incident, timeline, briefing), 0.2, 1500);
            content = generated.text();
            model = generated.model();
        } catch (RuntimeException e) {
            log.warn("LLM unavailable for the postmortem of {}: {}", incidentId, e.toString());
            content = template(incident, timeline);
        }

        UUID documentId = null;
        if (publish) {
            String date = DateTimeFormatter.ofPattern("yyyy-MM").format(incident.startedAt().atZone(IST));
            String slug = incident.title().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
            slug = slug.length() > 50 ? slug.substring(0, 50) : slug;
            documentId = knowledge.publishDocument(token, "postmortem-" + date + "-" + slug + ".md",
                    "Postmortem: " + incident.title(), "POSTMORTEM", content);
        }
        IncidentStore.PostmortemDraft draft = new IncidentStore.PostmortemDraft(UUID.randomUUID(), incidentId, content,
                model, actor, documentId, Instant.now(clock));
        store.saveDraft(tenantId, draft);
        store.addEvent(tenantId, new IncidentEvent(UUID.randomUUID(), incidentId, IncidentEvent.POSTMORTEM_DRAFT, actor,
                documentId == null ? "Postmortem draft written" : "Postmortem draft published to the knowledge base",
                documentId == null ? Map.of() : Map.of("documentId", documentId.toString()), Instant.now(clock)));
        return draft;
    }

    static String facts(Incident i, List<IncidentEvent> timeline, String briefing) {
        StringBuilder text = new StringBuilder("Incident facts:\n")
                .append("- Title: ").append(i.title()).append('\n')
                .append("- Service: ").append(i.service()).append('\n')
                .append("- Severity: ").append(i.severity()).append('\n')
                .append("- Status: ").append(i.status()).append('\n')
                .append("- Started: ").append(ist(i.startedAt())).append('\n')
                .append("- Resolved: ").append(i.resolvedAt() == null ? "not yet" : ist(i.resolvedAt())).append('\n');
        Duration ttr = i.timeToResolve();
        if (ttr != null) {
            text.append("- Duration: ").append(ttr.toMinutes()).append(" minutes\n");
        }
        if (i.alertName() != null) {
            text.append("- Alert: ").append(i.alertName()).append('\n');
        }
        if (!i.errorSignatures().isEmpty()) {
            text.append("- Error codes: ").append(String.join(", ", i.errorSignatures())).append('\n');
        }
        text.append("- Description: ").append(orTodo(i.summary())).append('\n')
                .append("- Root cause: ").append(orTodo(i.rootCause())).append('\n')
                .append("- Root cause category: ").append(orTodo(i.rootCauseCategory())).append('\n')
                .append("- Resolution: ").append(orTodo(i.resolution())).append("\n\nTimeline:\n");
        for (IncidentEvent e : timeline) {
            text.append("- ").append(ist(e.at())).append(' ').append(e.type()).append(" (").append(e.actor()).append("): ")
                    .append(e.message()).append('\n');
        }
        if (briefing != null) {
            text.append("\nCopilot briefing written during the incident (for context):\n").append(briefing).append('\n');
        }
        return text.toString();
    }

    /** The draft without an LLM: the structure, filled with what is known. */
    static String template(Incident i, List<IncidentEvent> timeline) {
        StringBuilder md = new StringBuilder("# Postmortem: ").append(i.title()).append(", ")
                .append(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH).format(i.startedAt().atZone(IST))).append("\n\n")
                .append("Severity: ").append(i.severity()).append(". Duration: ")
                .append(i.timeToResolve() == null ? "TODO: confirm" : i.timeToResolve().toMinutes() + " minutes")
                .append(". Customer impact: TODO: confirm.\n\n## Summary\n").append(orTodo(i.summary()))
                .append("\n\n## Timeline (IST)\n");
        for (IncidentEvent e : timeline) {
            md.append("- ").append(DateTimeFormatter.ofPattern("HH:mm").format(e.at().atZone(IST))).append(' ')
                    .append(e.message()).append('\n');
        }
        return md.append("\n## Root cause\n").append(orTodo(i.rootCause()))
                .append("\n\n## What went well\nTODO: confirm\n\n## What went wrong\nTODO: confirm\n\n## Action items\n1. TODO (owner: TBD)\n")
                .toString();
    }

    private static String ist(Instant instant) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(instant.atZone(IST)) + " IST";
    }

    private static String orTodo(String value) {
        return value == null || value.isBlank() ? "TODO: confirm" : value;
    }
}
