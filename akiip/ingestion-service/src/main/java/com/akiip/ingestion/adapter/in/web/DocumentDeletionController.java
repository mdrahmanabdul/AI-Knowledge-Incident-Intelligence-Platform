package com.akiip.ingestion.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.ingestion.application.DeleteDocumentService;
import com.akiip.ingestion.application.DeleteDocumentService.Deletion;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * DELETE /api/v1/documents/{documentId} - platform admins only (Keycloak group platform-admins, e.g. carol).
 * 202 Accepted: the document is already invisible to search when this returns; its chunks, vectors and
 * files are removed in the background. Deleting again is harmless (alreadyDeleted = true).
 * Another tenant's or an unknown id: 404.
 */
@RestController
@RequestMapping("/api/v1/documents")
public class DocumentDeletionController {

    private final DeleteDocumentService deleteDocument;

    public DocumentDeletionController(DeleteDocumentService deleteDocument) {
        this.deleteDocument = deleteDocument;
    }

    @DeleteMapping("/{documentId}")
    @PreAuthorize("hasAuthority('GROUP_platform-admins')")
    public ResponseEntity<DeleteResponse> delete(CurrentUser user, @PathVariable("documentId") UUID documentId) {
        Deletion deletion = deleteDocument.delete(user.tenantId(), documentId, user.username());
        return ResponseEntity.accepted().body(new DeleteResponse(deletion.documentId(), "DELETED",
                deletion.hiddenChunks(), deletion.cancelledJobs(), deletion.alreadyDeleted(),
                deletion.alreadyDeleted() ? "already deleted" : "chunks, vectors and files are being removed"));
    }

    /** JSON body of the delete response. */
    public record DeleteResponse(UUID documentId, String status, int hiddenChunks, int cancelledJobs,
                                 boolean alreadyDeleted, String purge) {
    }
}
