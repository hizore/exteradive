param(
    [string] $AndroidSdk = $env:ANDROID_HOME,
    [string] $ExpectedVersionName,
    [int] $ExpectedVersionCode,
    [string] $GradleJvmArgs = '-Xmx9g -XX:MaxMetaspaceSize=2g -Dfile.encoding=UTF-8',
    [ValidateRange(1,64)] [int] $GradleWorkers = [Math]::Min(12, [Environment]::ProcessorCount),
    [switch] $Offline,
    [switch] $Profile,
    [switch] $NoDaemon,
    [switch] $AssetNames,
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
        $python = 'assets/chaquopy'
        $bridge = $zip.GetEntry("$python/bootstrap-native/$abi/java/chaquopy.so")
        $jniBridge = $zip.GetEntry("lib/$abi/libchaquopy_java.so")
        if (!$bridge -or !$jniBridge -or $bridge.Length -eq 0 -or $jniBridge.Length -eq 0 -or
            $libs -cnotcontains "lib/$abi/libpython3.11.so" -or
            ($zip.Entries.FullName -like "$python/bootstrap-native/*/*" | Where-Object { $_ -notlike "$python/bootstrap-native/$abi/*" })) {
            throw "Missing or unexpected Python runtime for $abi in $path"
        }
        foreach ($library in @($bridge, $jniBridge)) {
            $stream = $library.Open()
            try { $hash = [BitConverter]::ToString($sha.ComputeHash($stream)).Replace('-', '') } finally { $stream.Dispose() }
            $expected = Get-FileHash -LiteralPath "TMessagesProj/build/chaquopy/runtime/$abi/$($library.Name)"
            if ($hash -ne $expected.Hash) { throw "Patched Chaquopy $($library.Name) is not packaged for $abi" }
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
$temporaryApks = [Collections.Generic.List[string]]::new()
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
    $dest = Get-Item -LiteralPath $OutputDirectory
    if (!$dest.PSIsContainer) { throw 'OutputDirectory must be an existing directory.' }
    $release = 'TMessagesProj/build/outputs/apk/release'
    $runId = [guid]::NewGuid().ToString('N')
    # Keep the compiler JVM warm by default, or release its memory after this build.
    $daemonMode = if ($NoDaemon) { '--no-daemon' } else { '--daemon' }
    # Chaquopy 17 accesses Project during its generated task actions.
    $gradleOptions = @($daemonMode, '--console=plain', "--max-workers=$GradleWorkers", '--no-configuration-cache')
    $launcherOptions = @()
    if ($NoDaemon) { $launcherOptions = @('-Xms32m', '-Xmx256m', '-XX:+UseSerialGC', '-XX:ActiveProcessorCount=2') }
    if ($Offline) { $gradleOptions += '--offline' }
    if ($Profile) { $gradleOptions += '--profile' }
    $gradleTimer = [Diagnostics.Stopwatch]::StartNew()
    $candidates = foreach ($abi in 'arm64-v8a', 'armeabi-v7a') {
        $env:NATIVE_TARGET = $abi
        $log = Join-Path ([IO.Path]::GetTempPath()) "exteradive-$runId-$abi.log"
        Write-Host "Building $abi (log: $log)"
        java @launcherOptions -cp 'gradle/wrapper/gradle-wrapper.jar' org.gradle.wrapper.GradleWrapperMain `
            "-Dorg.gradle.jvmargs=$GradleJvmArgs" '-Pkotlin.daemon.jvmargs=-Xmx3g' `
            @gradleOptions :TMessagesProj:assembleRelease *> $log
        if ($LASTEXITCODE -ne 0) {
            Get-Content -LiteralPath $log -Tail 45 | Out-Host
            throw "Gradle failed to build $abi"
        }
        $metadata = Get-Content -Raw -LiteralPath (Join-Path $release 'output-metadata.json') | ConvertFrom-Json
        if (@($metadata.elements).Count -ne 1) { throw "Expected one standalone Gradle APK output for $abi" }
        $name = "exteradive-$abi.apk"
        $source = (Get-Item -LiteralPath (Join-Path $release $name)).FullName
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
        $code = [int]$pkg.Matches[0].Groups[1].Value
        $version = $pkg.Matches[0].Groups[2].Value
        if ($artifact.Count -ne 1 -or $artifact[0].versionCode -ne $code -or
            $artifact[0].versionName -cne $version -or
            $artifact[0].filters.Count -ne 0) { throw "APK does not match the Gradle output: $name" }
        Assert-ApkStringResources $source $aapt2 'TMessagesProj/build/intermediates/runtime_symbol_list/release/processReleaseResources/R.txt'

        $dex = (Get-VerifiedDexHashes $source $abi) -join ';'
        $hash = (Get-FileHash -LiteralPath $source).Hash
        # The second assemble may replace the contents of the Gradle output directory.
        $temp = Join-Path $dest.FullName ".exteradive-$runId-$abi.tmp"
        $temporaryApks.Add($temp)
        [IO.File]::Copy($source, $temp, $false)
        if ((Get-FileHash -LiteralPath $temp).Hash -ne $hash) { throw "Copy failed: $temp" }
        $filename = if ($AssetNames) { $name } else { "exteradive-$version-$code-$abi.apk" }
        [pscustomobject]@{ Path = Join-Path $dest.FullName $filename; Source = $temp;
            Version = $pkg.Matches[0].Value; Hash = $hash; Dex = $dex }
    }
    $gradleTimer.Stop()
    Write-Host ('Release check wall time: {0:m\:ss\.fff}' -f $gradleTimer.Elapsed)
    if (@($candidates.Version | Select-Object -Unique).Count -ne 1) { throw 'Release versions differ between ABIs.' }
    if ($candidates[0].Dex -ne $candidates[1].Dex) { throw 'Application code differs between ABIs. Rebuild both from the same sources.' }
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate.Path) { throw "Refusing to replace $($candidate.Path)" }
    }
    foreach ($candidate in $candidates) {
        [IO.File]::Move($candidate.Source, $candidate.Path)
        Write-Host "$($candidate.Path) | $($candidate.Version) | SHA-256 $($candidate.Hash)"
    }
} finally {
    foreach ($temp in $temporaryApks) {
        if ([IO.File]::Exists($temp)) { Remove-Item -LiteralPath $temp -ErrorAction SilentlyContinue }
    }
    $env:NATIVE_TARGET = $oldTarget
    Pop-Location
}
