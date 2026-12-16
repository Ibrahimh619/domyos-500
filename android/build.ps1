# Compile l'appli de test Android sans Gradle : .\build.ps1  ->  build\DomyosTest.apk
$ErrorActionPreference = "Continue"  # les erreurs sont détectées par code de sortie
Set-Location $PSScriptRoot
# d8 34.0.0 plante sur les .class produits par javac 21 : on compile avec le JDK 17
$javac = "C:\Program Files\Java\jdk-17\bin\javac.exe"
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\34.0.0"
$jar = "$sdk\platforms\android-34\android.jar"

function Invoke-Step($exe) { & $exe @args; if ($LASTEXITCODE) { throw "Échec : $exe $args" } }

Remove-Item -Recurse -Force build -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force build\classes, build\dex, build\test | Out-Null

# 1. Tests du protocole (Java pur, sans Android)
Invoke-Step javac -encoding UTF-8 -d build\test src\fr\domyos\test\Protocol.java src\fr\domyos\test\Program.java test\ProtocolTest.java test\ProgramTest.java
Invoke-Step java -cp build\test ProtocolTest
Invoke-Step java "-Dfile.encoding=UTF-8" -cp build\test ProgramTest

# 2. Compilation de l'appli
$src = Get-ChildItem -Recurse src -Filter *.java | ForEach-Object FullName
Invoke-Step $javac -encoding UTF-8 -source 8 -target 8 '-Xlint:-options' -bootclasspath "$jar;$bt\core-lambda-stubs.jar" -d build\classes @src
$classes = Get-ChildItem -Recurse build\classes -Filter *.class | ForEach-Object FullName
Invoke-Step "$bt\d8.bat" --lib $jar --min-api 26 --output build\dex @classes

# 3. Paquet, alignement, signature (clé de debug locale)
$version = (Get-Content version.txt -TotalCount 1).Trim()  # numéro de version, augmenté par publier.ps1
Invoke-Step "$bt\aapt2.exe" link --manifest AndroidManifest.xml -I $jar --version-code $version --version-name $version -o build\base.apk
Push-Location build\dex; Invoke-Step "$bt\aapt.exe" add ..\base.apk classes.dex | Out-Null; Pop-Location
Invoke-Step "$bt\zipalign.exe" -f 4 build\base.apk build\aligned.apk
if (-not (Test-Path debug.keystore)) {
    Invoke-Step keytool -genkeypair -keystore debug.keystore -storepass android -keypass android `
        -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Domyos Test"
}
Invoke-Step "$bt\apksigner.bat" sign --ks debug.keystore --ks-pass pass:android --out build\DomyosTest.apk build\aligned.apk
Write-Host "APK version $version prête : $PSScriptRoot\build\DomyosTest.apk"
