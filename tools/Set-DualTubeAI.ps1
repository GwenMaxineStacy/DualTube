param(
    [Parameter(Mandatory)][string]$Device,
    [Parameter(Mandatory)][ValidateSet('tv','tv.beta','mobile','mobile.debug')][string]$App,
    [Parameter(Mandatory)][string]$Base,
    [Parameter(Mandatory)][string]$Model,
    [ValidateSet('chat','responses','claude','gemini')][string]$Protocol = 'chat',
    [hashtable]$Headers = @{},
    [string]$Target,
    [ValidateRange(5,180)][int]$Timeout,
    [AllowNull()][AllowEmptyString()]$Key = $env:DUALTUBE_AI_KEY
)
$ErrorActionPreference = 'Stop'
if ($Device -notmatch '^[\w.:\-]+$') { throw 'Invalid ADB device ID' }
if (!$Key -and (!$PSBoundParameters.ContainsKey('Key') -or $null -eq $PSBoundParameters['Key'])) {
    $secret = Read-Host 'API key' -AsSecureString
    $Key = [System.Net.NetworkCredential]::new('', $secret).Password
}
$uri = "content://io.github.gwenmaxinestacy.dualtube.$($App.ToLowerInvariant()).ai"
$config = @{base=$Base; model=$Model; key=$Key; protocol=$Protocol.ToLowerInvariant(); headers=$Headers}
if ($PSBoundParameters.ContainsKey('Target')) { $config.target = $Target }
if ($PSBoundParameters.ContainsKey('Timeout')) { $config.timeout = $Timeout }
$payload = $config | ConvertTo-Json -Compress
$start = [Diagnostics.ProcessStartInfo]::new()
$start.FileName = (Get-Command adb -CommandType Application | Select-Object -First 1).Source
$start.Arguments = "-s $Device shell -T content write --uri $uri/config"
$start.UseShellExecute = $false
$start.RedirectStandardInput = $true
$start.RedirectStandardError = $true
$process = [Diagnostics.Process]::Start($start)
try {
    $bytes = [Text.Encoding]::UTF8.GetBytes($payload)
    $process.StandardInput.BaseStream.Write($bytes, 0, $bytes.Length)
    $process.StandardInput.Close()
    $errors = $process.StandardError.ReadToEnd()
    $process.WaitForExit()
    if ($process.ExitCode -ne 0 -or $errors.Trim()) { throw 'ADB write failed. Check the device, package and installed version.' }
} finally {
    $process.Dispose()
}
for ($attempt=0; $attempt -lt 20; $attempt++) {
    $result = adb -s $Device shell content call --uri $uri --method status
    if ($result -match 'state=applied' -and $result -match 'configured=true') {
        Write-Output 'DualTube AI settings saved.'
        return
    }
    if ($result -match 'state=rejected') { throw 'Invalid AI configuration. Previous settings retained.' }
    Start-Sleep -Milliseconds 200
}
throw 'Could not confirm AI settings.'
