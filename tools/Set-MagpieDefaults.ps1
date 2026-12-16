param(
    [Parameter(Mandatory)][string]$Device,
    [Parameter(Mandatory)][string]$Base,
    [Parameter(Mandatory)][string]$Model,
    [ValidateSet('chat','responses','claude','gemini')][string]$Protocol = 'chat'
)
$ErrorActionPreference = 'Stop'
if ($Device -notmatch '^[\w.:\-]+$') { throw 'Invalid device ID' }
$address = [uri]$Base
if (!$address.IsAbsoluteUri -or $address.UserInfo -or $address.Query -or $address.Fragment -or
    ($address.Scheme -ne 'https' -and ($address.Scheme -ne 'http' -or $address.HostNameType -ne 'IPv4' -or
    $address.Host -notmatch '^(10\.|172\.(1[6-9]|2[0-9]|3[01])\.|192\.168\.)'))) {
    throw 'Use HTTPS or private IPv4 HTTP without credentials, query or fragment.'
}
if (!$Model.Trim() -or $Model -match '[\x00-\x1F\x7F]' -or
    ($Protocol -eq 'gemini' -and $Model -cnotmatch '^(models/)?[a-zA-Z0-9_.-]+$')) { throw 'Invalid model' }
$json = @{base=$address.AbsoluteUri.TrimEnd('/'); model=$Model.Trim(); protocol=$Protocol.ToLowerInvariant()} | ConvertTo-Json -Compress
if ($json.Length -gt 4096) { throw 'Settings too large' }
$encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($json))
adb -s $Device shell ('settings put global magpie_ai_config "$(echo ' + $encoded + ' | base64 -d)"')
if ($LASTEXITCODE -ne 0) { throw 'ADB write failed' }
$saved = adb -s $Device shell settings get global magpie_ai_config
if ($LASTEXITCODE -ne 0 -or $saved -cne $json) { throw 'Global settings readback failed' }
Write-Output 'Verified Magpie defaults. Restart the client to load them.'
