# 0002. PostgreSQL + pgvector; keyword and vector search fused with RRF, then reranked

Status: Accepted (Days 3, 10-12)

## Context
Operations questions mix exact tokens (error codes like `ERR-1042`, metric names, service names) with paraphrase
("payments are slow after the deploy"). Pure vector search misses exact identifiers; pure keyword search misses
paraphrase. The corpus is tens of thousands of chunks per tenant, not billions.

## Decision
- Store vectors (`vector(768)`, nomic-embed-text) in pgvector with an HNSW index (cosine), next to the chunk text and
  a generated `tsvector` (`search_tsv`: section path and extracted error codes, alert names and exceptions weighted A,
  the text weighted B; `akiip_search_text` keeps identifiers like `ERR-1042` whole) with a GIN index.
- Run both searches, fuse with Reciprocal Rank Fusion (k = 60), then rerank the top 50 with a cross-encoder
  (bge-reranker-base via TEI) when it is available; without it, fused order is used and the response says so.
- Filters (tenant, document type, latest version, not deleted, the caller's groups) are in the same SQL, so ACL and
  search can't drift apart (iterative HNSW scans keep recall when filters are selective).
- Small-to-big: search child chunks (200-400 tokens), give the LLM their parent sections (400-1200 tokens).

## Consequences
- One database to back up, secure and run; transactions cover documents, chunks and vectors together.
- RRF needs no score calibration between the two searches.
- pgvector 0.8+ is required for iterative scans (the compose image has it).
- At much larger scale (hundreds of millions of vectors) a dedicated vector store may be needed; the search port
  (`ChunkSearchPort`) keeps that change in one adapter.

## Alternatives considered
- Elasticsearch/OpenSearch: strong hybrid search, but another cluster to run and keep consistent with PostgreSQL.
- A vector database (Qdrant, Weaviate): good ANN, weaker for exact identifiers and joins with ACL data.
