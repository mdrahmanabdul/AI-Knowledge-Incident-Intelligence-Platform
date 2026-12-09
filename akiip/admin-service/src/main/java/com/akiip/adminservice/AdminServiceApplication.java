package com.akiip.adminservice;

import com.akiip.commons.security.EnableAkiipSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Day 26: the platform admins' view. Read-only reports over the shared database (LLM usage and cost, answer quality,
 * knowledge gaps, feedback) and the one thing admins change here: versioned prompt templates.
 * Tools and the audit log are managed in tool-execution-service.
 */
@SpringBootApplication
@EnableAkiipSecurity
@ConfigurationPropertiesScan
public class AdminServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(AdminServiceApplication.class, args);
    }
}
