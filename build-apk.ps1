param(
    [string]$ReleaseName = "EchoFlow-v0.2.apk",
    [switch]$Online
)

$ErrorActionPreference = "Stop"
$realRoot = Split-Path -Parent $PSScriptRoot

# Pick first free ASCII drive letter for Gradle/JDK/aapt2 compatibility
$drive = $null
foreach ($letter in @('X', 'Y', 'Z', 'W', 'V')) {
    if (-not (Test-Path "${letter}:\")) {
        $drive = "${letter}:"
        break
    }
}
if (-not $drive) {
    throw "No free drive letter found among X, Y, Z, W, V."
}

$localPropsPath = Join-Path $realRoot "EchoFlow\local.properties"
$originalLocalProps = if (Test-Path $localPropsPath) { Get-Content -Raw -Path $localPropsPath } else { "" }

# Encoding-safe Chinese folder & latest APK name: "手机安装包" / "EchoFlow-最新版.apk"
$exportFolderName = [string]::new([char[]]@(0x624B, 0x673A, 0x5B89, 0x88C5, 0x5305))
$latestApkName = "EchoFlow-" + [string]::new([char[]]@(0x6700, 0x65B0, 0x7248)) + ".apk"

try {
    subst $drive $realRoot
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to run subst $drive $realRoot"
    }

    # Temporarily point local.properties to the ASCII virtual drive (escape colon for Java .properties)
    $escapedDrive = $drive.Replace(":", "\:")
    Set-Content -Path $localPropsPath -Value "sdk.dir=$escapedDrive\\android-toolchain\\android-sdk`n" -Encoding ASCII

    $env:JAVA_HOME = "$drive\android-toolchain\jdk-17\jdk-17.0.21.1+2"
    $env:ANDROID_HOME = "$drive\android-toolchain\android-sdk"
    $env:GRADLE_USER_HOME = "$drive\android-toolchain\gradle-home"
    $gradle = "$drive\android-toolchain\gradle\gradle-8.10.2\bin\gradle.bat"

    Push-Location "$drive\EchoFlow"
    try {
        if ($Online) {
            & $gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon
        } else {
            & $gradle :app:testDebugUnitTest :app:assembleDebug --no-daemon --offline
        }
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }

    $apkSrc = "$drive\EchoFlow\app\build\outputs\apk\debug\app-debug.apk"
    $releaseDir = "$drive\EchoFlow\releases"
    New-Item -ItemType Directory -Force -Path $releaseDir | Out-Null
    Copy-Item -Force -Path $apkSrc -Destination (Join-Path $releaseDir $ReleaseName)

    $exportDir = Join-Path $realRoot $exportFolderName
    New-Item -ItemType Directory -Force -Path $exportDir | Out-Null
    Copy-Item -Force -Path $apkSrc -Destination (Join-Path $exportDir $ReleaseName)
    Copy-Item -Force -Path $apkSrc -Destination (Join-Path $exportDir $latestApkName)

    Get-Item (Join-Path $exportDir $ReleaseName), (Join-Path $exportDir $latestApkName) |
        Select-Object FullName, @{N='SizeMB';E={[math]::Round($_.Length/1MB,2)}}, LastWriteTime
} finally {
    if ($originalLocalProps) {
        Set-Content -Path $localPropsPath -Value $originalLocalProps -NoNewline -Encoding ASCII
    }
    if (Test-Path "$drive\") {
        subst $drive /D | Out-Null
    }
}
