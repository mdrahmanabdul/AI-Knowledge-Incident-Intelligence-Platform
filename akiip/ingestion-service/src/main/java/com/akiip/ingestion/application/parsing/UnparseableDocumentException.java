package com.akiip.ingestion.application.parsing;

/** The file can't be turned into text (corrupt, encrypted, scanned image without text...). */
public class UnparseableDocumentException extends RuntimeException {

    public UnparseableDocumentException(String message) {
        super(message);
    }

    public UnparseableDocumentException(String message, Throwable cause) {
        super(message, cause);
    }
}
