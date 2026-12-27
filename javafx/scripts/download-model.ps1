# Downloads vosk-model-small-ru-0.22 (~50 MB) and extracts it FLAT:
# models/vosk-model-small-ru-0.22/{conf,graph,hmm_model}/... (no nested folders).
# Idempotent: re-running is safe. ASCII-only on purpose (Windows PowerShell 5.1).
$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$Dest = Join-Path $Root "models\vosk-model-small-ru-0.22"
$Staging = Join-Path $Root "models\_staging"
$Zip = Join-Path $Root "models\vosk-model-small-ru-0.22.zip"
$Url = "https://alphacephei.com/vosk/models/vosk-model-small-ru-0.22.zip"

if ((Test-Path (Join-Path $Dest "conf")) -and (Test-Path (Join-Path $Dest "graph"))) {
    Write-Host "Model already present: $Dest"
    exit 0
}

New-Item -ItemType Directory -Force -Path (Join-Path $Root "models") | Out-Null
if (-not (Test-Path $Zip)) {
    Write-Host "Downloading $Url ..."
    Invoke-WebRequest -Uri $Url -OutFile $Zip
}
if (Test-Path $Staging) { Remove-Item $Staging -Recurse -Force }
Expand-Archive -Path $Zip -DestinationPath $Staging -Force

# The archive normally contains one nested folder named after the model: unwrap it.
$Inner = Join-Path $Staging "vosk-model-small-ru-0.22"
$Source = if (Test-Path $Inner) { $Inner } else { $Staging }
if (Test-Path $Dest) { Remove-Item $Dest -Recurse -Force }
New-Item -ItemType Directory -Force -Path $Dest | Out-Null
Copy-Item -Path (Join-Path $Source "*") -Destination $Dest -Recurse -Force
Remove-Item $Staging -Recurse -Force

if (-not ((Test-Path (Join-Path $Dest "conf")) -and (Test-Path (Join-Path $Dest "graph")))) {
    throw "Extraction did not produce conf/ and graph/ in $Dest"
}
Write-Host "Done: $Dest"
