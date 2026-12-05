param(
    [string] $AndroidSdk = $env:ANDROID_HOME,
    [string] $ExpectedVersionName,
    [int] $ExpectedVersionCode,
    [string] $GradleJvmArgs = '-Xmx9g -XX:MaxMetaspaceSize=2g -Dfile.encoding=UTF-8',
    [ValidateRange(1,64)] [int] $GradleWorkers = [Math]::Min(12, [Environment]::ProcessorCount),
    [switch] $Offline,
    [switch] $Profile,
    [switch] $NoDaemon,
    [string] $OutputDirectory = 'APK'
)

$ErrorActionPreference = 'Stop'

# Both ABI outputs must carry the same application code.
function Get-VerifiedDexHashes([string] $path, [string] $abi) {
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($path)
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        $libs = @($zip.Entries.FullName | Where-Object { $_ -like 'lib/*/*.so' })
        if (!($libs -match "^lib/$abi/libtmessages\.\d+\.so$") -or
            ($libs -notlike "lib/$abi/*") -or ($libs -like '*/libtwidget.so')) {
            throw "Unexpected native libraries in $path for $abi"
        }
        $lottie = $zip.GetEntry('assets/lottie_meta.bin')
        if (!$lottie -or $lottie.Length -eq 0 -or $lottie.Length % 8 -ne 0) {
            throw "Missing or invalid Lottie resource metadata in $path"
        }
        $entries = @($zip.Entries | Where-Object { $_.FullName -match '^classes\d*\.dex$' } | Sort-Object FullName)
        if (!$entries.Count) { throw "No application code in $path" }
        foreach ($entry in $entries) {
            $stream = $entry.Open()
            try { $entry.FullName + ':' + [BitConverter]::ToString($sha.ComputeHash($stream)) } finally { $stream.Dispose() }
        }
    } finally { $sha.Dispose(); $zip.Dispose() }
}

# LocaleController uses Android resource entry names to look up cloud strings.
# Compare against the IDs used by the code, not just the shrunk resource table itself.
function Assert-ApkStringResources([string] $path, [string] $aapt2, [string] $symbolList) {
    $packaged = @{}
    & $aapt2 dump resources --no-values $path | ForEach-Object {
        if ($_ -match '^\s+resource (0x7f[0-9a-f]{6}) string/(\S+)') {
            $packaged[$Matches[1]] = $Matches[2]
        }
    }
    if ($LASTEXITCODE -ne 0) { throw "Cannot read resource table: $path" }

    $count = 0
    $missing = @(foreach ($line in Get-Content -LiteralPath $symbolList) {
        if ($line -match '^int string (\S+) (0x7f[0-9a-f]{6})$') {
            $count++
            $name, $id = $Matches[1], $Matches[2]
            # Android names can contain periods; R.txt uses Java field names.
            if (($packaged[$id] -replace '\.', '_') -cne $name) { "$name ($id)" }
        }
    })
    if (!$count) { throw "No compiled string IDs in $symbolList" }
    if ($missing.Count) {
        $examples = ($missing | Select-Object -First 5) -join ', '
        throw "$path has $($missing.Count) missing or mismatched string resources out of $count (including $examples)"
    }
    Write-Host "Verified $count Android string resources in $(Split-Path -Leaf $path)"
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
    $aapt2 = (Get-Item (Join-Path $tools 'aapt2.exe')).FullName
    $cert = '91cd07d11a2db66dfa5e44ec5f985152ab01a171ea029da77e86ebec1893acc9'
    $stage = New-Item -ItemType Directory -Force 'TMessagesProj/build/release-candidates'
    $release = 'TMessagesProj/build/outputs/apk/release'
    $env:NATIVE_TARGET = 'split'
    $log = Join-Path $stage.FullName 'split-release.log'
    Write-Host "Building both ARM APKs in one Gradle invocation (log: $log)"
    # Keep the compiler JVM warm by default, or release its memory after this build.
    $daemonMode = if ($NoDaemon) { '--no-daemon' } else { '--daemon' }
    $gradleOptions = @($daemonMode, '--console=plain', "--max-workers=$GradleWorkers", '--configuration-cache', '--configuration-cache-problems=fail')
    $launcherOptions = @()
    if ($NoDaemon) { $launcherOptions = @('-Xms32m', '-Xmx256m', '-XX:+UseSerialGC', '-XX:ActiveProcessorCount=2') }
    if ($Offline) { $gradleOptions += '--offline' }
    if ($Profile) { $gradleOptions += '--profile' }
    $gradleTimer = [Diagnostics.Stopwatch]::StartNew()
    java @launcherOptions -cp 'gradle/wrapper/gradle-wrapper.jar' org.gradle.wrapper.GradleWrapperMain `
        "-Dorg.gradle.jvmargs=$GradleJvmArgs" '-Pkotlin.daemon.jvmargs=-Xmx3g' `
        @gradleOptions :TMessagesProj:assembleRelease *> $log
    if ($LASTEXITCODE -ne 0) { Get-Content $log -Tail 45 | Out-Host; throw 'Gradle failed to build the release APKs' }
    $gradleTimer.Stop()
    Write-Host ('Gradle wall time: {0:m\:ss\.fff}' -f $gradleTimer.Elapsed)

    $metadata = Get-Content -Raw -LiteralPath (Join-Path $release 'output-metadata.json') | ConvertFrom-Json
    if (@($metadata.elements).Count -ne 2) { throw 'Expected exactly two Gradle APK outputs' }
    $candidates = foreach ($abi in 'arm64-v8a', 'armeabi-v7a') {
        $name = "exteradive-$abi.apk"
        $source = Join-Path $release $name
        $signature = & $signer verify --verbose --print-certs $source
        if ($LASTEXITCODE -ne 0 -or $signature -notcontains 'Verified using v2 scheme (APK Signature Scheme v2): true' -or
            $signature -notcontains "Signer #1 certificate SHA-256 digest: $cert") { throw "Invalid release signature: $name" }
        $manifest = & $aapt dump badging $source
        if ($LASTEXITCODE -ne 0 -or $manifest -notcontains "native-code: '$abi'") { throw "Invalid ABI: $name" }
        $pkg = $manifest | Select-String "^package: name='org\.divelite\.messenger' versionCode='(\d+)' versionName='([^']+)'"
        if (!$pkg) { throw "Unexpected package: $name" }
        $manifestTree = & $aapt dump xmltree $source AndroidManifest.xml
        if ($LASTEXITCODE -ne 0 -or ($manifestTree -match '^\s*A:\s+(split=|android:isSplitRequired.*0xffffffff)')) {
            throw "Not a standalone APK: $name"
        }
        if (($ExpectedVersionCode -and [int]$pkg.Matches[0].Groups[1].Value -ne $ExpectedVersionCode) -or
            ($ExpectedVersionName -and $pkg.Matches[0].Groups[2].Value -cne $ExpectedVersionName)) {
            throw "Unexpected version: $($pkg.Matches[0].Value)"
        }
        $artifact = @($metadata.elements | Where-Object { $_.outputFile -ceq $name })
        if ($artifact.Count -ne 1 -or $artifact[0].versionCode -ne [int]$pkg.Matches[0].Groups[1].Value -or
            $artifact[0].versionName -cne $pkg.Matches[0].Groups[2].Value -or
            @($artifact[0].filters).Count -ne 1 -or $artifact[0].filters[0].filterType -cne 'ABI' -or
            $artifact[0].filters[0].value -cne $abi) { throw "APK does not match the Gradle output: $name" }
        Assert-ApkStringResources $source $aapt2 'TMessagesProj/build/intermediates/runtime_symbol_list/release/processReleaseResources/R.txt'

        [pscustomobject]@{ Name = $name; Source = $source; Version = $pkg.Matches[0].Value;
            Hash = (Get-FileHash $source).Hash; Dex = (Get-VerifiedDexHashes $source $abi) -join ';' }
    }
    if (@($candidates.Version | Select-Object -Unique).Count -ne 1) { throw 'Release versions differ between ABIs.' }
    if ($candidates[0].Dex -ne $candidates[1].Dex) { throw 'Application code differs between ABIs. Rebuild both from the same sources.' }
    $dest = New-Item -ItemType Directory -Force $OutputDirectory
    foreach ($candidate in $candidates) {
        $published = Copy-Item -LiteralPath $candidate.Source -Destination (Join-Path $dest.FullName $candidate.Name) -PassThru
        if ((Get-FileHash $published.FullName).Hash -ne $candidate.Hash) { throw "Copy failed: $published" }
        Write-Host "$($published.FullName) | $($candidate.Version) | SHA-256 $($candidate.Hash)"
    }
} finally {
    $env:NATIVE_TARGET = $oldTarget
    Pop-Location
}
