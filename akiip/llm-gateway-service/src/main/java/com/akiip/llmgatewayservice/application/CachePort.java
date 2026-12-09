package com.akiip.llmgatewayservice.application;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/** PORT: the response cache (llm_cache table). Keys include the tenant, so answers never cross tenants. */
public interface CachePort {

    Optional<ModelClient.ModelResponse> find(String key);

    void put(String key, UUID tenantId, ModelClient.ModelResponse response, Duration ttl);

    int removeExpired();
}
