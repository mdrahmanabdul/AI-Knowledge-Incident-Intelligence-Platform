# Day 21: sends a sample Alertmanager notification to incident-intelligence-service (port 8084).
#   powershell -ExecutionPolicy Bypass -File samples\send-alert.ps1            # firing: opens an incident (+ briefing)
#   powershell -ExecutionPolicy Bypass -File samples\send-alert.ps1 -Resolved  # resolved: closes it
param([switch]$Resolved, [string]$Url = "http://localhost:8084/api/v1/webhooks/alertmanager",
      [string]$WebhookToken = "dev-webhook-token-change-me")

$file = if ($Resolved) { "samples\alertmanager-resolved.json" } else { "samples\alertmanager-firing.json" }
$result = Invoke-RestMethod -Method Post -Uri $Url -ContentType "application/json" `
    -Headers @{ "X-AKIIP-Webhook-Token" = $WebhookToken } -InFile $file
$result | ConvertTo-Json -Depth 4
if ($result.opened.Count -gt 0) {
    Write-Host "Opened incident $($result.opened[0]). The briefing is written in the background (~10-60 s on a laptop):"
    Write-Host "  Invoke-RestMethod http://localhost:8084/api/v1/incidents/$($result.opened[0])/briefing -Headers @{ Authorization = `"Bearer `$token`" }"
}
