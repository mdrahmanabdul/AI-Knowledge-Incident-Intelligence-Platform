package com.akiip.commons.llm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ThinkFilterTest {

    private static String run(List<String> pieces) {
        ThinkFilter filter = new ThinkFilter();
        StringBuilder out = new StringBuilder();
        pieces.forEach(p -> out.append(filter.accept(p)));
        return out.append(filter.finish()).toString();
    }

    @Test
    void emptyThinkBlockOfQwen3_isRemoved_evenWhenTagsAreSplit() {
        assertThat(run(List.of("<thi", "nk>\n\n</th", "ink>\n\n", "Restart the ", "adapter [1]."))).isEqualTo("Restart the adapter [1].");
    }

    @Test
    void reasoningInsideTheBlock_isNeverShown() {
        assertThat(run(List.of("<think>The user wants", " to know...</think>", "Answer."))).isEqualTo("Answer.");
    }

    @Test
    void textThatOnlyLooksLikeATagStart_isKept() {
        assertThat(run(List.of("Use a < b and ", "<this> is fine"))).isEqualTo("Use a < b and <this> is fine");
    }

    @Test
    void wholeAnswer_thinkBlockStripped() {
        assertThat(ThinkFilter.stripThinking("<think>\nreasoning\n</think>\n\nKafka is a log.")).isEqualTo("Kafka is a log.");
    }

    @Test
    void unfinishedThinkBlockAtTheEnd_isDropped() {
        assertThat(run(List.of("Answer. <think>half"))).isEqualTo("Answer. ");
    }
}
