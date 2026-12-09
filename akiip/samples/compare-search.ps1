# Day 12 check: does reranking put the right document higher? Runs every query in
# samples\search-test-queries.json through POST /api/v1/search four ways and prints where the
# expected document ends up (rank of its best chunk; "-" = not in the results).
# Documents are matched by title, which defaults to the file name without extension.
#
# Needs: compose stack, the 20-document corpus uploaded (samples\upload-corpus.ps1), Ollama,
# query-service on port 8081. For the "rerank" column also the reranker:
#   docker compose -f deploy/docker-compose/docker-compose.yml --profile rerank up -d
#
# Run from the akiip folder:   powershell -ExecutionPolicy Bypass -File samples\compare-search.ps1

param(
    [string]$Username = "alice",
    [string]$Password = "alice",
    [string]$Api = "http://localhost:8081"
)
$ErrorActionPreference = "Stop"

$token = (Invoke-RestMethod -Method Post -Uri "http://localhost:8180/realms/akiip/protocol/openid-connect/token" `
    -Body @{ client_id = 'akiip-cli'; grant_type = 'password'; username = $Username; password = $Password }).access_token
$headers = @{ Authorization = "Bearer $token" }

function Search($query, $mode, $rerank, $limit) {
    $body = @{ query = $query; mode = $mode; rerank = $rerank; limit = $limit } | ConvertTo-Json
    Invoke-RestMethod -Method Post -Uri "$Api/api/v1/search" -Headers $headers -ContentType "application/json; charset=utf-8" `
        -Body ([System.Text.Encoding]::UTF8.GetBytes($body))
}

function RankOf($response, $title) {
    foreach ($result in $response.results) {
        if ($result.title -eq $title) { return $result.rank }
    }
    return "-"
}

$queries = Get-Content -Raw (Join-Path $PSScriptRoot "search-test-queries.json") | ConvertFrom-Json
Write-Host ("{0,-62} {1,8} {2,8} {3,8} {4,8}  {5}" -f "query (expected document)", "keyword", "vector", "fused", "rerank", "top after rerank")
foreach ($q in $queries) {
    $keyword = Search $q.query "KEYWORD" $false 50
    $vector  = Search $q.query "VECTOR"  $false 50
    $fused   = Search $q.query "HYBRID"  $false 50
    $rerank  = Search $q.query "HYBRID"  $true  8
    $label = if ($q.query.Length -gt 60) { $q.query.Substring(0, 57) + "..." } else { $q.query }
    $rerankRank = if ($rerank.reranked) { RankOf $rerank $q.expect } else { "off" }
    $top = if ($rerank.results.Count -gt 0) { "{0} ({1})" -f $rerank.results[0].title, $rerank.results[0].rerankScore } else { "(nothing)" }
    Write-Host ("{0,-62} {1,8} {2,8} {3,8} {4,8}  {5}" -f $label, (RankOf $keyword $q.expect), (RankOf $vector $q.expect),
        (RankOf $fused $q.expect), $rerankRank, $top)
    Write-Host ("    expected: {0}" -f $q.expect) -ForegroundColor DarkGray
}
if (-not $rerank.reranked) {
    Write-Host "`nReranker not used: $($rerank.rerankFallback)" -ForegroundColor Yellow
}
