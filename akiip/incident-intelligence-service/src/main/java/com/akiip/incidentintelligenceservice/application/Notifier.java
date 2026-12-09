package com.akiip.incidentintelligenceservice.application;

/** PORT: tells people about a briefing (Slack incoming webhook; a no-op when not configured). */
public interface Notifier {

    void briefingReady(String incidentTitle, String severity, String briefingMarkdown, String link);
}
