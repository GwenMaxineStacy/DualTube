#Requires -Version 7.4
<#
.SYNOPSIS
Check the three signed DualTube APKs locally. No changes or network access by default.
.DESCRIPTION
Use online.ps1 -Download first. Requires Git, Python 3, Java and Android Build Tools
36.0.0 (ANDROID_HOME or -BuildTools). Use the same -OutputRoot for both scripts.
For GitHub writes sign in with gh. -Draft creates or resumes a matching draft,
without replacing assets or editing existing notes. Review it on GitHub before
using -Publish. Both switches require a live signed artifact for the current main.
.NOTES
Keep the notes file and downloads outside the checkout. Only the five named files
are uploaded. If a draft already exists, review or edit its notes on GitHub.
.EXAMPLE
pwsh ./tools/publish-release.ps1 -Tag v1.2.3
.EXAMPLE
pwsh ./tools/publish-release.ps1 -Tag v1.2.3 -Draft -NotesFile ../release-notes.md
.EXAMPLE
pwsh ./tools/publish-release.ps1 -Tag v1.2.3 -Publish
#>
[CmdletBinding(DefaultParameterSetName='Check')]
param(
    [Parameter(Mandatory)][ValidatePattern('^v[0-9]+\.[0-9]+\.[0-9]+$')][string]$Tag,
    [Parameter(Mandatory, ParameterSetName='Draft')][switch]$Draft,
    [Parameter(Mandatory, ParameterSetName='Draft')][string]$NotesFile,
    [Parameter(Mandatory, ParameterSetName='Publish')][switch]$Publish,
    [string]$OutputRoot,
    [string]$BuildTools
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$repo = 'GwenMaxineStacy/DualTube'
$root = Split-Path -Parent $PSScriptRoot
$sha = git -C $root rev-parse --verify HEAD
$manifest = Join-Path $root 'history.json'
$history = Get-Content -LiteralPath $manifest -Raw -Encoding utf8 | ConvertFrom-Json
$mobile = $history | Where-Object package -CEQ 'io.github.gwenmaxinestacy.dualtube.mobile' | Select-Object -Last 1
if ($Tag -cne "v$($mobile.versionName)") { throw 'Tag does not match the latest history.json release.' }
if (!$OutputRoot) { $OutputRoot = Join-Path (Split-Path $root) 'online/DualTube' }
$dir = (Get-Item -LiteralPath (Join-Path $OutputRoot $sha)).FullName
if ($dir.StartsWith($root + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
    throw 'Choose a download directory outside the checkout.'
}
$zip = Join-Path $dir 'signed.zip'
# Older downloads kept the ZIP beside the extracted directory.
if (!(Test-Path -LiteralPath $zip)) { $zip = "$dir.zip" }
if (!$BuildTools) {
    if (!$env:ANDROID_HOME) { throw 'Set ANDROID_HOME or pass -BuildTools.' }
    $BuildTools = Join-Path $env:ANDROID_HOME 'build-tools/36.0.0'
}
$aapt = Join-Path $BuildTools $(if ($IsWindows) { 'aapt.exe' } else { 'aapt' })
$signer = Join-Path $BuildTools $(if ($IsWindows) { 'apksigner.bat' } else { 'apksigner' })
$certs = @{
    tv = '8afef92df88cd2b5c3fd26198d6af2dd564c7b92869f60fa8aa1e6bf6a2aa305'
    mobile = '26a9152509af3f8ce255464991ade4898d6c85676611c27add0a391c0793affe'
}

# The repository checker enforces version order, package IDs, version code,
# non-debuggable builds and the exact native ABIs for both clients.
foreach ($client in 'tv','mobile') {
    python -B (Join-Path $PSScriptRoot 'check_release.py') $client $dir --aapt $aapt
}
$files = [ordered]@{ 'history.json' = $manifest }
$archiveHash = (Get-FileHash -LiteralPath $zip).Hash
$archive = [IO.Compression.ZipFile]::OpenRead($zip)
try {
    if ($archive.Entries.Count -ne 3) { throw 'Unexpected signed ZIP contents.' }
    foreach ($suffix in 'tv','tv.beta','mobile.arm64-v8a') {
        $name = "io.github.gwenmaxinestacy.dualtube.$suffix.apk"
        $apk = Join-Path $dir $name
        $entry = $archive.GetEntry($name)
        if (!$entry) { throw "Missing $name in signed ZIP." }
        $stream = $entry.Open()
        try { $hash = (Get-FileHash -InputStream $stream).Hash } finally { $stream.Dispose() }
        if ((Get-FileHash -LiteralPath $apk).Hash -ne $hash) { throw "ZIP mismatch for $name." }
        $badging = & $aapt dump badging $apk
        if ($badging -cnotcontains "application-label:'DualTube'") { throw "Wrong label for $name." }
        $details = & $signer verify --print-certs $apk
        $fingerprints = @($details | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
        $client = $suffix.Split('.')[0]
        if ($fingerprints.Count -ne 1 -or $fingerprints[0] -ne "Signer #1 certificate SHA-256 digest: $($certs[$client])") {
            throw "Unexpected signer for $name."
        }
        $files[$name] = $apk
    }
} finally { $archive.Dispose() }
Write-Host "Local APK, signature and archive checks passed for $Tag ($sha)."
if (!$Draft -and !$Publish) { return }

# No draft, tag or asset changes before all provenance checks pass.
$info = & (Join-Path $PSScriptRoot 'online.ps1') -ArtifactInfo
if ($info.Commit -cne $sha -or $info.Digest -ne "sha256:$archiveHash") { throw 'Workflow artifact mismatch.' }
$api = "repos/$repo"
function Get-ReleaseData([string]$Path) {
    gh api --hostname github.com $Path | ConvertFrom-Json
}
function Assert-Draft($Release, [switch]$Complete) {
    if (!$Release.draft -or $Release.tag_name -cne $Tag -or $Release.target_commitish -cne $sha -or $Release.prerelease) {
        throw 'Expected a matching non-prerelease draft at this commit.'
    }
    $seen = @()
    foreach ($asset in $Release.assets) {
        $name = $asset.name
        if ($name -cnotin $files.Keys -or $name -cin $seen -or $asset.state -ne 'uploaded' -or
            $asset.size -ne (Get-Item -LiteralPath $files[$name]).Length -or
            $asset.digest -ne "sha256:$($hashes[$name])") { throw "Conflicting draft asset $name." }
        $seen += $name
    }
    if ($Complete -and $seen.Count -ne $files.Count) { throw 'Incomplete draft.' }
}

$encoding = [Console]::OutputEncoding
try {
    [Console]::OutputEncoding = [Text.UTF8Encoding]::new($false)
    $tags = gh api --hostname github.com "$api/tags?per_page=100" --paginate --jq '.[].name'
    if ($Tag -cin @($tags)) { throw "Tag $Tag already exists." }
    $pages = gh api --hostname github.com "$api/releases?per_page=100" --paginate --slurp | ConvertFrom-Json -NoEnumerate
    $matching = @(foreach ($page in $pages) { $page | Where-Object tag_name -CEQ $Tag })
    if ($matching.Count -gt 1) { throw "Multiple releases for $Tag." }
    $release = $matching[0]
    if ($release -and !$release.draft) { throw 'This release is already public.' }
    if ($Publish -and !$release) { throw 'Create and review the draft before publishing.' }

    $hashes = @{}
    $lines = foreach ($name in $files.Keys) {
        $hashes[$name] = (Get-FileHash -LiteralPath $files[$name]).Hash.ToLowerInvariant()
        "$($hashes[$name])  $name"
    }
    $sums = Join-Path $dir 'SHA256SUMS'
    $content = ($lines -join "`n") + "`n"
    if (!(Test-Path -LiteralPath $sums) -and $Draft) {
        [IO.File]::WriteAllText($sums, $content, [Text.UTF8Encoding]::new($false))
    }
    if ([IO.File]::ReadAllText($sums) -cne $content) { throw 'Local SHA256SUMS differs. Check the download.' }
    $files['SHA256SUMS'] = $sums
    $hashes['SHA256SUMS'] = (Get-FileHash -LiteralPath $sums).Hash

    if ($Draft) {
        if (!$release) {
            $notes = (Get-Item -LiteralPath $NotesFile).FullName
            if (!(Get-Content -LiteralPath $notes -Raw -Encoding utf8).Trim()) { throw 'Empty release notes.' }
            $release = gh api --hostname github.com "$api/releases" -X POST -F draft=true -f "tag_name=$Tag" -f "target_commitish=$sha" -f "name=DualTube $Tag" -F "body=@$notes" | ConvertFrom-Json
        }
        Assert-Draft $release
        foreach ($name in $files.Keys) {
            if ($name -cnotin @($release.assets.name)) {
                $target = "https://uploads.github.com/$api/releases/$($release.id)/assets?name=$name"
                $uploaded = gh api --hostname github.com $target -X POST -H 'Content-Type: application/octet-stream' --input $files[$name] | ConvertFrom-Json
                if ($uploaded.name -cne $name -or $uploaded.digest -ne "sha256:$($hashes[$name])") {
                    throw "Upload verification failed for $name."
                }
            }
        }
    }
    $url = "$api/releases/$($release.id)"
    $current = Get-ReleaseData $url
    Assert-Draft $current -Complete
    if ($Publish) {
        $published = gh api --hostname github.com $url -X PATCH -F draft=false -f make_latest=true | ConvertFrom-Json
        if ($published.draft -or $published.tag_name -cne $Tag) { throw 'Unexpected publication response.' }
        Write-Host $published.html_url
    } else {
        Write-Host "Verified five draft assets. Review $($current.html_url) before using -Publish."
    }
} finally { [Console]::OutputEncoding = $encoding }
