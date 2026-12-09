package com.akiip.llmgatewayservice.application;

import java.time.Instant;
import java.util.UUID;

/** PORT: the usage log (llm_usage table): one row per request, also the basis of quotas and the cost dashboard. */
public interface UsagePort {

    record Usage(UUID tenantId, String userSubject, String purpose, String model, int promptTokens,
                 int completionTokens, boolean cached, String status, String error, long latencyMs) {
    }

    record Totals(long tenantTokens, long userTokens) {
    }

    void record(Usage usage);

    /** Tokens used since {@code since} (cache hits excluded): by the whole tenant, and by this user. */
    Totals tokensSince(UUID tenantId, String userSubject, Instant since);
}
