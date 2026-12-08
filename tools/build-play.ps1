# Baut die Fassung fuer Google Play als App-Bundle (Bauart play: ohne Updates in der App, ohne Erlaubnis zum Installieren von Paketen),
# signiert mit dem Upload-Schluessel aus tools\make-play-key.ps1, prueft es und legt es als dist\Jellycloud-Play-<Version>.aab ab.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-play.ps1
# Fragt nach dem Passwort des Schluessels (es geht nur an diesen einen Gradle-Aufruf). Ist JC_PLAY_KEY_PASSWORD schon gesetzt, fragt es nicht.
# Hochladen in die Play Console macht der Nutzer selbst.
param([string]$Keystore = (Join-Path $env:USERPROFILE '.jellycloud\play-upload.jks'), [string]$OutDir)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
if (-not $OutDir) { $OutDir = Join-Path $Root 'dist' }
$tools = Join-Path $env:LOCALAPPDATA 'jc-android'
$env:JAVA_HOME = Join-Path $tools 'jdk'
$env:ANDROID_HOME = Join-Path $tools 'sdk'
$env:PATH = "$tools\jdk\bin;$tools\node;C:\Windows\system32;C:\Windows"
if (-not (Test-Path -LiteralPath $Keystore)) { throw "Kein Upload-Schluessel unter $Keystore - zuerst tools\make-play-key.ps1" }
$version = (Get-Content -Raw -Encoding UTF8 (Join-Path $Root 'package.json') | ConvertFrom-Json).version

$asked = -not $env:JC_PLAY_KEY_PASSWORD
if ($asked) {
    $secure = Read-Host 'Passwort des Upload-Schluessels' -AsSecureString
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { $env:JC_PLAY_KEY_PASSWORD = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}
$env:JC_PLAY_KEYSTORE = $Keystore
$ErrorActionPreference = 'Continue'
try {
    Push-Location (Join-Path $Root 'android')
    & .\gradlew.bat ':app:bundlePlay' --no-daemon -q 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -notmatch 'SDK processing|SDK XML version|released at different times' }
    $code = $LASTEXITCODE
    Pop-Location
} finally {
    if ($asked) { Remove-Item Env:JC_PLAY_KEY_PASSWORD -ErrorAction SilentlyContinue }
    Remove-Item Env:JC_PLAY_KEYSTORE -ErrorAction SilentlyContinue
}
$ErrorActionPreference = 'Stop'
if ($code -ne 0) { "Bau fehlgeschlagen (Exit $code)"; exit $code }

$aab = Join-Path $Root 'android\app\build\outputs\bundle\play\app-play.aab'
if (-not (Test-Path -LiteralPath $aab)) { throw "Kein App-Bundle unter $aab" }

# Pruefen: signiert, aber nicht mit dem Debug-Schluessel (den nimmt Google Play nicht an)
#   (Ausgabe der JDK-Werkzeuge auf Englisch, damit die Pruefung nicht an der Sprache des Systems haengt; in Anfuehrungszeichen, sonst trennt
#   PowerShell das Argument am Punkt)
$english = '-J-Duser.language=en'
$verify = (& (Join-Path $tools 'jdk\bin\jarsigner.exe') $english -verify $aab 2>&1 | Out-String)
if ($verify -notmatch 'jar verified') { $verify; throw 'App-Bundle nicht gueltig signiert' }
$cert = (& (Join-Path $tools 'jdk\bin\keytool.exe') $english -printcert -jarfile $aab 2>&1 | Out-String)
$signer = ([regex]::Match($cert, 'Owner: ([^\r\n]+)')).Groups[1].Value
if (-not $signer) { $cert; throw 'Unterzeichner des App-Bundles nicht lesbar' }
if ($signer -match 'CN=Android Debug') { throw 'App-Bundle ist mit dem Debug-Schluessel signiert' }

# Pruefen: Manifest des Bundles (Protobuf, Texte darin lesbar) ohne die Erlaubnis zum Installieren, mit Internet und dieser Version
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($aab)
try {
    $entry = $zip.GetEntry('base/manifest/AndroidManifest.xml')
    if (-not $entry) { throw 'Manifest im App-Bundle fehlt' }
    $stream = $entry.Open(); $ms = New-Object System.IO.MemoryStream; $stream.CopyTo($ms); $stream.Dispose()
    $text = [Text.Encoding]::UTF8.GetString($ms.ToArray())
} finally { $zip.Dispose() }
if ($text -match 'REQUEST_INSTALL_PACKAGES') { throw 'Das App-Bundle verlangt noch REQUEST_INSTALL_PACKAGES' }
if ($text -match 'UpdateResultReceiver') { throw 'Das App-Bundle enthaelt noch den Empfaenger des Installers' }
if ($text -notmatch 'android\.permission\.INTERNET') { throw 'Manifest unerwartet (keine Erlaubnis INTERNET)' }
if (-not $text.Contains($version)) { throw "Version $version nicht im Manifest" }

[void](New-Item -ItemType Directory -Force -Path $OutDir)
$target = Join-Path $OutDir "Jellycloud-Play-$version.aab"
Copy-Item -LiteralPath $aab -Destination $target -Force
# Nur das Bundle der aktuellen Version bleibt liegen
Get-ChildItem -LiteralPath $OutDir -Filter 'Jellycloud-Play-*.aab' | Where-Object { $_.Name -ne (Split-Path -Leaf $target) } | Remove-Item -Force
$item = Get-Item -LiteralPath $target
'App-Bundle: {0} ({1} Bytes)' -f $item.FullName, $item.Length
'Signiert von: ' + $signer
'SHA-256: ' + (Get-FileHash -Algorithm SHA256 -LiteralPath $target).Hash
'Geprueft: Signatur (nicht Debug), keine Installationserlaubnis, Version ' + $version
