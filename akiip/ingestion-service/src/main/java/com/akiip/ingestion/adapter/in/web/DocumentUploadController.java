package com.akiip.ingestion.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.ingestion.application.port.in.UploadDocumentCommand;
import com.akiip.ingestion.application.port.in.UploadDocumentUseCase;
import com.akiip.ingestion.application.port.in.UploadResult;
import com.akiip.ingestion.domain.DocType;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.net.URI;
import java.util.UUID;

/**
 * POST /api/v1/documents (multipart/form-data)
 * <ul>
 *   <li>{@code file}    - required, the document (max 50 MB, see application.properties)</li>
 *   <li>{@code docType} - optional, RUNBOOK / POSTMORTEM / API_SPEC ... (default OTHER)</li>
 *   <li>{@code title}   - optional, defaults to the file name without extension</li>
 *   <li>{@code allowedGroups} - optional (Day 17), comma-separated Keycloak groups that may read the document,
 *       e.g. {@code sre,payments-team}. Not given: everyone in the tenant (or, for a new version, unchanged).
 *       Only platform admins may restrict a document to groups they are not in themselves.</li>
 * </ul>
 * 202 Accepted + Location of the ingestion job for new content; 200 OK for a duplicate.
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentUploadController {

    private final UploadDocumentUseCase uploadDocument;

    public DocumentUploadController(UploadDocumentUseCase uploadDocument) {
        this.uploadDocument = uploadDocument;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UploadResponse> upload(CurrentUser user,
                                                 @RequestPart("file") MultipartFile file,
                                                 @RequestParam(value = "docType", defaultValue = "OTHER") DocType docType,
                                                 @RequestParam(value = "title", required = false) String title,
                                                 @RequestParam(value = "allowedGroups", required = false) String allowedGroups) {
        java.util.Set<String> groups = allowedGroups == null ? null : parseGroups(allowedGroups);
        if (groups != null && !groups.isEmpty() && !user.isMemberOf("platform-admins")
                && groups.stream().noneMatch(user::isMemberOf)) {
            throw new com.akiip.ingestion.application.UploadRejectedException(
                    com.akiip.ingestion.application.UploadRejectedException.Reason.INVALID_REQUEST,
                    "You can only restrict a document to groups you belong to " + user.groups()
                            + ", otherwise you could not read it yourself.");
        }
        UploadResult result = uploadDocument.upload(new UploadDocumentCommand(
                user.tenantId(),
                user.username(),
                file.getOriginalFilename(),
                file.getSize(),
                title,
                docType,
                file::getInputStream,     // Spring keeps the upload in a temp file; each call re-opens it
                groups));

        UploadResponse body = UploadResponse.from(result);
        if (result.duplicate()) {
            return ResponseEntity.ok(body);
        }
        return ResponseEntity.accepted().location(URI.create(body.jobUrl())).body(body);
    }

    static java.util.Set<String> parseGroups(String csv) {
        java.util.Set<String> groups = new java.util.LinkedHashSet<>();
        for (String part : csv.split(",")) {
            if (!part.isBlank()) {
                groups.add(part.strip());
            }
        }
        return groups;
    }

    /** JSON body of the upload response. */
    public record UploadResponse(
            UUID documentId,
            UUID documentVersionId,
            int versionNo,
            UUID ingestionJobId,
            String jobUrl,
            String contentHash,
            boolean duplicate) {

        static UploadResponse from(UploadResult result) {
            String jobUrl = result.ingestionJobId() == null
                    ? null
                    : IngestionJobController.PATH + "/" + result.ingestionJobId();
            return new UploadResponse(result.documentId(), result.documentVersionId(), result.versionNo(),
                    result.ingestionJobId(), jobUrl, result.contentHash(), result.duplicate());
        }
    }
}
