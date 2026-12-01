package com.akiip.ingestion.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.ingestion.application.port.in.GetIngestionJobUseCase;
import com.akiip.ingestion.application.port.in.IngestionJobView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** GET /api/v1/ingestion-jobs/{jobId}: poll the progress of an upload (QUEUED -> RUNNING -> SUCCEEDED / FAILED). */
@RestController
@RequestMapping(IngestionJobController.PATH)
public class IngestionJobController {

    static final String PATH = "/api/v1/ingestion-jobs";

    private final GetIngestionJobUseCase getIngestionJob;

    public IngestionJobController(GetIngestionJobUseCase getIngestionJob) {
        this.getIngestionJob = getIngestionJob;
    }

    @GetMapping("/{jobId}")
    public IngestionJobView get(CurrentUser user, @PathVariable("jobId") UUID jobId) {
        return getIngestionJob.getJob(user.tenantId(), jobId);
    }
}
