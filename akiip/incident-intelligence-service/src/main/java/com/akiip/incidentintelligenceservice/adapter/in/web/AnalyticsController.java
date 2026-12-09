package com.akiip.incidentintelligenceservice.adapter.in.web;

import com.akiip.commons.security.CurrentUser;
import com.akiip.incidentintelligenceservice.application.IncidentStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * GET /api/v1/analytics/incidents/trends?days=180 (Day 23): incidents per month, per service, per severity and per
 * root-cause category, mean and median time to resolve, the noisiest alerts. Feeds the web app's trends page.
 */
@RestController
@RequestMapping("/api/v1/analytics/incidents")
class AnalyticsController {

    private final IncidentStore store;
    private final Clock clock;

    AnalyticsController(IncidentStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    @GetMapping("/trends")
    Map<String, Object> trends(CurrentUser user, @RequestParam(defaultValue = "180") int days) {
        Instant since = Instant.now(clock).minus(Duration.ofDays(Math.max(1, Math.min(days, 3650))));
        return store.trends(user.tenantId(), since);
    }
}
