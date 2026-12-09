package com.akiip.query.application.answer;

import java.util.UUID;

final class SourcesForTests {

    private SourcesForTests() {
    }

    static NumberedSource source(int n, String title, String text) {
        return new NumberedSource(n, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), title, "RUNBOOK",
                title + " > Section", 1, null, null, text, text, 0.9, ContextAssembler.estimateTokens(text));
    }
}
