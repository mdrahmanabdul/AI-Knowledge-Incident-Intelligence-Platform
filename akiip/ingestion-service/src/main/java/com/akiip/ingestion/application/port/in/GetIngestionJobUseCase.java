package com.akiip.ingestion.application.port.in;

import java.util.UUID;

/** "How is my upload doing?" - read side of the ingestion pipeline. */
public interface GetIngestionJobUseCase {

    /**
     * @throws com.akiip.commons.web.ResourceNotFoundException if the job doesn't exist
     *         or belongs to another tenant (we don't reveal which)
     */
    IngestionJobView getJob(UUID tenantId, UUID jobId);
}
