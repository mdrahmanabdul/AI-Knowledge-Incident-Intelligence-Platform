package com.akiip.incidentintelligenceservice.application;

import java.util.List;
import java.util.UUID;

/**
 * PORT: the other AKIIP services, called with a bearer token (the user's, or the incident bot's for alerts).
 */
public interface KnowledgeClient {

    /** One search result (query-service POST /api/v1/search). */
    record Hit(UUID chunkId, UUID documentId, String title, String docType, String section, String content,
               Double score) {
    }

    /** Hybrid search; {@code content} of a hit is the 300-character snippet of the search API. */
    List<Hit> search(String token, String query, List<String> docTypes, int limit);

    /**
     * The text around a chunk, for the LLM: its PARENT section if it has one (small-to-big, like Day 13), else the
     * chunk itself (query-service GET /api/v1/chunks/{id}, permission-checked).
     */
    String chunkContext(String token, UUID chunkId);

    record Generated(String text, String model) {
    }

    /** llm-gateway-service POST /internal/v1/generate. */
    Generated generate(String token, String purpose, String system, String user, double temperature, int maxTokens);

    /** A recent change to a service (deploy, config change, rollback). */
    record Change(String service, String version, String kind, String author, String at, String description) {
    }

    /**
     * Day 25: deploys and config changes of the service in the last hours, through the tool execution service
     * (tool cicd.deploy_history). Empty list when the tool service is not configured.
     */
    List<Change> recentChanges(String token, String service, int hours);

    /** Day 23: uploads a Markdown document to ingestion-service; returns the document id. */
    UUID publishDocument(String token, String filename, String title, String docType, String markdown);
}
