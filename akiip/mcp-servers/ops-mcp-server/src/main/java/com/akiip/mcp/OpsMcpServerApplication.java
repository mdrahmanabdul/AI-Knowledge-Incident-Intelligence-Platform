package com.akiip.mcp;

import com.akiip.commons.security.EnableAkiipSecurity;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Day 24: an MCP (Model Context Protocol) server with operations tools. tool-execution-service is its client; it
 * calls tools with the user's token, so the server knows who acts. Read-only tools: Prometheus queries, deploy
 * history, pod status. Write tools: restart a deployment, create a ticket (simulated unless wired to a real system).
 */
@SpringBootApplication
@EnableAkiipSecurity
public class OpsMcpServerApplication {
    public static void main(String[] args) {
        SpringApplication.run(OpsMcpServerApplication.class, args);
    }
}
