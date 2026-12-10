# 0001. Separate Spring Boot services in one Maven build, hexagonal inside

Status: Accepted (Day 1)

## Context
AKIIP has parts with very different load and failure profiles: ingestion (CPU-heavy parsing and embedding, bursty),
query (latency-sensitive, many concurrent streams), the LLM gateway (one scarce resource: the model), incident
intelligence (webhook-driven), tool execution (security-critical). One team builds all of them.

## Decision
- One Maven multi-module build; each runtime concern is its own Spring Boot service with its own port:
  gateway 8080, query 8081, ingestion 8082, llm-gateway 8083, incident-intelligence 8084, tool-execution 8085,
  admin 8086, ops-mcp-server 8087. Shared code (security, PII redaction, think-tag filter) lives in `platform-commons`.
- Inside a service: ports and adapters. `application` holds use cases and port interfaces with no Spring Web or JDBC
  types; `adapter/in` (REST, Kafka listeners) and `adapter/out` (JDBC, HTTP, Spring AI) implement them.
- One PostgreSQL database, one schema, migrated only by ingestion-service (Flyway V1..V11). Each table has one owning
  service that writes it; others read through APIs, except admin-service, which reads for reports.

## Consequences
- Services scale and fail independently (a stuck ingestion doesn't slow answers); the LLM is reachable only through
  the gateway, so quotas and caching are in one place.
- Unit tests of use cases use fakes of the ports (`AnswerServiceTest`, `GatewayServiceTest`) and need no Spring.
- A shared database is a coupling: schema changes need care across services. Acceptable at this size; splitting
  schemas per service is the next step if teams split.

## Alternatives considered
- One modular monolith: simpler to run, but a CPU-bound embedding batch would compete with answer latency.
- A database per service from day one: more isolation, but cross-service reports (admin) would need an event-fed
  warehouse, which is too much for one month.
