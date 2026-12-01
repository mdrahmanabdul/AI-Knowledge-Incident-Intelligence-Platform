package com.akiip.ingestion.application.port.out;

import com.akiip.ingestion.application.port.ContentSource;

/**
 * Where raw files are kept. Implemented by an S3 adapter (RustFS locally, AWS S3 in the cloud).
 * The application only knows "keys", never buckets, endpoints or credentials.
 */
public interface ObjectStoragePort {

    /**
     * Stores the bytes under {@code key}. Writing the same key again simply overwrites it,
     * which is safe because our keys are content hashes (same key = same bytes).
     *
     * @throws ObjectStorageException if the storage can't be reached or refuses the write
     */
    void put(String key, ContentSource content, long sizeBytes, String contentType);

    /** A stable reference to the object, e.g. {@code s3://akiip-raw/tenants/.../raw/<sha256>}. */
    String uriFor(String key);
}
