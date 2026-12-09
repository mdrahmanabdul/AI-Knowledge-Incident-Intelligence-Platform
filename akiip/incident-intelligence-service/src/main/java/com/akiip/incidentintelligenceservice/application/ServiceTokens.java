package com.akiip.incidentintelligenceservice.application;

/**
 * PORT: an access token of the incident bot (Keycloak client credentials, client akiip-incident-bot), for work
 * that no user started: alerts arriving by webhook, automatic briefings (Day 22).
 */
public interface ServiceTokens {

    /** @throws IllegalStateException if the bot is not configured or Keycloak refuses */
    String token();
}
