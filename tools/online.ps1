#Requires -Version 7.4
<#
.SYNOPSIS
Check the DualTube build for this commit. Requires Git and an authenticated GitHub CLI.
.EXAMPLE
pwsh ./tools/online.ps1 -Dispatch
.EXAMPLE
pwsh ./tools/online.ps1
.EXAMPLE
pwsh ./tools/online.ps1 -Download
.DESCRIPTION
Run without switches to check status. Only -Dispatch and -RetrySign change GitHub.
-Download saves the signed ZIP and three APKs under ../online/DualTube/<commit>
beside the checkout. Use -OutputRoot to choose another directory outside the repo.
The workflow keeps signed artifacts for seven days. Job logs stay on GitHub.
#>
[CmdletBinding(DefaultParameterSetName='Status')]
param(
    [Parameter(Mandatory, ParameterSetName='Dispatch')][switch]$Dispatch,
    [Parameter(Mandatory, ParameterSetName='Retry')][switch]$RetrySign,
    [Parameter(Mandatory, ParameterSetName='Download')][switch]$Download,
    [Parameter(Mandatory, ParameterSetName='Info')][switch]$ArtifactInfo,
    [Parameter(ParameterSetName='Download')][string]$OutputRoot
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path -Parent $PSScriptRoot
$repo = 'GwenMaxineStacy/DualTube'
$api = "repos/$repo/actions"
$workflow = "$api/workflows/signed-release.yml"
$sha = git -C $root rev-parse --verify HEAD

function Get-BuildData([string]$Path) {
    $encoding = [Console]::OutputEncoding
    try {
        [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
        gh api --hostname github.com $Path | ConvertFrom-Json
    } finally { [Console]::OutputEncoding = $encoding }
}

if ($Dispatch -or $RetrySign -or $ArtifactInfo) {
    $branch = git -C $root branch --show-current
    $origin = git -C $root remote get-url origin
    if ($branch -cne 'main' -or $origin -notmatch '^(https://github\.com/|git@github\.com:)GwenMaxineStacy/DualTube(\.git)?$') {
        throw 'Use the official DualTube checkout on main.'
    }
    $changes = git --no-optional-locks -C $root status --porcelain --ignore-submodules=none
    if ($changes) { throw 'Commit or set aside local changes first.' }
    if ((Get-BuildData "repos/$repo/git/ref/heads/main").object.sha -cne $sha) {
        throw 'Local HEAD does not match GitHub main.'
    }
}
if ($Dispatch) {
    gh api --hostname github.com "$workflow/dispatches" --method POST -f ref=main
    Write-Host "Requested a build for main ($sha). Check status after GitHub queues it."
    return
}

$query = "branch=main&event=workflow_dispatch&head_sha=$sha&per_page=1"
$run = (Get-BuildData "$workflow/runs?$query").workflow_runs | Select-Object -First 1
if (!$run) {
    if ($PSCmdlet.ParameterSetName -eq 'Status') { Write-Host "No run yet for $sha."; return }
    throw "No signed-release workflow run for $sha."
}
if ($run.head_sha -cne $sha -or $run.head_branch -cne 'main' -or
    $run.event -cne 'workflow_dispatch' -or $run.path -cne '.github/workflows/signed-release.yml' -or
    $run.repository.full_name -ine $repo) { throw 'Unexpected workflow run.' }

$runApi = "$api/runs/$($run.id)"
if (!$ArtifactInfo) {
    Write-Host "$($run.html_url)  attempt $($run.run_attempt)  $($run.status) $($run.conclusion)"
    $jobs = (Get-BuildData "$runApi/jobs").jobs
    foreach ($job in $jobs) { Write-Host "$($job.name)  $($job.status) $($job.conclusion)" }
    if ($RetrySign) {
        $failed = @($jobs | Where-Object { $_.name -ceq 'sign' -and $_.conclusion -eq 'failure' })
        if ($run.status -ne 'completed' -or $failed.Count -ne 1) { throw 'No failed signing job to retry.' }
        gh api --hostname github.com "$api/jobs/$($failed[0].id)/rerun" --method POST
        return
    }
    if (!$Download) { return }
}
if ($run.status -ne 'completed' -or $run.conclusion -ne 'success') { throw 'Build has not succeeded.' }
$artifacts = @((Get-BuildData "$runApi/artifacts").artifacts | Where-Object name -CEQ "signed-$sha")
if ($artifacts.Count -ne 1 -or $artifacts[0].expired -or $artifacts[0].digest -notmatch '^sha256:[0-9a-f]{64}$') {
    throw 'Missing, expired or ambiguous signed archive. Check the workflow run.'
}
$artifact = $artifacts[0]
if ($ArtifactInfo) {
    return [pscustomobject]@{ Commit = $sha; Digest = $artifact.digest; RunUrl = $run.html_url }
}

if (!$OutputRoot) { $OutputRoot = Join-Path (Split-Path $root) 'online/DualTube' }
$base = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputRoot)
$dir = Join-Path $base $sha
if ($dir.StartsWith($root + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Select an output directory outside the checkout.'
}
if (Test-Path -LiteralPath $dir) { throw "Output exists. Choose another -OutputRoot or inspect $dir." }
[void][IO.Directory]::CreateDirectory($base)
$temp = Join-Path $base ([guid]::NewGuid().ToString('N'))
[void][IO.Directory]::CreateDirectory($temp)
try {
    $zip = Join-Path $temp 'signed.zip'
    # PowerShell 7.4+ redirects native stdout as bytes.
    for ($attempt = 1; $attempt -le 3; $attempt++) {
        try {
            gh api --hostname github.com "$api/artifacts/$($artifact.id)/zip" > $zip
            break
        } catch [System.Management.Automation.NativeCommandExitException] {
            if ($attempt -eq 3) { throw }
            Start-Sleep -Seconds $attempt
        }
    }
    if ("sha256:$((Get-FileHash -LiteralPath $zip).Hash)" -ne $artifact.digest) { throw 'Archive digest mismatch.' }
    $archive = [IO.Compression.ZipFile]::OpenRead($zip)
    try {
        $expected = @('tv','tv.beta','mobile.arm64-v8a') | ForEach-Object { "io.github.gwenmaxinestacy.dualtube.$_.apk" }
        if ($archive.Entries.Count -ne 3) { throw 'Expected exactly three APKs.' }
        foreach ($name in $expected) {
            $entry = $archive.GetEntry($name)
            if (!$entry -or !$entry.Length) { throw "Missing APK $name." }
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, (Join-Path $temp $name))
        }
    } finally { $archive.Dispose() }
    [IO.Directory]::Move($temp, $dir)
    Write-Host "Verified archive and extracted three APKs in $dir."
} finally {
    if ([IO.Directory]::Exists($temp)) { [IO.Directory]::Delete($temp, $true) }
}
