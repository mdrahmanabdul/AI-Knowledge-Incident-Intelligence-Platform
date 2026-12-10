# Stops the AKIIP services gracefully, in the reverse order of starting them.
#   powershell -ExecutionPolicy Bypass -File samples\stop-backend.ps1              # services only
#   powershell -ExecutionPolicy Bypass -File samples\stop-backend.ps1 -Containers  # then the Docker containers too
#
# "Graceful": each service stops accepting new requests, lets running ones finish (up to 20 s), stops its Kafka
# consumers and scheduled jobs, and closes its database connections. Works the same whether the services were started
# from Eclipse, from Maven or in containers. Needs Keycloak running (it logs in as the platform admin carol).
param(
    [switch]$Containers,
    [string]$Keycloak = "http://localhost:8180",
    [string]$AdminUser = "carol",
    [string]$AdminPassword = "carol"
)

$compose = Join-Path $PSScriptRoot "..\deploy\docker-compose\docker-compose.yml"

# Services running as containers (--profile apps): docker sends them SIGTERM, which is the same graceful stop.
# (Asking a container to shut itself down would not work: its restart policy would start it again.)
$appContainers = @(docker ps --format "{{.Names}}" 2>$null | Where-Object { $_ -in "akiip-gateway", "akiip-query",
    "akiip-ingestion", "akiip-llm-gateway", "akiip-incident-intelligence", "akiip-tool-execution", "akiip-admin", "akiip-ops-mcp" })
if ($appContainers.Count -gt 0) {
    Write-Host "Stopping the service containers gracefully: $($appContainers -join ', ')"
    docker compose -f $compose --profile apps stop gateway incident-intelligence admin query tool-execution ops-mcp llm-gateway ingestion
}

try {
    $token = (Invoke-RestMethod -Method Post -Uri "$Keycloak/realms/akiip/protocol/openid-connect/token" -TimeoutSec 10 `
        -Body @{ client_id = 'akiip-cli'; grant_type = 'password'; username = $AdminUser; password = $AdminPassword }).access_token
} catch {
    Write-Host "Cannot log in to Keycloak ($Keycloak), so the services can't be asked to stop." -ForegroundColor Red
    Write-Host "Start the containers (docker compose ... up -d keycloak), or stop the services with Eclipse's Terminate button."
    exit 1
}
$headers = @{ Authorization = "Bearer $token" }

# Entry point first (no new traffic), the database owner last
$order = [ordered]@{ 8080 = "gateway-service"; 8084 = "incident-intelligence-service"; 8086 = "admin-service";
                     8081 = "query-service"; 8085 = "tool-execution-service"; 8087 = "ops-mcp-server";
                     8083 = "llm-gateway-service"; 8082 = "ingestion-service" }

function Test-Up($port) {
    try { Invoke-RestMethod "http://localhost:$port/actuator/health" -TimeoutSec 2 | Out-Null; return $true } catch {
        # a 503 still means "running" (e.g. a dependency is down); only no answer at all means stopped
        return $null -ne $_.Exception.Response
    }
}

foreach ($port in $order.Keys) {
    $name = $order[$port]
    if (-not (Test-Up $port)) { Write-Host ("  {0,-30} not running" -f $name) -ForegroundColor DarkGray; continue }
    try {
        Invoke-RestMethod -Method Post "http://localhost:$port/actuator/shutdown" -Headers $headers -TimeoutSec 10 | Out-Null
    } catch {
        $status = $_.Exception.Response.StatusCode.value__
        Write-Host ("  {0,-30} refused to stop (HTTP {1}). Restart it once from the current code, or use Terminate." -f $name, $status) -ForegroundColor Yellow
        continue
    }
    $stopped = $false
    for ($i = 0; $i -lt 30 -and -not $stopped; $i++) { Start-Sleep -Seconds 1; $stopped = -not (Test-Up $port) }
    if ($stopped) { Write-Host ("  {0,-30} stopped" -f $name) -ForegroundColor Green }
    else { Write-Host ("  {0,-30} still running after 30 s (long request?). Use Terminate if it doesn't stop." -f $name) -ForegroundColor Yellow }
}

if ($Containers) {
    Write-Host "`nStopping the Docker containers (data is kept; start again with: docker compose ... up -d)"
    docker compose -f $compose --profile apps --profile observability stop
}
Write-Host "`nDone."
