$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $MyInvocation.MyCommand.Path
$jdkPath = Join-Path $projectRoot '.build-tools\jdk-17'
$sdkPath = Join-Path $projectRoot '.android-sdk'
$signingPath = Join-Path $projectRoot 'keystore.properties'
$wrapperPath = Join-Path $projectRoot 'gradlew.bat'

if (-not (Test-Path (Join-Path $jdkPath 'bin\java.exe'))) {
    throw 'JDK 17 was not found in .build-tools\jdk-17.'
}
if (-not (Test-Path (Join-Path $sdkPath 'platforms\android-36\android.jar'))) {
    throw 'Android SDK Platform 36 is missing. Install platforms;android-36 in the project SDK folder.'
}
if (-not (Test-Path $signingPath)) {
    throw "Copy keystore.properties.example to keystore.properties and fill in your upload key details."
}

$properties = Get-Content -LiteralPath $signingPath -Raw | ConvertFrom-StringData
foreach ($field in @('storeFile', 'storePassword', 'keyAlias', 'keyPassword')) {
    if (-not $properties.ContainsKey($field) -or [string]::IsNullOrWhiteSpace($properties[$field]) -or $properties[$field] -eq 'CHANGE_ME') {
        throw "Complete the '$field' value in keystore.properties."
    }
}
$keystorePath = Join-Path $projectRoot $properties['storeFile']
if (-not (Test-Path $keystorePath)) {
    throw "Upload keystore not found: $keystorePath"
}

$env:JAVA_HOME = $jdkPath
$env:GRADLE_USER_HOME = Join-Path $projectRoot '.gradle-user'
$localProperties = Join-Path $projectRoot 'local.properties'
if (-not (Test-Path $localProperties)) {
    $sdkPathForGradle = $sdkPath.Replace('\', '/')
    Set-Content -LiteralPath $localProperties -Value "sdk.dir=$sdkPathForGradle" -Encoding ASCII
}

Push-Location $projectRoot
try {
    & $wrapperPath bundlePlayRelease --no-daemon
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle failed with exit code $LASTEXITCODE."
    }
} finally {
    Pop-Location
}

Write-Output (Join-Path $projectRoot 'app\build\outputs\bundle\playRelease\app-play-release.aab')
