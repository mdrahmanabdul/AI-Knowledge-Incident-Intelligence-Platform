package com.akiip.llmgatewayservice.application;

/**
 * What the gateway answered.
 *
 * @param route        the purpose whose route was used (DEFAULT if the purpose has none)
 * @param cached       true = served from the response cache, no model call (and no tokens counted against quotas)
 * @param fallbackUsed true = the route's main model failed and its fallback model answered
 */
public record GenerateResult(String text, String model, Integer promptTokens, Integer completionTokens,
                             boolean cached, String route, boolean fallbackUsed, long latencyMs) {
}
