package com.akiip.commons.redaction;

/**
 * What the redactor finds, in priority order: when two findings overlap, the one listed first wins
 * (e.g. a JWT inside "token=eyJ..." is reported as JWT, a 12-digit run inside a card number as CARD).
 *
 * Secrets are replaced by a fixed label ({@code <SECRET:JWT>}): there is nothing useful to correlate.
 * Personal data gets a keyed hash ({@code <VPA:7f3a9c21>}) so the same value can be recognised across
 * documents without being readable.
 */
public enum PiiType {

    PRIVATE_KEY(true),
    JWT(true),
    AWS_ACCESS_KEY(true),
    GITHUB_TOKEN(true),
    BEARER_TOKEN(true),
    API_KEY(true),
    CARD(false),
    AADHAAR(false),
    PAN(false),
    EMAIL(false),
    VPA(false),
    PHONE(false);

    private final boolean secret;

    PiiType(boolean secret) {
        this.secret = secret;
    }

    /** Credentials (keys, tokens) rather than personal data. */
    public boolean isSecret() {
        return secret;
    }
}
