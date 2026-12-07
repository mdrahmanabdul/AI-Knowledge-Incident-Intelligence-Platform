package com.akiip.ingestion.application.port.out;

import com.akiip.ingestion.application.port.ContentSource;

import java.io.InputStream;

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

    /**
     * Opens a stored object for reading. The caller must close the stream.
     *
     * @throws ObjectStorageException if the object doesn't exist or storage can't be reached
     */
    InputStream open(String key);

    /** Removes an object. Removing one that doesn't exist is not an error (safe to retry). */
    void delete(String key);

    /** A stable reference to the object, e.g. {@code s3://akiip-raw/tenants/.../raw/<sha256>}. */
    String uriFor(String key);
}
