# 0005. Answers must cite, may abstain, and are verified after generation

Status: Accepted (Days 13-14, 19)

## Context
An on-call engineer acts on the answer. A fluent but invented step ("run `kubectl delete ns payments`") is worse than
no answer. The model is small and will sometimes ignore instructions.

## Decision
- Retrieval gate first: if the best rerank score is below the threshold, abstain without calling the model.
- The prompt gives numbered `<source n>` blocks (text neutralised so a document can't close the tag), requires `[n]`
  after every claim, and the exact reply `NOT_FOUND` when the sources don't answer.
- After generation: citations to unknown sources are removed; each cited sentence is checked for lexical support in
  its source and for identifiers (error codes, commands, versions) that appear in no source. The result gives
  groundedness (share of supported sentences) and confidence HIGH/MEDIUM/LOW, plus warnings.
- Retrieved text is treated as data: prompt-injection patterns in sources are flagged and the source is dropped
  or fenced; answers pass the same PII redactor as documents.

## Consequences
- Users see "not in the knowledge base" more often than with a free-form chatbot; that is intended, and the admin
  "knowledge gaps" report turns those questions into documentation work.
- Lexical verification can mark a correct paraphrase as unverified; it is shown as a warning, not hidden.
- Measured by the golden set: citation precision, fact recall and abstention correctness.

## Alternatives considered
- An LLM judge for every answer: better semantic checks, but doubles latency and cost on a CPU.
