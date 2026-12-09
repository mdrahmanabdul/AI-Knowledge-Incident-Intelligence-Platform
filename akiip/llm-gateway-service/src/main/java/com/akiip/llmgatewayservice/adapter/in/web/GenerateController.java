package com.akiip.llmgatewayservice.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.llmgatewayservice.application.GatewayService;
import com.akiip.llmgatewayservice.application.GenerateRequest;
import com.akiip.llmgatewayservice.application.GenerateResult;
import com.akiip.llmgatewayservice.application.ModelUnavailableException;
import com.akiip.llmgatewayservice.application.QuotaExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * Internal API of the LLM gateway (Day 20). Called by query-service and incident-intelligence-service with the
 * user's token, so quotas and the usage log are per tenant and per user. The edge gateway (Day 27) does not
 * route /internal/** from outside.
 * <pre>
 * POST /internal/v1/generate   Accept: application/json  -> GenerateResult
 * POST /internal/v1/generate   Accept: text/event-stream -> token..., done (GenerateResult) | error
 * GET  /internal/v1/usage/me                             -> today's tokens and limits
 * </pre>
 */
@RestController
@RequestMapping("/internal/v1")
class GenerateController {

    private static final Logger log = LoggerFactory.getLogger(GenerateController.class);

    private final GatewayService gateway;
    private final ExecutorService executor;

    GenerateController(GatewayService gateway, @Qualifier("streamingExecutor") ExecutorService executor) {
        this.gateway = gateway;
        this.executor = executor;
    }

    @PostMapping(path = "/generate", produces = MediaType.APPLICATION_JSON_VALUE)
    GenerateResult generate(@RequestBody GenerateRequest request, CurrentUser user) {
        return gateway.generate(user, request);
    }

    @PostMapping(path = "/generate", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(@RequestBody GenerateRequest request, CurrentUser user) {
        SseEmitter emitter = new SseEmitter(180_000L);
        executor.execute(() -> {
            try {
                GenerateResult result = gateway.stream(user, request, token -> send(emitter, "token", Map.of("text", token)));
                send(emitter, "done", result);
            } catch (QuotaExceededException e) {
                send(emitter, "error", Map.of("status", 429, "type", "quota-exceeded", "detail", e.getMessage()));
            } catch (ModelUnavailableException e) {
                send(emitter, "error", Map.of("status", 503, "type", "model-unavailable", "detail", e.getMessage()));
            } catch (IllegalArgumentException e) {
                send(emitter, "error", Map.of("status", 400, "type", "invalid-request", "detail", e.getMessage()));
            } catch (RuntimeException e) {
                log.error("Streaming generation failed", e);
                send(emitter, "error", Map.of("status", 500, "type", "internal-error", "detail", "Generation failed"));
            } finally {
                emitter.complete();
            }
        });
        return emitter;
    }

    @GetMapping("/usage/me")
    Map<String, Object> usage(CurrentUser user) {
        return gateway.usageToday(user);
    }

    private static void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data));
        } catch (IOException | IllegalStateException e) {
            log.debug("Client stopped listening: {}", e.toString());
        }
    }
}
