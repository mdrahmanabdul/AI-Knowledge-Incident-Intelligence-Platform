package com.akiip.ingestion.application.port.in;

/** "Accept this file for ingestion." Implemented by {@code UploadDocumentService}. */
public interface UploadDocumentUseCase {

    UploadResult upload(UploadDocumentCommand command);
}
