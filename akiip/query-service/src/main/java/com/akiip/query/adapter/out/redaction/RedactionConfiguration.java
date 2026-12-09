package com.akiip.query.adapter.out.redaction;

import com.akiip.commons.redaction.PiiRedactor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Day 9 redactor, for questions. Uses the same HMAC key as ingestion-service, so the same UPI id
 * becomes the same placeholder in a question as in a document (akiip.redaction.hmac-key).
 */
@Configuration(proxyBeanMethods = false)
class RedactionConfiguration {

    @Bean
    PiiRedactor piiRedactor(@Value("${akiip.redaction.hmac-key}") String hmacKey) {
        return new PiiRedactor(hmacKey);
    }
}
