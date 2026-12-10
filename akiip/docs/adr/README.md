# Architecture decision records

Each record states one decision, why it was taken, and what it costs. Format: Status, Context, Decision,
Consequences, Alternatives considered. A changed decision gets a new record that supersedes the old one.

| # | Decision | Status |
|---|---|---|
| [0001](0001-modular-services-hexagonal.md) | Separate Spring Boot services in one Maven build, hexagonal inside | Accepted |
| [0002](0002-postgres-pgvector-hybrid-search.md) | PostgreSQL + pgvector for vectors and full-text search; fused with RRF, then reranked | Accepted |
| [0003](0003-event-driven-ingestion-outbox.md) | Ingestion as a Kafka pipeline fed by a transactional outbox | Accepted |
| [0004](0004-local-llm-behind-gateway.md) | A local model (Ollama, qwen3:4b) behind one LLM gateway | Accepted |
| [0005](0005-grounded-answers-abstain-cite-verify.md) | Answers must cite, may abstain, and are verified after generation | Accepted |
| [0006](0006-security-jwt-acl-redaction.md) | Keycloak JWT everywhere, document ACL enforced in SQL, PII redacted before storage | Accepted |
| [0007](0007-tools-mcp-risk-tiers-audit.md) | Tools through MCP, with risk tiers, four-eyes approval and a hash-chained audit log | Accepted |
| [0008](0008-hand-written-edge-gateway.md) | A small hand-written edge gateway instead of Spring Cloud Gateway | Accepted |
| [0009](0009-observability-self-alerting.md) | Micrometer + Prometheus; the platform's own alerts become its incidents | Accepted |
