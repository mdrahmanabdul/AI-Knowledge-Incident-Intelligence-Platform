package com.akiip.incidentintelligenceservice.adapter.out.http;

import com.akiip.incidentintelligenceservice.application.IncidentProperties;
import com.akiip.incidentintelligenceservice.application.Notifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/**
 * Posts briefings to Slack through an incoming webhook (akiip.incidents.slack-webhook-url). Off when empty.
 * The message only links to the full briefing; it does not copy sources into Slack.
 */
@Component
class SlackNotifier implements Notifier {

    private static final Logger log = LoggerFactory.getLogger(SlackNotifier.class);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final JsonMapper json;
    private final IncidentProperties properties;

    SlackNotifier(JsonMapper json, IncidentProperties properties) {
        this.json = json;
        this.properties = properties;
    }

    @Override
    public void briefingReady(String incidentTitle, String severity, String briefingMarkdown, String link) {
        if (properties.slackWebhookUrl() == null || properties.slackWebhookUrl().isBlank()) {
            return;
        }
        String text = ":rotating_light: *Incident briefing* (" + severity + "): " + incidentTitle + "\n\n"
                + (briefingMarkdown.length() > 2500 ? briefingMarkdown.substring(0, 2500) + "…" : briefingMarkdown)
                + "\n\nFull briefing with sources: " + link;
        try {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(properties.slackWebhookUrl()))
                    .timeout(Duration.ofSeconds(10)).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("text", text)))).build(),
                    HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                log.warn("Slack answered {} to the briefing post", response.statusCode());
            }
        } catch (Exception e) {
            log.warn("Posting the briefing to Slack failed: {}", e.toString());
        }
    }
}
