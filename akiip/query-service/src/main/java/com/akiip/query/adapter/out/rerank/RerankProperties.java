package com.akiip.query.adapter.out.rerank;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * akiip.rerank.* in application.properties (explained there).
 *
 * @param enabled        false = never call the reranker
 * @param baseUrl        Text Embeddings Inference server (docker compose profile "rerank")
 * @param timeout        give up waiting for scores after this long
 * @param connectTimeout give up connecting after this long
 * @param maxChars       characters of each chunk sent to the reranker
 * @param cooldown       after a failure, skip the reranker for this long
 */
@ConfigurationProperties(prefix = "akiip.rerank")
public record RerankProperties(@DefaultValue("true") boolean enabled,
                               @DefaultValue("http://localhost:8089") String baseUrl,
                               @DefaultValue("8s") Duration timeout,
                               @DefaultValue("1s") Duration connectTimeout,
                               @DefaultValue("2000") int maxChars,
                               @DefaultValue("30s") Duration cooldown) {
}
