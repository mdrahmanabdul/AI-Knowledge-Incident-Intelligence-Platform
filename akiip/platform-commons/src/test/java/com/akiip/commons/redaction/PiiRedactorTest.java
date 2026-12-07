package com.akiip.commons.redaction;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * All values below are fake test data: 4111 1111 1111 1111 and 5555 5555 5555 4444 are the standard
 * test cards, 2345 6789 0124 a made-up number with a valid Aadhaar check digit,
 * AKIAIOSFODNN7EXAMPLE the example key from the AWS documentation.
 */
class PiiRedactorTest {

    private final PiiRedactor redactor = new PiiRedactor("test-key-at-least-16-chars");

    @Test
    void cards_areReplaced_keepingLast4_andInvalidChecksumsAreLeftAlone() {
        RedactionResult result = redactor.redact("Card 4111 1111 1111 1111 and 5555-5555-5555-4444 but not 4111 1111 1111 1112.");

        assertThat(result.text()).matches(
                "Card <CARD:[0-9a-f]{8}:1111> and <CARD:[0-9a-f]{8}:4444> but not 4111 1111 1111 1112\\.");
        assertThat(result.counts()).containsEntry(PiiType.CARD, 2);
    }

    @Test
    void aadhaar_isReplaced_onlyWithAValidCheckDigit() {
        RedactionResult result = redactor.redact("Aadhaar 2345 6789 0124, typo 2345 6789 0125.");

        assertThat(result.text()).matches("Aadhaar <AADHAAR:[0-9a-f]{8}>, typo 2345 6789 0125\\.");
    }

    @Test
    void panVpaEmailAndPhone_areReplaced() {
        RedactionResult result = redactor.redact(
                "PAN ABCPE1234F, UPI rahul.k@okaxis, mail rahul.k@example.com, call +91 98765 43210 or 9123456789.");

        assertThat(result.text()).matches("PAN <PAN:[0-9a-f]{8}>, UPI <VPA:[0-9a-f]{8}>, mail <EMAIL:[0-9a-f]{8}>, "
                + "call <PHONE:[0-9a-f]{8}> or <PHONE:[0-9a-f]{8}>\\.");
        assertThat(result.counts()).containsEntry(PiiType.PAN, 1).containsEntry(PiiType.VPA, 1)
                .containsEntry(PiiType.EMAIL, 1).containsEntry(PiiType.PHONE, 2);
    }

    @Test
    void secrets_areReplacedWithAFixedLabel() {
        String text = """
                Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NSJ9.c2lnbmF0dXJlX3Zh
                aws_access_key_id = AKIAIOSFODNN7EXAMPLE
                api_key=sk_live_51HxYzABCDEFghijk
                password: "hunter2hunter2"
                GITHUB_TOKEN ghp_abcdefghijklmnopqrstuvwxyz0123456789
                -----BEGIN RSA PRIVATE KEY-----
                MIIEowIBAAKCAQEAx
                -----END RSA PRIVATE KEY-----
                """;

        RedactionResult result = redactor.redact(text);

        assertThat(result.text()).contains(
                "Authorization: Bearer <SECRET:JWT>",
                "aws_access_key_id = <SECRET:AWS_ACCESS_KEY>",
                "api_key=<SECRET:API_KEY>",
                "password: \"<SECRET:API_KEY>\"",
                "GITHUB_TOKEN <SECRET:GITHUB_TOKEN>",
                "<SECRET:PRIVATE_KEY>");
        assertThat(result.text()).doesNotContain("eyJ", "AKIA", "sk_live", "hunter2", "ghp_", "MIIE");
    }

    @Test
    void sameValue_getsSamePlaceholder_evenWhenFormattedDifferently() {
        String a = redactor.redact("+91 98765 43210").text();
        String b = redactor.redact("9876543210").text();
        String c = redactor.redact("Rahul.K@OKAXIS").text();
        String d = redactor.redact("rahul.k@okaxis").text();

        assertThat(a).isEqualTo(b);
        assertThat(c).isEqualTo(d);
        assertThat(new PiiRedactor("another-key-at-least-16").redact("9876543210").text()).isNotEqualTo(b);
    }

    @Test
    void ordinaryOperationalText_isLeftAlone() {
        String text = """
                INC-2026-1187 at 2026-11-18 10:12 IST: ERR-1042 with HTTP 504, response code U30.
                Order 1764525000123 for INR 4,10,000. Consumer group ledger-writer@12 lag 50000.
                max.poll.records 500, see https://grafana.paygrid.internal/d/abc and ORA-00942.
                Trace 3f2a9c1e-5b6d-4e8f-9a0b-1c2d3e4f5a6b, alert UpiSwitchTimeoutHigh.
                """;

        RedactionResult result = redactor.redact(text);

        assertThat(result.text()).isEqualTo(text);
        assertThat(result.total()).isZero();
    }

    @Test
    void keyMustBeLongEnough() {
        assertThatThrownBy(() -> new PiiRedactor("short")).isInstanceOf(IllegalArgumentException.class);
    }
}
