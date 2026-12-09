package com.akiip.incidentintelligenceservice;

import com.akiip.commons.security.EnableAkiipSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Days 21-23: incident intelligence. Incidents come from Alertmanager (or by hand); for each one the service finds
 * similar past incidents, writes a cited briefing for the on-call engineer from runbooks, postmortems and recent
 * deploys, drafts the postmortem, and reports trends. Knowledge comes from query-service, text from llm-gateway-service.
 */
@SpringBootApplication
@EnableAkiipSecurity
@ConfigurationPropertiesScan
public class IncidentIntelligenceServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(IncidentIntelligenceServiceApplication.class, args);
    }
}
