package com.akiip.query.adapter.in.web;

import com.akiip.commons.web.ResourceNotFoundException;
import com.akiip.query.application.answer.AnswerListener;
import com.akiip.query.application.answer.NumberedSource;
import com.akiip.query.application.port.out.LlmUnavailableException;
import com.akiip.query.application.search.InvalidSearchRequestException;
import com.akiip.query.application.search.SearchUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Forwards answer progress to the browser as Server-Sent Events (Day 16):
 * <pre>
 * event: status   data: {"stage":"retrieving"}
 * event: sources  data: [{"n":1,"title":"UPI Switch Timeout Runbook",...}]
 * event: action   data: {"tool":"prometheus.query","status":"SUCCEEDED",...}     (Day 25, allowTools)
 * event: token    data: {"text":"Restart the "}
 * event: done     data: {the same JSON as the non-streaming answer, with messageId}
 * event: error    data: {"status":503,"type":"llm-unavailable","title":...,"detail":...}
 * </pre>
 * If the browser goes away, sending fails; the answer is still completed and saved, only nothing more is sent.
 */
class SseAnswerListener implements AnswerListener {

    private static final Logger log = LoggerFactory.getLogger(SseAnswerListener.class);

    private final SseEmitter emitter;
    private volatile boolean clientGone;

    SseAnswerListener(SseEmitter emitter) {
        this.emitter = emitter;
    }

    @Override
    public boolean streaming() {
        return true;
    }

    @Override
    public void stage(String stage) {
        send("status", Map.of("stage", stage));
    }

    @Override
    public void sources(List<NumberedSource> sources) {
        send("sources", sources.stream().map(AnswerResponse.SourceView::of).toList());
    }

    @Override
    public void action(com.akiip.query.application.answer.ActionView action) {
        send("action", action);
    }

    @Override
    public void token(String text) {
        send("token", Map.of("text", text));
    }

    void error(RuntimeException e) {
        int status;
        String type;
        String title;
        String detail = e.getMessage();
        if (e instanceof ResourceNotFoundException) {
            status = 404; type = "not-found"; title = "Not found";
        } else if (e instanceof InvalidSearchRequestException) {
            status = 400; type = "invalid-request"; title = "Invalid request";
        } else if (e instanceof com.akiip.query.application.port.out.LlmQuotaExceededException) {
            status = 429; type = "quota-exceeded"; title = "LLM quota exceeded";
        } else if (e instanceof LlmUnavailableException) {
            status = 503; type = "llm-unavailable"; title = "Language model unavailable";
        } else if (e instanceof SearchUnavailableException) {
            status = 503; type = "search-unavailable"; title = "Search unavailable";
        } else if (e instanceof DataAccessException) {
            status = 503; type = "database-unavailable"; title = "Database unavailable";
            detail = "The knowledge base is not reachable right now. Please try again in a moment.";
        } else {
            log.error("Streaming answer failed", e);
            status = 500; type = "internal-error"; title = "Internal error";
            detail = "Something went wrong while answering. Please try again.";
        }
        send("error", Map.of("status", status, "type", type, "title", title, "detail", detail == null ? title : detail));
    }

    void send(String event, Object data) {
        if (clientGone) {
            return;
        }
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
        } catch (IOException | IllegalStateException e) {
            clientGone = true;
            log.info("Client stopped listening to the answer stream: {}", e.toString());
        }
    }
}
