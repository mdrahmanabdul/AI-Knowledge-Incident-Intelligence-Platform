package com.akiip.query.application.answer;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CitationParserTest {

    @Test
    void findsSingleAdjacentAndListedCitations_inOrderOfAppearance() {
        assertThat(CitationParser.cited("Restart the pods [2]. Check the pool [1][3]. Both apply [3, 4]."))
                .containsExactly(2, 1, 3, 4);
    }

    @Test
    void ignoresBracketsThatAreNotCitations() {
        assertThat(CitationParser.cited("Use array[i] and [see below] or [x].")).isEmpty();
    }

    @Test
    void removesCitationsOfSourcesThatDoNotExist() {
        assertThat(CitationParser.removeUnknown("A [1]. B [9]. C [2, 7].", 3)).isEqualTo("A [1]. B. C [2].");
    }
}
