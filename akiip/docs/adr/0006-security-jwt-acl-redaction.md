# 0006. Keycloak JWT everywhere, document ACL enforced in SQL, PII redacted before storage

Status: Accepted (Days 4, 9, 17)

## Context
A payments company's runbooks and incident notes include card numbers, VPAs, phone numbers and secrets pasted into
chat threads; some documents (security runbooks) are for some teams only.

## Decision
- Every service is an OAuth2 resource server: Keycloak JWT with signature, issuer, expiry and audience `akiip-api`
  checks. Groups and `tenant_id` come from token claims; `@EnableAkiipSecurity` applies the same rules everywhere.
  Errors are RFC 9457 problem+json. Service-to-service calls relay the user's token; the incident bot uses client
  credentials with its own groups.
- `document.allowed_groups` (empty = everyone in the tenant). The filter is inside the search SQL and inside every
  chunk/preview query, so a citation never reveals a document the caller can't read.
- PII and secrets are redacted (format checks: Luhn for cards, Verhoeff for Aadhaar, PAN, VPA, phone, email, JWTs, API
  keys, private keys) before text is chunked or embedded, before prompts reach the model, and in answers. Redaction
  tokens are keyed HMACs, so the same value maps to the same token without being reversible.

## Consequences
- A leaked vector or chunk contains no raw card or Aadhaar numbers.
- Group changes take effect on the next token (minutes), not instantly.
- Redaction can hide a harmless 16-digit identifier that passes Luhn; the original file is kept in object storage
  for authorised readers.

## Alternatives considered
- ACL filtering after retrieval: simpler, but top-k could be filled with forbidden chunks (empty answers) and timing
  could leak existence.
