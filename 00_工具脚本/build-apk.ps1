param(
  [Parameter(Mandatory=$true)][string]$ProjectDir,
  [string]$OutApk,
  [string]$Name = "proj"
)

$ErrorActionPreference = "Stop"
$sdk  = Join-Path $env:LOCALAPPDATA "Android"
$tc   = Join-Path $sdk "toolchain"
$jdk  = Join-Path $tc "jdk\jdk-17.0.21.1+2"
$bt   = Join-Path $tc "build-tools-28\android-9"
$plat = Join-Path $tc "platform-28\android-9\android.jar"
$ks   = Join-Path $tc "debug.keystore"

$env:JAVA_HOME = $jdk
$env:PATH = (Join-Path $jdk "bin") + ";" + $env:PATH

if (-not (Test-Path $ks)) {
  & (Join-Path $jdk "bin\keytool.exe") -genkeypair -v -keystore $ks -storepass android -keypass android `
    -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
    -dname "CN=Android Debug,O=Android,C=US" | Out-Null
}

# aapt2 不支持中文路径：统一放到纯英文的暂存目录构建
$stage = Join-Path $sdk ("stage_" + $Name)
if (Test-Path $stage) { Remove-Item $stage -Recurse -Force }
New-Item -ItemType Directory -Force -Path $stage | Out-Null

Copy-Item (Join-Path $ProjectDir "AndroidManifest.xml") $stage
if (Test-Path (Join-Path $ProjectDir "src")) { Copy-Item (Join-Path $ProjectDir "src") (Join-Path $stage "src") -Recurse }
$hasRes = Test-Path (Join-Path $ProjectDir "res")
if ($hasRes) { Copy-Item (Join-Path $ProjectDir "res") (Join-Path $stage "res") -Recurse }
if (Test-Path (Join-Path $ProjectDir "assets")) { Copy-Item (Join-Path $ProjectDir "assets") (Join-Path $stage "assets") -Recurse }
$hasLibs = Test-Path (Join-Path $ProjectDir "libs")
if ($hasLibs) { Copy-Item (Join-Path $ProjectDir "libs") (Join-Path $stage "libs") -Recurse }

$build = Join-Path $stage "build"
New-Item -ItemType Directory -Force -Path $build | Out-Null
$genDir = Join-Path $build "gen"
New-Item -ItemType Directory -Force -Path $genDir | Out-Null

# 1) 资源
$resZip = Join-Path $build "res.zip"
if ($hasRes) {
  & (Join-Path $bt "aapt2.exe") compile --dir (Join-Path $stage "res") -o $resZip
  if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
}

# 2) link
$baseApk = Join-Path $build "base.apk"
$linkArgs = @("link","-o",$baseApk,"-I",$plat,"--manifest",(Join-Path $stage "AndroidManifest.xml"),"--java",$genDir,"--auto-add-overlay")
if ($hasRes) { $linkArgs += @("-R",$resZip) }
$assetsDir = Join-Path $stage "assets"
if (Test-Path $assetsDir) { $linkArgs += @("-A",$assetsDir) }
& (Join-Path $bt "aapt2.exe") @linkArgs
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

# 3) javac（源文件直接作为参数传入：@argfile 受 BOM/编码环境影响，容易踩坑）
$srcs = @()
if (Test-Path (Join-Path $stage "src")) { $srcs += (Get-ChildItem (Join-Path $stage "src") -Filter *.java -Recurse | ForEach-Object { $_.FullName }) }
$srcs += (Get-ChildItem $genDir -Filter *.java -Recurse | ForEach-Object { $_.FullName })
if ($srcs.Count -eq 0) { throw "no java sources" }
$classesDir = Join-Path $build "classes"
New-Item -ItemType Directory -Force -Path $classesDir | Out-Null
$cp = $plat
if ($hasLibs) { $cp = $cp + ";" + ((Get-ChildItem (Join-Path $stage "libs") -Filter *.jar | ForEach-Object { $_.FullName }) -join ";") }
& (Join-Path $jdk "bin\javac.exe") -encoding UTF-8 -nowarn -source 8 -target 8 -classpath $cp -d $classesDir @srcs
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

# 4) d8
$dexDir = Join-Path $build "dex"
New-Item -ItemType Directory -Force -Path $dexDir | Out-Null
$cls = (Get-ChildItem $classesDir -Filter *.class -Recurse | ForEach-Object { $_.FullName })
if ($hasLibs) { $cls += @(Get-ChildItem (Join-Path $stage "libs") -Filter *.jar | ForEach-Object { $_.FullName }) }
& (Join-Path $jdk "bin\java.exe") -Xmx1g -cp (Join-Path $bt "lib\d8.jar") com.android.tools.r8.D8 --min-api 21 --lib $plat --output $dexDir @($cls)
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }
if (-not (Test-Path (Join-Path $dexDir "classes.dex"))) { throw "d8 produced no classes.dex" }

# 5) 塞 dex
$unsigned = Join-Path $build "unsigned.apk"
Copy-Item $baseApk $unsigned
Push-Location $dexDir
& (Join-Path $jdk "bin\jar.exe") uf $unsigned "classes.dex"
Pop-Location
if ($LASTEXITCODE -ne 0) { throw "jar update failed" }

# 6) align + sign
$aligned = Join-Path $build "aligned.apk"
& (Join-Path $bt "zipalign.exe") -f 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if (-not $OutApk) { $OutApk = Join-Path $ProjectDir "app-release.apk" }
$outDir = Split-Path $OutApk -Parent
if (-not (Test-Path $outDir)) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }
& (Join-Path $jdk "bin\java.exe") -jar (Join-Path $bt "lib\apksigner.jar") sign --ks $ks --ks-pass pass:android --key-pass pass:android --out $OutApk $aligned
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

$size = (Get-Item $OutApk).Length
Write-Output "OK -> $OutApk ($([math]::Round($size/1024,1)) KB)"
