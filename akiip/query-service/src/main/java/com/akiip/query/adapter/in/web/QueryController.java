package com.akiip.query.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.query.application.answer.AnswerCommand;
import com.akiip.query.application.answer.AnswerService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashSet;
import java.util.List;

/**
 * POST /api/v1/query: one-shot grounded answer, no conversation (Days 13-14). For integrations and scripts;
 * the chat UI uses /api/v1/conversations/{id}/messages (Days 15-16).
 * <pre>
 * { "question": "How do I fix UPI switch timeouts with ERR-1042?",   required
 *   "docTypes": ["RUNBOOK", "POSTMORTEM"],                           optional, default all
 *   "maxSources": 8,                                                 optional, 1..akiip.answer.max-sources
 *   "allowTools": true }                                             optional (Day 25): live data / propose actions
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/query")
class QueryController {

    private final AnswerService answers;

    QueryController(AnswerService answers) {
        this.answers = answers;
    }

    @PostMapping
    AnswerResponse query(@RequestBody QueryRequest request, CurrentUser user) {
        AnswerCommand command = new AnswerCommand(request.question(),
                request.docTypes() == null ? null : new LinkedHashSet<>(request.docTypes()), request.maxSources(),
                Boolean.TRUE.equals(request.allowTools()), null);
        return AnswerResponse.from(answers.answer(user, command), null);
    }

    public record QueryRequest(String question, List<String> docTypes, Integer maxSources, Boolean allowTools) {
    }
}
