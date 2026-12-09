package com.akiip.mcp.tools;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/** Demo data is relative to "now", so a fresh incident always has fresh-looking deploys and metrics. */
final class DemoClock {

    private DemoClock() {
    }

    static String minutesAgo(long minutes) {
        return Instant.now().minus(minutes, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.MINUTES).toString();
    }
}
