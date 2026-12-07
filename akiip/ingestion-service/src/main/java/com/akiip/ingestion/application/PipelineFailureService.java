package com.akiip.ingestion.application;

import com.akiip.ingestion.adapter.out.persistence.DocumentVersionEntity;
import com.akiip.ingestion.adapter.out.persistence.DocumentVersionRepository;
import com.akiip.ingestion.adapter.out.persistence.IngestionJobRepository;
import com.akiip.ingestion.application.events.EventPayloads;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Called once a pipeline message (parse, chunk, later embed) has used up its retries, just before
 * it goes to the dead-letter queue: marks the version FAILED and the job FAILED with a short error
 * sample, so GET /api/v1/ingestion-jobs/{id} tells the user what went wrong and at which stage.
 */
@Service
public class PipelineFailureService {

    private static final Logger log = LoggerFactory.getLogger(PipelineFailureService.class);

    private final DocumentVersionRepository versions;
    private final IngestionJobRepository jobs;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    public PipelineFailureService(DocumentVersionRepository versions, IngestionJobRepository jobs,
                                  TransactionTemplate transaction, JsonMapper json) {
        this.versions = versions;
        this.jobs = jobs;
        this.transaction = transaction;
        this.json = json;
    }

    /**
     * @param stage   PARSE, CHUNK, ...
     * @param payload the message that failed (every pipeline event carries documentVersionId + ingestionJobId)
     */
    public void recordFailure(String stage, String payload, Throwable error, int retries) {
        UUID versionId;
        UUID jobId;
        try {
            Map<String, Object> event = EventPayloads.read(json, payload);
            versionId = EventPayloads.uuid(event, "documentVersionId");
            jobId = EventPayloads.uuid(event, "ingestionJobId");
        } catch (RuntimeException unreadable) {
            log.error("Unreadable {} message moved to the dead-letter queue: {}", stage, unreadable.getMessage());
            return;   // nothing in the database to update
        }

        Throwable cause = NestedExceptionUtils.getMostSpecificCause(error);
        Map<String, Object> sample = new LinkedHashMap<>();
        sample.put("stage", stage);
        sample.put("error", cause.getClass().getSimpleName());
        sample.put("message", String.valueOf(cause.getMessage()));
        sample.put("retries", retries);
        sample.put("failedAt", Instant.now().toString());
        String errorJson = json.writeValueAsString(sample);

        transaction.executeWithoutResult(status -> {
            versions.findById(versionId).ifPresent(DocumentVersionEntity::markFailed);
            jobs.findById(jobId).ifPresent(job -> job.fail(errorJson));
        });
        log.error("{} of version {} failed after {} retries: {}", stage, versionId, retries, cause.getMessage());
    }
}
