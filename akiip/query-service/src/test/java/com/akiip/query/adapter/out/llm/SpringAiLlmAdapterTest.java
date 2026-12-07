package com.akiip.query.adapter.out.llm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SpringAiLlmAdapterTest {

    @Test
    void thinkingBlockIsRemoved_answerIsKept() {
        String raw = "<think>\nThe user asks about Kafka. Let me recall...\n</think>\n\nApache Kafka is a distributed event log.";

        assertThat(SpringAiLlmAdapter.stripThinking(raw)).isEqualTo("Apache Kafka is a distributed event log.");
    }

    @Test
    void answerWithoutThinking_isUnchanged() {
        assertThat(SpringAiLlmAdapter.stripThinking("Kafka stores events in partitions."))
                .isEqualTo("Kafka stores events in partitions.");
    }
}
