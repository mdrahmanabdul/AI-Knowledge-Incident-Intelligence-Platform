package com.akiip.ingestion.adapter.out.storage;

import com.akiip.ingestion.application.port.ContentSource;
import com.akiip.ingestion.application.port.out.ObjectStorageException;
import com.akiip.ingestion.application.port.out.ObjectStoragePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.IOException;
import java.io.InputStream;

/** {@link ObjectStoragePort} on top of the AWS S3 SDK. Works with RustFS locally and AWS S3 in the cloud. */
@Component
public class S3ObjectStorageAdapter implements ObjectStoragePort {

    private static final Logger log = LoggerFactory.getLogger(S3ObjectStorageAdapter.class);

    private final S3Client s3;
    private final ObjectStorageProperties properties;
    private volatile boolean bucketReady;

    public S3ObjectStorageAdapter(S3Client s3, ObjectStorageProperties properties) {
        this.s3 = s3;
        this.properties = properties;
    }

    @Override
    public void put(String key, ContentSource content, long sizeBytes, String contentType) {
        ensureBucketExists();
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(properties.bucket())
                .key(key)
                .contentType(contentType)
                .contentLength(sizeBytes)
                .build();
        try (InputStream in = content.openStream()) {
            // Streams the file; the SDK never loads all of it into memory.
            s3.putObject(request, RequestBody.fromInputStream(in, sizeBytes));
        } catch (IOException e) {
            throw new ObjectStorageException("Could not read the uploaded file", e);
        } catch (SdkException e) {
            throw new ObjectStorageException("Object storage write failed for key " + key, e);
        }
    }

    @Override
    public InputStream open(String key) {
        try {
            // A live HTTP stream from S3; closing it releases the connection.
            return s3.getObject(request -> request.bucket(properties.bucket()).key(key));
        } catch (SdkException e) {
            throw new ObjectStorageException("Object storage read failed for key " + key, e);
        }
    }

    @Override
    public void delete(String key) {
        try {
            s3.deleteObject(request -> request.bucket(properties.bucket()).key(key));   // S3 delete is idempotent
        } catch (SdkException e) {
            throw new ObjectStorageException("Object storage delete failed for key " + key, e);
        }
    }

    @Override
    public String uriFor(String key) {
        return "s3://" + properties.bucket() + "/" + key;
    }

    /**
     * Checks the bucket once per application start (not on every upload) and creates it if
     * allowed. Lazy on purpose: the service and its tests start even when storage is down.
     */
    private void ensureBucketExists() {
        if (bucketReady) {
            return;
        }
        synchronized (this) {
            if (bucketReady) {
                return;
            }
            String bucket = properties.bucket();
            try {
                s3.headBucket(b -> b.bucket(bucket));
            } catch (S3Exception e) {
                if (e.statusCode() != 404 || !properties.createBucket()) {
                    throw new ObjectStorageException("Bucket '" + bucket + "' is not accessible", e);
                }
                createBucket(bucket);
            } catch (SdkException e) {
                throw new ObjectStorageException("Object storage is not reachable at " + properties.endpoint(), e);
            }
            bucketReady = true;
        }
    }

    private void createBucket(String bucket) {
        try {
            s3.createBucket(b -> b.bucket(bucket));
            log.info("Created object storage bucket '{}'", bucket);
        } catch (BucketAlreadyOwnedByYouException alreadyThere) {
            // another instance created it a moment ago - fine
        } catch (SdkException e) {
            throw new ObjectStorageException("Could not create bucket '" + bucket + "'", e);
        }
    }
}
