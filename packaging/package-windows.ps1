# Builds target\windows\semantic, a folder with semantic.exe and the Java runtime it needs. Copy the whole folder.
[CmdletBinding()]
param([string] $JavaHome = $env:JAVA_HOME)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$jar = Join-Path $root 'target\semantic.jar'
if (!(Test-Path $jar)) { throw 'Run mvn verify first.' }
$packager = Join-Path $JavaHome 'bin\jpackage.exe'
if (!(Test-Path $packager)) { throw "No jpackage in $JavaHome. Pass -JavaHome a JDK 25." }
$out = Join-Path $root 'target\windows'
if (Test-Path (Join-Path $out 'semantic')) { throw 'The package exists. Run mvn clean verify first.' }
$staging = New-Item -ItemType Directory -Force (Join-Path $root 'target\package-input')
Copy-Item $jar $staging
[xml] $pom = Get-Content -Raw (Join-Path $root 'pom.xml')
& $packager --type app-image --name semantic --app-version $pom.project.version --input $staging `
    --main-jar semantic.jar --win-console --dest $out `
    --add-modules 'java.base,java.desktop,java.logging,java.xml,jdk.unsupported' `
    --jlink-options '--strip-debug --no-header-files --no-man-pages --compress zip-6' `
    --java-options '--enable-native-access=ALL-UNNAMED' --java-options '-XX:TieredStopAtLevel=1' `
    --java-options '-XX:+UseSerialGC' --java-options '-Xshare:auto'
if ($LASTEXITCODE -ne 0) { throw "jpackage failed with exit code $LASTEXITCODE" }
Get-Item (Join-Path $out 'semantic\semantic.exe')
