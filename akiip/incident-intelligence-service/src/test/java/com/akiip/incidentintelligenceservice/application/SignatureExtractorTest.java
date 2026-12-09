package com.akiip.incidentintelligenceservice.application;

import com.akiip.incidentintelligenceservice.domain.Severity;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SignatureExtractorTest {

    @Test
    void findsErrorCodesLabelledCodesAndExceptions() {
        assertThat(SignatureExtractor.extract("Gateway logs ERR-1042, issuer response code U30",
                "java.net.SocketTimeoutException after 30s; DB-5003 seen; UTF-8 everywhere"))
                .containsExactlyInAnyOrder("ERR-1042", "DB-5003", "U30", "SocketTimeoutException");
    }

    @Test
    void severityFromAlertLabels() {
        assertThat(Severity.fromAlertLabel("critical")).isEqualTo(Severity.SEV1);
        assertThat(Severity.fromAlertLabel("page")).isEqualTo(Severity.SEV2);
        assertThat(Severity.fromAlertLabel("ticket")).isEqualTo(Severity.SEV3);
        assertThat(Severity.fromAlertLabel(null)).isEqualTo(Severity.SEV3);
        assertThat(Severity.parse("sev-1")).isEqualTo(Severity.SEV1);
    }

    @Test
    void briefingCitationsOfUnknownSourcesAreRemoved() {
        assertThat(BriefingService.removeUnknownCitations("Restart pods [1]. Bump pool [7].", 3))
                .isEqualTo("Restart pods [1]. Bump pool .");
    }
}
