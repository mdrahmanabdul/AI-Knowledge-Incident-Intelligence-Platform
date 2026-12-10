# Runbook: AKIIP abstains on many answers / users dislike answers

Alerts: `AkiipHighAbstainRate` (more than 40% of answers in 30 min were "not in the knowledge base"),
`AkiipNegativeFeedbackSpike` (5+ thumbs-down in an hour, more than twice the thumbs-up). Service: query-service.

## Impact
Engineers get "I couldn't find this in the knowledge base" or wrong answers and fall back to searching wikis by hand
during incidents.

## Diagnose
1. **Is it one topic or everything?** Admin → Knowledge gaps (`GET /api/v1/admin/knowledge-gaps`). One repeated
   question = a missing document, not an outage. Everything = retrieval is broken.
2. **Did ingestion stop?** Documents page: versions stuck in `PARSING`/`CHUNKING`/`EMBEDDING` or `FAILED`.
   See [ingestion-failures.md](ingestion-failures.md).
3. **Is the embedding model the same?** `ollama list` must show `nomic-embed-text`. A different embedding model makes
   every stored vector useless (similarities near 0): re-embed after a model change.
4. **Did the reranker go away?** Search responses carry `reranked: false` and `rerankFallback`; Grafana "Searches by
   mode". Without the reranker the search never abstains on its own, so weak sources reach the model: expect more
   thumbs-down and unverified citations rather than abstentions. Start it
   (`docker compose ... --profile rerank up -d reranker`). If the reranker is up and many good questions abstain,
   `akiip.search.abstain-below` (default 0.10) may be too strict for your corpus: check with the evaluation runner.
5. **Prompt change?** Admin → Prompts: a new active version just before the spike. Thumbs-down reasons
   (Admin → Feedback) say WRONG / BAD_CITATION / SHOULD_HAVE_ANSWERED.
6. **Guardrails blocking?** Answer warnings mention removed sources ("instructions to the assistant"): a poisoned or
   unusual document can make the guard drop many sources.

## Mitigate
- Missing document: write it and upload it; the answer works as soon as the job is `SUCCEEDED`.
- Bad prompt version: Admin → Prompts → "Use the built-in prompt" (instant rollback), then evaluate the new version
  with `samples/run-evaluation.ps1` before activating it again.
- Broken retrieval: fix ingestion or the embedding model first; answers recover without a restart.

## Verify
Grafana "AKIIP overview": abstain rate back to its usual level; `samples/run-evaluation.ps1` hit@5 and answer
metrics as in the last report under `evaluation/reports/`.
