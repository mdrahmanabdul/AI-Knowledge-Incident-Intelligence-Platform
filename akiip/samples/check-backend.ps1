# Checks everything the backend needs, in order, and says what to do when something is missing.
#   powershell -ExecutionPolicy Bypass -File samples\check-backend.ps1
# Run it after starting the services (from Eclipse or Maven). Safe to run any time: it only reads.

$ok = $true
function Good($text) { Write-Host "  [OK]   $text" -ForegroundColor Green }
function Bad($text, $fix) { Write-Host "  [FAIL] $text" -ForegroundColor Red; Write-Host "         fix: $fix" -ForegroundColor Yellow; $script:ok = $false }

Write-Host "`n1. Docker containers"
try {
    $running = docker ps --format "{{.Names}}" 2>$null
    if ($LASTEXITCODE -ne 0) { throw "docker not reachable" }
    foreach ($c in "akiip-postgres", "akiip-redpanda", "akiip-object-store", "akiip-keycloak") {
        if ($running -contains $c) { Good $c } else {
            Bad "$c is not running" "docker compose -f deploy/docker-compose/docker-compose.yml up -d"
        }
    }
} catch { Bad "Docker is not running" "start Docker Desktop, wait until it says 'Engine running', run this again" }

Write-Host "`n2. Ollama (the language model, runs outside Docker)"
try {
    $models = (Invoke-RestMethod http://localhost:11434/api/tags -TimeoutSec 5).models.name
    foreach ($m in "qwen3:4b", "nomic-embed-text") {
        if ($models | Where-Object { $_ -like "$m*" }) { Good "model $m" } else { Bad "model $m missing" "ollama pull $m" }
    }
} catch { Bad "Ollama is not running on port 11434" "start the Ollama app (or run: ollama serve)" }

Write-Host "`n3. Keycloak login (realm akiip)"
$token = $null
try {
    $token = (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/akiip/protocol/openid-connect/token -TimeoutSec 10 `
        -Body @{ client_id = 'akiip-cli'; grant_type = 'password'; username = 'alice'; password = 'alice' }).access_token
    $payload = $token.Split('.')[1].Replace('-', '+').Replace('_', '/')
    $payload += '=' * ((4 - $payload.Length % 4) % 4)
    $claims = [Text.Encoding]::UTF8.GetString([Convert]::FromBase64String($payload)) | ConvertFrom-Json
    Good "alice can log in (issuer $($claims.iss))"
    if ($claims.tenant_id) { Good "token has tenant_id" } else {
        Bad "token has no tenant_id" "docker compose -f deploy/docker-compose/docker-compose.yml up -d --force-recreate keycloak"
    }
    try {
        Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/akiip/protocol/openid-connect/token -TimeoutSec 10 `
            -Body @{ client_id = 'akiip-cli'; grant_type = 'password'; username = 'dave'; password = 'dave' } | Out-Null
        Good "realm is up to date (user dave exists)"
    } catch {
        Bad "realm is old (no user dave, no incident bot)" "docker compose -f deploy/docker-compose/docker-compose.yml up -d --force-recreate keycloak"
    }
} catch { Bad "cannot log in to Keycloak on port 8180" "wait 30 s after starting the containers (Keycloak starts slowly), then run this again" }

Write-Host "`n4. AKIIP services (started from Eclipse or Maven)"
$services = [ordered]@{ 8082 = "ingestion-service"; 8083 = "llm-gateway-service"; 8081 = "query-service"; 8087 = "ops-mcp-server";
                        8085 = "tool-execution-service"; 8084 = "incident-intelligence-service"; 8086 = "admin-service"; 8080 = "gateway-service" }
foreach ($port in $services.Keys) {
    $name = $services[$port]
    try {
        $health = Invoke-RestMethod "http://localhost:$port/actuator/health" -TimeoutSec 5
        if ($health.status -eq "UP") { Good "$name on $port" } else { Bad "$name on $port is $($health.status)" "look at its console in Eclipse for the first ERROR line" }
    } catch {
        Bad "$name is not answering on $port" "start 'AKIIP ... $name' in Eclipse (Run > Run Configurations) and wait for 'Started ...Application'"
    }
}

Write-Host "`n5. End to end through the gateway"
if ($token) {
    try {
        $me = Invoke-RestMethod http://localhost:8080/api/v1/me -Headers @{ Authorization = "Bearer $token" } -TimeoutSec 10
        Good "GET /api/v1/me via :8080 -> $($me | ConvertTo-Json -Compress)"
    } catch {
        $status = $_.Exception.Response.StatusCode.value__
        if ($status -eq 401) { Bad "401 from the gateway" "recreate Keycloak (step 3 fix), then restart the services" }
        else { Bad "gateway call failed ($status)" "check the gateway-service and query-service consoles" }
    }
}

if ($ok) {
    Write-Host "`nEverything is running. Open http://localhost:8080 (alice/alice), or run samples\demo.ps1" -ForegroundColor Green
} else {
    Write-Host "`nFix the first [FAIL] above, then run this script again." -ForegroundColor Yellow
}
