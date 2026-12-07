package com.akiip.ingestion.adapter.out.redaction;

import com.akiip.commons.redaction.PiiRedactor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The PII/secret redactor (from platform-commons) used by the parse worker.
 * The HMAC key decides the placeholder hashes: keep the same key or placeholders of old and new
 * documents stop matching. In production it comes from a secret store (env var AKIIP_REDACTION_HMAC_KEY).
 */
@Configuration(proxyBeanMethods = false)
public class RedactionConfiguration {

    @Bean
    PiiRedactor piiRedactor(@Value("${akiip.redaction.hmac-key}") String hmacKey) {
        return new PiiRedactor(hmacKey);
    }
}
