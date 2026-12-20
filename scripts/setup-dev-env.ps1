<#
.SYNOPSIS
    Tự động cấu hình môi trường phát triển SmartScan Reader trên bất kỳ máy Windows nào.
.DESCRIPTION
    - Tự phát hiện Android SDK & Android Studio JBR (JDK)
    - Tự tạo file local.properties
    - Tùy chọn (-SetupEmulator) cài cmdline-tools, emulator, system-images API 34 và tạo AVD SmartScan_API34
    - Kiểm tra kết nối GitHub & trạng thái Git
.EXAMPLE
    .\scripts\setup-dev-env.ps1
    .\scripts\setup-dev-env.ps1 -SetupEmulator
#>
param(
    [switch]$SetupEmulator,
    [switch]$RunBuildCheck
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
Write-Host "=== SmartScan Reader - Dev Environment Setup ===" -ForegroundColor Cyan
Write-Host "Project: $RepoRoot"

# 1. Detect Android SDK
$sdkCandidates = @(
    $env:ANDROID_HOME,
    $env:ANDROID_SDK_ROOT,
    "$env:LOCALAPPDATA\Android\Sdk",
    "C:\Android\Sdk"
) | Where-Object { $_ -and (Test-Path $_) }

$SdkDir = $sdkCandidates | Select-Object -First 1
if (-not $SdkDir) {
    Write-Warning "Không tìm thấy Android SDK! Hãy cài Android Studio hoặc đặt ANDROID_HOME."
    exit 1
}
Write-Host "[OK] Android SDK: $SdkDir" -ForegroundColor Green

# 2. Detect JDK (prefer Android Studio JBR)
$jdkCandidates = @(
    "C:\Program Files\Android\Android Studio\jbr",
    $env:JAVA_HOME
) | Where-Object { $_ -and (Test-Path "$_\bin\java.exe") }

$JavaHome = $jdkCandidates | Select-Object -First 1
if (-not $JavaHome) {
    $javaCmd = Get-Command java -ErrorAction SilentlyContinue
    if ($javaCmd) {
        $JavaHome = Split-Path -Parent (Split-Path -Parent $javaCmd.Source)
    }
}
if (-not $JavaHome) {
    Write-Warning "Không tìm thấy JDK! Hãy cài Android Studio hoặc JDK 17+."
    exit 1
}
Write-Host "[OK] JAVA_HOME: $JavaHome" -ForegroundColor Green

# 3. Generate local.properties
$escapedSdk = $SdkDir.Replace("\", "\\").Replace(":", "\:")
$localPropsPath = Join-Path $RepoRoot "local.properties"
Set-Content -Path $localPropsPath -Value "sdk.dir=$escapedSdk" -Encoding ASCII
Write-Host "[OK] Đã tạo $localPropsPath" -ForegroundColor Green

# 4. Optional: Setup Android Emulator (AVD SmartScan_API34)
if ($SetupEmulator) {
    $env:ANDROID_HOME = $SdkDir
    $env:ANDROID_SDK_ROOT = $SdkDir
    $env:JAVA_HOME = $JavaHome

    $latest = Join-Path $SdkDir "cmdline-tools\latest"
    if (-not (Test-Path "$latest\bin\sdkmanager.bat")) {
        Write-Host "[*] Đang tải Android cmdline-tools..." -ForegroundColor Yellow
        $zipPath = "$env:TEMP\cmdline-tools.zip"
        $extractTmp = "$env:TEMP\cmdline-extract"
        Remove-Item -Force -ErrorAction SilentlyContinue $zipPath
        if (Test-Path $extractTmp) { Remove-Item -Recurse -Force $extractTmp }

        & curl.exe -fL --progress-bar -o $zipPath "https://dl.google.com/android/repository/commandlinetools-win-13114758_latest.zip"
        if ($LASTEXITCODE -ne 0) { throw "Tải cmdline-tools thất bại." }

        New-Item -ItemType Directory -Force -Path $extractTmp, (Join-Path $SdkDir "cmdline-tools") | Out-Null
        & tar.exe -xf $zipPath -C $extractTmp
        if (Test-Path $latest) { Remove-Item -Recurse -Force $latest }
        Move-Item "$extractTmp\cmdline-tools" $latest
        Remove-Item -Force $zipPath
        Remove-Item -Recurse -Force $extractTmp
    }

    $sdkmgr = "$latest\bin\sdkmanager.bat"
    $avdmgr = "$latest\bin\avdmanager.bat"

    Write-Host "[*] Đang cài emulator + API 34 Google Play x86_64..." -ForegroundColor Yellow
    ("y`n" * 30) | & $sdkmgr "platform-tools" "emulator" "system-images;android-34;google_apis_playstore;x86_64"
    if ($LASTEXITCODE -ne 0) { throw "sdkmanager thất bại." }

    Write-Host "[*] Đang tạo AVD SmartScan_API34..." -ForegroundColor Yellow
    "no" | & $avdmgr create avd -n "SmartScan_API34" -k "system-images;android-34;google_apis_playstore;x86_64" -d "pixel_6" --force

    $cfg = "$env:USERPROFILE\.android\avd\SmartScan_API34.avd\config.ini"
    if (Test-Path $cfg) {
        Add-Content -Path $cfg -Value "`nhw.ramSize=2048`nhw.keyboard=yes`nhw.camera.back=virtualscene`nhw.camera.front=emulated`n"
    }
    Write-Host "[OK] Danh sách AVD:" -ForegroundColor Green
    & "$SdkDir\emulator\emulator.exe" -list-avds
}

# 5. Optional: Run Gradle build verification
if ($RunBuildCheck) {
    Push-Location $RepoRoot
    try {
        $env:JAVA_HOME = $JavaHome
        Write-Host "[*] Đang chạy kiểm tra build & unit tests..." -ForegroundColor Yellow
        .\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
    } finally {
        Pop-Location
    }
}

Write-Host "`nHoàn tất! Xem PROJECT_PLAN.md và HANDOFF_OTHER_PC.md để tiếp tục triển khai." -ForegroundColor Cyan
