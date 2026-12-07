package com.akiip.ingestion.application.chunking;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ChunkMetadataExtractorTest {

    @Test
    void findsErrorCodesStatusesExceptionsAndAlerts() {
        String text = """
                When alertname=UpiSwitchTimeoutHigh fires, the switch returns response code U30
                and the gateway logs ERR-1042 with HTTP 504. The adapter throws
                java.net.SocketTimeoutException. See also ORA-00942 and [FIRING:2] KafkaConsumerLagHigh.
                Timestamps follow ISO-8601.
                """;

        Map<String, Object> metadata = ChunkMetadataExtractor.extract(text);

        assertThat(metadata.get("errorCodes")).isEqualTo(List.of("ERR-1042", "ORA-00942", "U30"));
        assertThat(metadata.get("httpStatuses")).isEqualTo(List.of("504"));
        assertThat(metadata.get("exceptions")).isEqualTo(List.of("SocketTimeoutException"));
        assertThat(metadata.get("alertNames")).isEqualTo(List.of("UpiSwitchTimeoutHigh", "KafkaConsumerLagHigh"));
    }

    @Test
    void prometheusRule_alertNameIsFound_butPlainProseIsNot() {
        assertThat(ChunkMetadataExtractor.extract("- alert: HighErrorRate\n  expr: rate(errors[5m]) > 0.05"))
                .containsEntry("alertNames", List.of("HighErrorRate"));
        assertThat(ChunkMetadataExtractor.extract("Alert: when the queue grows, page the on-call."))
                .doesNotContainKey("alertNames");
    }

    @Test
    void redactionPlaceholders_areCountedPerType() {
        String text = "VPA <VPA:7f3a9c21> paid with <CARD:5d1e9a07:1111>; refund to <VPA:0b8e44d2>, "
                + "token <SECRET:JWT>, note a literal <b>tag</b>.";

        assertThat(ChunkMetadataExtractor.extract(text))
                .containsEntry("piiRedacted", Map.of("VPA", 2, "CARD", 1, "JWT", 1));
    }

    @Test
    void plainText_hasNoMetadata() {
        assertThat(ChunkMetadataExtractor.extract("Restart the adapter and check the dashboard.")).isEmpty();
    }
}
