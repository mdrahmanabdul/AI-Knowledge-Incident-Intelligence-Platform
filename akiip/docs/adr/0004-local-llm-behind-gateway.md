# 0004. A local model (Ollama, qwen3:4b) behind one LLM gateway

Status: Accepted (Days 2, 20)

## Context
Runbooks, postmortems and incident data are internal; sending them to an external API needs approvals that a
prototype doesn't have. The laptop has no GPU. Several services need the model for different jobs: answers, question
rewriting, briefings, postmortems, contextual retrieval.

## Decision
- Use Ollama locally with `qwen3:4b` for chat and `nomic-embed-text` for embeddings; reasoning traces (`<think>`)
  are stripped by `ThinkFilter` in streaming and non-streaming paths.
- Every chat call goes through `llm-gateway-service` (`/internal/v1/generate`, JSON or SSE). Per purpose it sets
  model, temperature, max tokens and a fallback model; it enforces per-user and per-tenant daily token quotas,
  caches the routes marked cacheable (question rewrites, chunk context) in PostgreSQL, redacts PII in prompts, and logs usage to `llm_usage`.
- Callers relay the user's JWT, so usage and quotas are per real user, not per service.

## Consequences
- No data leaves the machine; a hosted model can be added as another route without touching callers.
- A 4B model on CPU is slow (10-60 s per answer) and weaker at long reasoning; prompts are short and strict,
  answers stream, and evaluation (Day 18) measures whether a change helps.
- The gateway is a single point of failure for generation; search still works without it.

## Alternatives considered
- Calling Spring AI directly from each service: quotas, caching and cost tracking would be duplicated.
- A hosted model (OpenAI, Anthropic, Bedrock): better quality, but data residency approval and per-token cost.
