package com.akiip.ingestion.application.port.out;

/**
 * PORT (Day 27, contextual retrieval): one sentence that situates a chunk within its document, written by an LLM.
 * "Restart one pod at a time." becomes findable for "how to recover UPI switch timeouts" once it is prefixed with
 * "Mitigation step of the UPI Switch Timeout Runbook for upi-switch-adapter (ERR-1042, U30)."
 */
public interface ContextGeneratorPort {

    /** @throws RuntimeException when the model is unreachable or fails (the caller then embeds without context) */
    String situate(String documentTitle, String documentText, String chunkText);
}
