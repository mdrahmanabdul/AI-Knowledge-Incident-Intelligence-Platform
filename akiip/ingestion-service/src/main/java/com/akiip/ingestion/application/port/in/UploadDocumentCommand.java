package com.akiip.ingestion.application.port.in;

import com.akiip.ingestion.application.port.ContentSource;
import com.akiip.ingestion.domain.DocType;

import java.util.UUID;

/**
 * Everything the upload use case needs. Built by the controller from the HTTP request
 * and the caller's JWT (tenant + username), so the service never touches HTTP or security classes.
 *
 * @param title         optional; defaults to the file name without its extension
 * @param allowedGroups Day 17: groups that may read the document; null = keep the document's current setting
 *                      (a new document is then readable by the whole tenant), empty = the whole tenant
 */
public record UploadDocumentCommand(
        UUID tenantId,
        String uploadedBy,
        String originalFilename,
        long sizeBytes,
        String title,
        DocType docType,
        ContentSource content,
        java.util.Set<String> allowedGroups) {

    public UploadDocumentCommand(UUID tenantId, String uploadedBy, String originalFilename, long sizeBytes,
                                 String title, DocType docType, ContentSource content) {
        this(tenantId, uploadedBy, originalFilename, sizeBytes, title, docType, content, null);
    }
}
