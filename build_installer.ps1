$ErrorActionPreference = "Stop"

$root = $PSScriptRoot
$csprojPath = Join-Path $root "BranchMacro.csproj"
$issPath = Join-Path $root "installer.iss"
$publishDir = Join-Path $root "publish"
$setupExe = Join-Path $publishDir "BranchMacro-Setup.exe"

[xml]$csproj = Get-Content $csprojPath -Encoding UTF8
$version = $csproj.Project.PropertyGroup.Version
if ([string]::IsNullOrWhiteSpace($version)) {
    throw "BranchMacro.csproj から <Version> を取得できませんでした。"
}
Write-Host "Building BranchMacro installer v$version..."

Write-Host "[1/2] Publishing Windows executable..."
& dotnet publish $csprojPath -c Release -nologo -o $publishDir
if ($LASTEXITCODE -ne 0) {
    throw "dotnet publish failed with exit code $LASTEXITCODE"
}

Write-Host "[2/2] Compiling Inno Setup installer..."
$candidates = @(
    (Join-Path $env:LOCALAPPDATA "Programs\Inno Setup 6\ISCC.exe"),
    "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe",
    "$env:ProgramFiles\Inno Setup 6\ISCC.exe"
)
$iscc = $candidates | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) {
    $cmd = Get-Command iscc -ErrorAction SilentlyContinue
    if ($cmd) { $iscc = $cmd.Source }
}
if (-not $iscc) {
    throw "ISCC.exe (Inno Setup 6) が見つかりませんでした。"
}

& $iscc "/DMyAppVersion=$version" $issPath
if ($LASTEXITCODE -ne 0) {
    throw "ISCC failed with exit code $LASTEXITCODE"
}

if (-not (Test-Path $setupExe)) {
    throw "インストーラが見つかりません: $setupExe"
}
$sizeMB = [math]::Round((Get-Item $setupExe).Length / 1MB, 2)
Write-Host "Installer built successfully: $setupExe ($sizeMB MB)"
