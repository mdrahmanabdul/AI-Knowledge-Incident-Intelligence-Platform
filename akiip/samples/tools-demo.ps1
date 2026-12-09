# Days 24-26: tools and the approval workflow, end to end.
# Needs: compose stack (recreate keycloak once for user dave), ops-mcp-server (8087), tool-execution-service (8085).
function Get-Token($user) {
    (Invoke-RestMethod -Method Post -Uri http://localhost:8180/realms/akiip/protocol/openid-connect/token `
        -Body @{ client_id='akiip-cli'; grant_type='password'; username=$user; password=$user }).access_token
}
$alice = @{ Authorization = "Bearer $(Get-Token 'alice')" }
$dave  = @{ Authorization = "Bearer $(Get-Token 'dave')" }
$api = "http://localhost:8085/api/v1"

Write-Host "`n== Tools alice may use (synced from the MCP server on first call)"
Invoke-RestMethod "$api/tools" -Headers $alice | Select-Object name, riskTier, enabled | Format-Table

Write-Host "== Tier 0 (read-only) runs at once"
$body = @{ tool = "cicd.deploy_history"; arguments = @{ service = "upi-switch-adapter"; hours = 6 }; reason = "demo" } | ConvertTo-Json
(Invoke-RestMethod -Method Post "$api/actions" -Headers $alice -ContentType "application/json" -Body $body).resultText

Write-Host "`n== Tier 2 (restart): alice requests and confirms, dave approves (four eyes)"
$body = @{ tool = "k8s.restart_deployment"; arguments = @{ namespace = "payments"; deployment = "upi-switch-adapter" }; reason = "UPI timeouts" } | ConvertTo-Json
$action = Invoke-RestMethod -Method Post "$api/actions" -Headers ($alice + @{ "Idempotency-Key" = [guid]::NewGuid().ToString() }) -ContentType "application/json" -Body $body
Write-Host "requested:  $($action.status)"
$action = Invoke-RestMethod -Method Post "$api/actions/$($action.id)/confirm" -Headers $alice
Write-Host "confirmed:  $($action.status)"
$action = Invoke-RestMethod -Method Post "$api/actions/$($action.id)/approve" -Headers $dave -ContentType "application/json" -Body '{"comment": "go ahead"}'
Write-Host "approved:   $($action.status) -> $($action.resultText)"

Write-Host "`n== Audit chain (platform admin carol)"
$carol = @{ Authorization = "Bearer $(Get-Token 'carol')" }
Invoke-RestMethod "$api/audit?limit=5" -Headers $carol | Select-Object id, actor, type | Format-Table
Invoke-RestMethod "$api/audit/verify" -Headers $carol
