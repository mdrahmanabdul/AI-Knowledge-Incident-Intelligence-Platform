package com.akiip.ingestion.domain;

/** Pipeline progress of one document version: RECEIVED -> PARSED -> CHUNKED -> INDEXED. */
public enum VersionStatus {
    RECEIVED,
    PARSED,
    CHUNKED,
    INDEXED,
    FAILED,
    /** The document was deleted (Day 9): workers skip it, the purge removes its chunks and files. */
    DELETED
}
