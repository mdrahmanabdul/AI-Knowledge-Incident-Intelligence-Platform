package com.akiip.toolexecutionservice;

import com.akiip.commons.security.EnableAkiipSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Days 25-26: the only way AKIIP acts on other systems. Tools come from MCP servers; every call is checked
 * (enabled, caller's groups, argument schema), tiered by risk (read-only runs at once; changes need the requester's
 * confirmation; risky changes also need another person's approval) and written to a hash-chained audit log.
 */
@SpringBootApplication
@EnableAkiipSecurity
@ConfigurationPropertiesScan
@EnableScheduling   // expiry of unanswered confirmations and approvals
public class ToolExecutionServiceApplication {
    public static void main(String[] args) {
        SpringApplication.run(ToolExecutionServiceApplication.class, args);
    }
}
