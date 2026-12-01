package com.akiip.ingestion.adapter.out.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code akiip.storage.*} in application.properties.
 *
 * @param endpoint     S3 API URL. Locally RustFS on http://localhost:9010. Leave empty for real AWS S3.
 * @param region       any value works for RustFS; must be the bucket's region on AWS
 * @param accessKey    S3 access key (RustFS: RUSTFS_ACCESS_KEY in docker-compose.yml)
 * @param secretKey    S3 secret key
 * @param bucket       bucket for raw uploads
 * @param createBucket create the bucket on first use if it's missing (handy locally; off in production)
 */
@ConfigurationProperties(prefix = "akiip.storage")
public record ObjectStorageProperties(
        String endpoint,
        @DefaultValue("us-east-1") String region,
        String accessKey,
        String secretKey,
        @DefaultValue("akiip-raw") String bucket,
        @DefaultValue("true") boolean createBucket) {
}
