$ErrorActionPreference = "Stop"

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { Join-Path $env:LOCALAPPDATA "Android\Sdk" }
$buildTools = Join-Path $sdk "build-tools\36.0.0"
$platformJar = Join-Path $sdk "platforms\android-35\android.jar"

$aapt2 = Join-Path $buildTools "aapt2.exe"
$d8 = Join-Path $buildTools "d8.bat"
$zipalign = Join-Path $buildTools "zipalign.exe"
$apksigner = Join-Path $buildTools "apksigner.bat"

$build = Join-Path $root "build"
$gen = Join-Path $build "gen"
$obj = Join-Path $build "obj"
$dex = Join-Path $build "dex"
$resZip = Join-Path $build "res.zip"
$unaligned = Join-Path $build "BranchMacro-unaligned.apk"
$aligned = Join-Path $build "BranchMacro-aligned.apk"
$outApk = Join-Path $root "BranchMacro.apk"
$keystore = Join-Path $root "debug.keystore"

if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Path $gen, $obj, $dex | Out-Null

Write-Host "[1/5] Compiling resources..."
& $aapt2 compile --dir (Join-Path $root "res") -o $resZip
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& $aapt2 link -o $unaligned `
    -I $platformJar `
    --manifest (Join-Path $root "AndroidManifest.xml") `
    --java $gen `
    --min-sdk-version 24 `
    --target-sdk-version 35 `
    $resZip
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[2/5] Compiling Java..."
$javaFiles = @(Get-ChildItem -Path (Join-Path $root "src"), $gen -Recurse -Filter "*.java" | Select-Object -ExpandProperty FullName)
& javac --release 11 -encoding UTF-8 -classpath $platformJar -d $obj @javaFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[3/5] Converting bytecode to DEX..."
$classFiles = @(Get-ChildItem -Path $obj -Recurse -Filter "*.class" | Select-Object -ExpandProperty FullName)
& $d8 --min-api 24 --lib $platformJar --output $dex @classFiles
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[4/5] Packaging and aligning APK..."
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unaligned, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $dex "classes.dex"), "classes.dex") | Out-Null
} finally {
    $zip.Dispose()
}

& $zipalign -f -p 4 $unaligned $aligned
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "[5/5] Signing APK..."
if (-not (Test-Path $keystore)) {
    $keytool = Get-ChildItem "C:\Program Files\Java" -Recurse -Filter "keytool.exe" -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName
    if (-not $keytool) { $keytool = "keytool" }
    & $keytool -genkeypair -keystore $keystore -storepass android -alias androiddebugkey -keypass android `
        -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=BranchMacro,O=Android,C=JP"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
}

& $apksigner sign --ks $keystore --ks-pass pass:android --key-pass pass:android --out $outApk $aligned
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

& $apksigner verify --verbose $outApk
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

Write-Host "APK built successfully: $outApk"
