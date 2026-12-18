# Builds target\native\semantic.exe with GraalVM Native Image. Needs GraalVM 25 and the MSVC build tools.
[CmdletBinding()]
param([string] $GraalHome = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $root 'target\semantic.jar'
$builder = Join-Path $GraalHome 'bin\native-image.cmd'
if (!(Test-Path $jar)) { throw 'Run mvn verify first.' }
if (!(Test-Path $builder)) { throw "No native-image in $GraalHome. Pass -GraalHome." }
$out = New-Item -ItemType Directory -Force (Join-Path $root 'target\native')
& $builder '--no-fallback' '--enable-native-access=ALL-UNNAMED' '-H:+ForeignAPISupport' '-H:+UnlockExperimentalVMOptions' `
    '-H:+AddAllCharsets' '-march=compatibility' '-jar' $jar '-o' (Join-Path $out 'semantic')
if ($LASTEXITCODE -ne 0) { throw "native-image failed with exit code $LASTEXITCODE" }
Get-Item (Join-Path $out 'semantic.exe')
