# Uploads the 20 sample documents in samples/corpus and waits until every ingestion job has finished.
# Needs: docker compose stack running, ingestion-service on port 8082, Ollama with nomic-embed-text.
#
# Run from the akiip folder:   powershell -ExecutionPolicy Bypass -File samples\upload-corpus.ps1

param(
    [string]$Username = "alice",
    [string]$Password = "alice",
    [string]$Api = "http://localhost:8082",
    [int]$TimeoutMinutes = 10
)
$ErrorActionPreference = "Stop"

$token = (Invoke-RestMethod -Method Post -Uri "http://localhost:8180/realms/akiip/protocol/openid-connect/token" `
    -Body @{ client_id = 'akiip-cli'; grant_type = 'password'; username = $Username; password = $Password }).access_token
$headers = @{ Authorization = "Bearer $token" }

# file name prefix -> docType
$types = @{ runbook = "RUNBOOK"; postmortem = "POSTMORTEM"; incident = "INCIDENT_REPORT"; api = "API_SPEC";
            design = "DESIGN_DOC"; guide = "GUIDE"; chat = "CHAT_THREAD"; alerts = "OTHER" }

$jobs = @()
$files = Get-ChildItem -Path (Join-Path $PSScriptRoot "corpus") -File | Sort-Object Name
foreach ($file in $files) {
    $prefix = $file.Name.Split("-")[0]
    $docType = if ($types.ContainsKey($prefix)) { $types[$prefix] } else { "OTHER" }
    $body = curl.exe -s -H "Authorization: Bearer $token" -F "file=@$($file.FullName)" -F "docType=$docType" "$Api/api/v1/documents"
    $result = $body | ConvertFrom-Json
    if ($result.ingestionJobId) {
        $label = if ($result.duplicate) { "duplicate" } else { "v$($result.versionNo)" }
        Write-Host ("{0,-48} {1,-16} {2}" -f $file.Name, $docType, $label)
        $jobs += [pscustomobject]@{ File = $file.Name; JobUrl = $result.jobUrl }
    } else {
        Write-Host ("{0,-48} FAILED TO UPLOAD: {1}" -f $file.Name, $body) -ForegroundColor Red
    }
}

Write-Host "`nWaiting for parse -> chunk -> embed ..."
$deadline = (Get-Date).AddMinutes($TimeoutMinutes)
do {
    Start-Sleep -Seconds 3
    $states = foreach ($job in $jobs) {
        $view = Invoke-RestMethod -Uri "$Api$($job.JobUrl)" -Headers $headers
        [pscustomobject]@{ File = $job.File; Status = $view.status; Version = $view.versionStatus; Chunks = $view.chunksIndexed }
    }
    $finished = @($states | Where-Object { $_.Status -in @("SUCCEEDED", "FAILED") }).Count
    Write-Host "  $finished / $($jobs.Count) finished"
} until ($finished -eq $jobs.Count -or (Get-Date) -gt $deadline)

$states | Sort-Object File | Format-Table -AutoSize
$failed = @($states | Where-Object { $_.Status -ne "SUCCEEDED" }).Count
if ($failed -eq 0) { Write-Host "All $($jobs.Count) documents indexed." -ForegroundColor Green }
else { Write-Host "$failed document(s) not indexed: check their job's errorSample." -ForegroundColor Yellow }
