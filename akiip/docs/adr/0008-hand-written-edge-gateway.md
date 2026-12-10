# 0008. A small hand-written edge gateway instead of Spring Cloud Gateway

Status: Accepted (Day 27)

## Context
The browser needs one origin for all APIs, the web app and the SSE answer stream. Spring Cloud Gateway is the usual
choice, but no release compatible with Spring Boot 4.2 was available in the build's Maven repository.

## Decision
`gateway-service`: Spring MVC on virtual threads with a streaming reverse proxy on the JDK HttpClient (HTTP/1.1).
It checks the JWT at the edge, applies per-user token-bucket rate limits (a lower one for LLM-backed endpoints),
adds `X-Request-Id` and `X-Forwarded-*`, routes by longest path prefix, never routes `/internal/**`, streams bodies
both ways (50 MB uploads, SSE flushed per event), and serves the built web app with client-side routing.

## Consequences
- About 150 lines that the team fully understands; no reactive stack.
- Rate limits are in memory, so they are per gateway instance; with several instances they move to Redis.
- Missing features (circuit breakers, retries, route predicates) would have to be added by hand; when Spring Cloud
  Gateway supports Boot 4.2, switching is a contained change.

## Alternatives considered
- Spring Cloud Gateway (blocked by version), nginx/Envoy (JWT validation and per-user limits need extra modules).
