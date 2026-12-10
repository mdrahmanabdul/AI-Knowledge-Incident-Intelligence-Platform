# Day 30: the whole platform in one guided run, through the API gateway (http://localhost:8080).
#
# Needs: the compose stack (with Keycloak recreated after Day 30), Ollama with qwen3:4b and nomic-embed-text, and all
# services: either `docker compose -f deploy/docker-compose/docker-compose.yml --profile apps up -d --build`
# or each one with `mvn -pl <module> spring-boot:run`.
#
#   powershell -ExecutionPolicy Bypass -File samples\demo.ps1               # uploads the sample corpus first
#   powershell -ExecutionPolicy Bypass -File samples\demo.ps1 -SkipUpload   # corpus already indexed
#
# Every step prints what it shows. The LLM steps take 10-60 s each on a laptop CPU.
param(
    [string]$Gateway = "http://localhost:8080",
    [string]$Keycloak = "http://localhost:8180",
    [switch]$SkipUpload
)
$ErrorActionPreference = "Stop"
$api = "$Gateway/api/v1"

function Step($title) { Write-Host "`n=== $title" -ForegroundColor Cyan }
function Get-Token($user) {
    (Invoke-RestMethod -Method Post -Uri "$Keycloak/realms/akiip/protocol/openid-connect/token" `
        -Body @{ client_id = 'akiip-cli'; grant_type = 'password'; username = $user; password = $user }).access_token
}
function Call($method, $path, $headers, $body = $null) {
    $params = @{ Method = $method; Uri = "$api$path"; Headers = $headers }
    if ($null -ne $body) { $params.ContentType = "application/json"; $params.Body = ($body | ConvertTo-Json -Depth 8) }
    Invoke-RestMethod @params
}

Step "0. Is everything up?"
foreach ($port in 8080, 8081, 8082, 8083, 8084, 8085, 8086, 8087) {
    try { $h = Invoke-RestMethod "http://localhost:$port/actuator/health" -TimeoutSec 5; Write-Host "  :$port $($h.status)" }
    catch { Write-Host "  :$port DOWN ($($_.Exception.Message))" -ForegroundColor Yellow }
}
$alice = @{ Authorization = "Bearer $(Get-Token 'alice')" }   # payments-team, sre
$dave  = @{ Authorization = "Bearer $(Get-Token 'dave')" }    # sre (second approver)
$carol = @{ Authorization = "Bearer $(Get-Token 'carol')" }   # platform-admins
Write-Host "  tokens for alice, dave and carol"

if (-not $SkipUpload) {
    Step "1. Upload the 20 sample documents (runbooks, postmortems, API specs, guides) and wait for indexing"
    & (Join-Path $PSScriptRoot "upload-corpus.ps1") -Api $Gateway
}

Step "2. Hybrid search: an exact error code and a paraphrase in one query"
$search = Call Post "/search" $alice @{ query = "ERR-1042 upi switch timeouts"; limit = 5 }
$search.results | Select-Object rank, title, docType, @{ n = 'rerank'; e = { $_.rerankScore } } | Format-Table
Write-Host "  mode=$($search.mode) reranked=$($search.reranked) latency=$($search.latencyMs) ms"

Step "3. A grounded answer with citations (conversation, then a follow-up that needs the history)"
$conversation = Call Post "/conversations" $alice @{ title = "Demo: UPI timeouts" }
$answer = Call Post "/conversations/$($conversation.id)/messages" $alice @{ content = "How do I mitigate UPI switch timeouts with ERR-1042?" }
Write-Host $answer.answer
Write-Host "  confidence=$($answer.confidence) groundedness=$($answer.groundedness) latency=$($answer.latencyMs) ms"
$answer.citations | Select-Object n, title, section, verified | Format-Table
$followUp = Call Post "/conversations/$($conversation.id)/messages" $alice @{ content = "And who should I escalate to if that doesn't help?" }
Write-Host $followUp.answer

Step "4. A question the documents can't answer: AKIIP says so instead of guessing"
$none = Call Post "/query" $alice @{ question = "What is on the canteen lunch menu on Friday?" }
Write-Host "  abstained=$($none.abstained) reason=$($none.abstainReason)"
Write-Host "  $($none.answer)"

Step "5. Feedback on the first answer"
Call Post "/messages/$($answer.messageId)/feedback" $alice @{ rating = "UP"; reasons = @("HELPFUL") } | Out-Null
Write-Host "  thumbs up recorded"

Step "6. An alert fires: Alertmanager's webhook opens an incident (no user token: a shared secret)"
$alert = Invoke-RestMethod -Method Post -Uri "$api/webhooks/alertmanager" -ContentType "application/json" `
    -Headers @{ "X-AKIIP-Webhook-Token" = "dev-webhook-token-change-me" } -InFile (Join-Path $PSScriptRoot "alertmanager-firing.json")
$incidentId = if ($alert.opened.Count -gt 0) { $alert.opened[0] } elseif ($alert.reopened.Count -gt 0) { $alert.reopened[0] } `
    else { (Call Get "/incidents?service=upi-switch-adapter&limit=1" $alice)[0].id }   # already open from an earlier run
$incident = Call Get "/incidents/$incidentId" $alice
Write-Host "  $($incident.severity) $($incident.title) [$($incident.status)] signatures: $($incident.errorSignatures -join ', ')"

Step "7. Similar past incidents and documents"
$similar = Call Get "/incidents/$incidentId/similar?limit=3" $alice
$similar.incidents | ForEach-Object { "  {0:N2}  {1}  ({2})" -f $_.score, $_.incident.title, ($_.reasons -join '; ') }
$similar.documents | ForEach-Object { "  doc: $($_.title)" }

Step "8. The copilot briefing (written automatically by the incident bot; waiting up to 2 minutes)"
$briefing = $null
for ($i = 0; $i -lt 24 -and -not $briefing; $i++) {
    try { $briefing = Call Get "/incidents/$incidentId/briefing" $alice } catch { Start-Sleep -Seconds 5 }
}
if (-not $briefing) { Write-Host "  not there yet: writing one now"; $briefing = Call Post "/incidents/$incidentId/briefing" $alice }
Write-Host $briefing.content
Write-Host "  sources: $($briefing.sources.Count), model: $($briefing.model), $($briefing.latencyMs) ms"

Step "9. Tools: read live state (tier 0), then a restart that needs a second person (tier 2)"
$deploys = Call Post "/actions" $alice @{ tool = "cicd.deploy_history"; arguments = @{ service = "upi-switch-adapter"; hours = 6 }; reason = "demo"; incidentId = $incidentId }
Write-Host "  $($deploys.resultText)"
$restart = Invoke-RestMethod -Method Post "$api/actions" -ContentType "application/json" `
    -Headers ($alice + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) `
    -Body (@{ tool = "k8s.restart_deployment"; arguments = @{ namespace = "payments"; deployment = "upi-switch-adapter" }; reason = "UPI timeouts"; incidentId = $incidentId } | ConvertTo-Json)
$restart = Call Post "/actions/$($restart.id)/confirm" $alice
Write-Host "  alice confirmed: $($restart.status)"
try { Call Post "/actions/$($restart.id)/approve" $alice @{ comment = "self" } | Out-Null }
catch { Write-Host "  alice can't approve her own request (four eyes): $($_.ErrorDetails.Message)" }
$restart = Call Post "/actions/$($restart.id)/approve" $dave @{ comment = "go ahead" }
Write-Host "  dave approved: $($restart.status) -> $($restart.resultText)"

Step "10. Resolve the incident and draft the postmortem"
Call Patch "/incidents/$incidentId" $alice @{ status = "RESOLVED"; rootCause = "Connection pool to the NPCI switch exhausted after a config change"; rootCauseCategory = "CONFIG_CHANGE"; resolution = "Rolled back the pool size and restarted upi-switch-adapter" } | Out-Null
$draft = Call Post "/incidents/$incidentId/postmortem-draft" $alice
Write-Host ($draft.content.Substring(0, [Math]::Min(1200, $draft.content.Length)))
Write-Host "  ... (publish with ?publish=true, then it is searchable like any postmortem)"

Step "11. The admin view (carol): usage, quality, knowledge gaps, audit chain"
$usage = Call Get "/admin/usage?days=1" $carol
Write-Host "  LLM requests today: $($usage.totals.requests), tokens: $([int64]$usage.totals.prompt_tokens + [int64]$usage.totals.completion_tokens), cache hits: $($usage.totals.cache_hits)"
$quality = Call Get "/admin/quality?days=1" $carol
Write-Host "  answers: $($quality.answers.answers), abstain rate: $($quality.answers.abstain_rate), mean groundedness: $($quality.answers.avg_groundedness)"
(Call Get "/admin/knowledge-gaps?days=1" $carol).unanswered | Select-Object -First 3 times, example | Format-Table
$verify = Call Get "/audit/verify" $carol
Write-Host "  audit hash chain intact: $($verify.intact)"

Step "Done"
Write-Host "Open $Gateway in a browser (alice/alice) to see the same data in the web app."
Write-Host "Metrics: docker compose -f deploy/docker-compose/docker-compose.yml --profile observability up -d, then Grafana http://localhost:3000"
