# Run only after verifying the owner's Telegram identity and explicit publication consent.
[CmdletBinding(DefaultParameterSetName = 'Add')]
param(
    [Parameter(Mandatory)][ValidatePattern('^[1-9][0-9]{0,18}$')][string]$VerifiedUserId,
    [Parameter(Mandatory, ParameterSetName = 'Add')][string]$ExportFile,
    [Parameter(Mandatory, ParameterSetName = 'Remove')][switch]$Remove
)

$ErrorActionPreference = 'Stop'
$env:GH_PROMPT_DISABLED = '1'
$source = 'hizore/exteradive-profile-gradients'
$delivery = 'hizore/exteradive-profile-catalog'
$endpoint = "repos/$source/contents/gradients.json"
if ((gh api "repos/$source" --jq .private) -cne 'true' -or $LASTEXITCODE -ne 0) {
    throw 'The source repository must remain private.'
}
$document = gh api --method GET $endpoint -f ref=main
if ($LASTEXITCODE -ne 0) { throw 'Could not read the private catalog.' }
$file = $document | ConvertFrom-Json
if ($file.path -cne 'gradients.json' -or $file.encoding -cne 'base64' -or $file.sha -cnotmatch '^[0-9a-f]{40}$') {
    throw 'Unexpected private catalog metadata.'
}

$root = Join-Path ([IO.Path]::GetTempPath()) ('exteradive-gradients-' + [guid]::NewGuid().ToString('N'))
[IO.Directory]::CreateDirectory($root) | Out-Null
$current = Join-Path $root 'current.json'
$next = Join-Path $root 'next.json'
try {
    $previous = [Convert]::FromBase64String($file.content)
    [IO.File]::WriteAllBytes($current, $previous)
    $validator = Join-Path $PSScriptRoot 'catalog.py'
    if ($Remove) {
        python -I $validator remove $current $next --verified-user-id $VerifiedUserId
    } else {
        python -I $validator add $current $next --verified-user-id $VerifiedUserId --export $ExportFile
    }
    if ($LASTEXITCODE -ne 0) { throw 'The update did not pass catalog validation.' }
    $content = [Convert]::ToBase64String([IO.File]::ReadAllBytes($next))
    if ($content -cne [Convert]::ToBase64String($previous)) {
        @{ branch = 'main'; sha = $file.sha; message = 'Update the opt-in gradient catalog'; content = $content } |
            ConvertTo-Json -Compress | gh api --method PUT $endpoint --input - --jq .commit.sha
        if ($LASTEXITCODE -ne 0) { throw 'The private catalog could not be updated; check for concurrent edits.' }
    }
    gh workflow run publish-pages.yml -R $delivery --ref main
    if ($LASTEXITCODE -ne 0) { throw 'Saved privately, but could not trigger the Pages deployment.' }
} finally {
    foreach ($path in $current, $next) { if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path } }
    Remove-Item -LiteralPath $root
}
