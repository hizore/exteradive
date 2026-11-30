param([string] $AndroidSdk = $env:ANDROID_HOME)

$ErrorActionPreference = 'Stop'

# These builds only differ in native libraries. Catch stale code from either Gradle invocation.
function Get-DexHashes([string] $path) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($path)
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $entries = @($zip.Entries | Where-Object { $_.FullName -match '^classes\d*\.dex$' } | Sort-Object FullName)
        if (!$entries.Count) { throw "No application code in $path" }
        foreach ($entry in $entries) {
            $stream = $entry.Open()
            try { $entry.FullName + ':' + [BitConverter]::ToString($sha.ComputeHash($stream)) } finally { $stream.Dispose() }
        }
    } finally { $sha.Dispose(); $zip.Dispose() }
}

$oldTarget = $env:NATIVE_TARGET
Push-Location (Split-Path $PSScriptRoot -Parent)
try {
    if (!$AndroidSdk) {
        $sdk = Select-String -LiteralPath 'local.properties' -Pattern '^sdk\.dir\s*=\s*(.+)$' | Select-Object -First 1
        if (!$sdk) { throw 'Set ANDROID_HOME or pass -AndroidSdk.' }
        $AndroidSdk = $sdk.Matches[0].Groups[1].Value.Trim() -replace '\\([\\: ])', '$1'
    }
    $tools = Join-Path $AndroidSdk 'build-tools\36.0.0'
    $signer = (Get-Item (Join-Path $tools 'apksigner.bat')).FullName
    $aapt = (Get-Item (Join-Path $tools 'aapt.exe')).FullName
    $cert = '91cd07d11a2db66dfa5e44ec5f985152ab01a171ea029da77e86ebec1893acc9'
    $stage = New-Item -ItemType Directory -Force 'TMessagesProj/build/release-candidates'
    $release = 'TMessagesProj/build/outputs/apk/release'
    $candidates = foreach ($abi in 'arm64-v8a', 'armeabi-v7a') {
        $env:NATIVE_TARGET = $abi
        $log = Join-Path $stage.FullName "$abi.log"
        Write-Host "Building $abi (log: $log)"
        java -cp 'gradle/wrapper/gradle-wrapper.jar' org.gradle.wrapper.GradleWrapperMain `
            '-Dorg.gradle.jvmargs=-Xmx3500m -XX:MaxMetaspaceSize=768m' --console=plain :TMessagesProj:assembleRelease *> $log
        if ($LASTEXITCODE -ne 0) { Get-Content $log -Tail 45 | Out-Host; throw "Gradle failed for $abi" }

        $name = "exteradive-$abi.apk"
        $source = Join-Path $release $name
        $signature = & $signer verify --verbose --print-certs $source
        if ($LASTEXITCODE -ne 0 -or $signature -notcontains 'Verified using v2 scheme (APK Signature Scheme v2): true' -or
            $signature -notcontains "Signer #1 certificate SHA-256 digest: $cert") { throw "Invalid release signature: $name" }
        $manifest = & $aapt dump badging $source
        if ($LASTEXITCODE -ne 0 -or $manifest -notcontains "native-code: '$abi'") { throw "Invalid ABI: $name" }
        $pkg = $manifest | Select-String "^package: name='org\.divelite\.messenger' versionCode='(\d+)' versionName='([^']+)'"
        if (!$pkg) { throw "Unexpected package: $name" }
        $metadata = Get-Content -Raw -LiteralPath (Join-Path $release 'output-metadata.json') | ConvertFrom-Json
        $artifact = @($metadata.elements | Where-Object { $_.outputFile -ceq $name })
        if ($artifact.Count -ne 1 -or $artifact[0].versionCode -ne [int]$pkg.Matches[0].Groups[1].Value -or
            $artifact[0].versionName -cne $pkg.Matches[0].Groups[2].Value) { throw "APK does not match the Gradle output: $name" }

        # Gradle reuses the same output directory for the next ABI.
        $copy = Copy-Item -LiteralPath $source -Destination (Join-Path $stage.FullName $name) -PassThru
        [pscustomobject]@{ Name = $name; Source = $copy.FullName; Version = $pkg.Matches[0].Value;
            Hash = (Get-FileHash $copy.FullName).Hash; Dex = (Get-DexHashes $copy.FullName) -join ';' }
    }
    if (@($candidates.Version | Select-Object -Unique).Count -ne 1) { throw 'Release versions differ between ABIs.' }
    if ($candidates[0].Dex -ne $candidates[1].Dex) { throw 'Application code differs between ABIs. Rebuild both from the same sources.' }
    $dest = New-Item -ItemType Directory -Force 'APK'
    foreach ($candidate in $candidates) {
        $published = Copy-Item -LiteralPath $candidate.Source -Destination (Join-Path $dest.FullName $candidate.Name) -PassThru
        if ((Get-FileHash $published.FullName).Hash -ne $candidate.Hash) { throw "Copy failed: $published" }
        Write-Host "$($published.FullName) | $($candidate.Version) | SHA-256 $($candidate.Hash)"
    }
} finally {
    $env:NATIVE_TARGET = $oldTarget
    Pop-Location
}
