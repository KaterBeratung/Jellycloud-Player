# Bereitet die native Android-App (android/) fuer ein Release vor und veroeffentlicht sie auf Wunsch als VORABVERSION "android-v<Version>" im Repo
# der Releases. Vorabversion, damit die Windows-App (sie liest nur "latest") sie nie fuer sich haelt; die Android-App sucht genau diese Tags
# (core/AppUpdate.kt). NUR NACH FREIGABE DES NUTZERS mit -Publish aufrufen: ein Release ist oeffentlich und jede installierte App bietet es an.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\publish-android.ps1            (nur vorbereiten und anzeigen: APK und android-latest.json in dist)
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\publish-android.ps1 -Publish   (dazu hochladen und veroeffentlichen)
#   ... -Repo NAME/REPO   anderes Repo (Standard: KaterBeratung/Jellycloud-Player, wie AppUpdate.REPO)
#   ... -NotesFile DATEI  Notizen des Releases aus einer UTF-8-Datei (mit Umlauten); ohne sie ein kurzer Standardtext
#
# Voraussetzungen: die APK ist mit der Version aus package.json gebaut (tools\test-android.ps1 -Apk, OHNE -Next) und hat die Kennung
# dev.jellycloud.player; fuer -Publish ist die GitHub CLI angemeldet (gh auth login, gesucht im PATH oder unter %LOCALAPPDATA%\gh-cli\bin).
# android-latest.json: { version, file, size, sha512, date }. Die App prueft Version, Dateiname, Groesse und SHA-512, bevor sie installiert.
# Ablauf beim Veroeffentlichen: Entwurf mit beiden Dateien anlegen, erst dann veroeffentlichen; danach Gegenprobe ohne Anmeldung.
# Hinweis: nur ASCII im Skript, Windows PowerShell 5.1 liest Skripte ohne BOM als ANSI.
param(
  [string]$Repo = 'KaterBeratung/Jellycloud-Player',
  [string]$NotesFile,
  [switch]$Publish
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$utf8 = New-Object System.Text.UTF8Encoding($false)

if ($NotesFile -and -not (Test-Path -LiteralPath $NotesFile)) { Write-Error "Notizen fehlen: $NotesFile"; exit 2 }
$version = (Get-Content -LiteralPath (Join-Path $root 'package.json') -Raw -Encoding UTF8 | ConvertFrom-Json).version
$built = Join-Path $root 'android\app\build\outputs\apk\release\app-release.apk'
if (-not (Test-Path -LiteralPath $built)) { Write-Error "APK fehlt: $built (zuerst tools\test-android.ps1 -Apk)"; exit 2 }

# Kennung und Version der gebauten APK pruefen (aapt2 aus den Werkzeugen des SDK)
$sdk = Join-Path $env:LOCALAPPDATA 'jc-android\sdk'
$aapt = Get-ChildItem (Join-Path $sdk 'build-tools') -Recurse -Filter 'aapt2.exe' -ErrorAction SilentlyContinue | Sort-Object FullName -Descending | Select-Object -First 1
if (-not $aapt) { Write-Error 'aapt2 nicht gefunden (SDK unter %LOCALAPPDATA%\jc-android\sdk).'; exit 2 }
$badging = & $aapt.FullName dump badging $built 2>$null | Select-Object -First 1
if ($badging -notmatch "package: name='dev\.jellycloud\.player' versionCode='(\d+)' versionName='([^']+)'") {
  Write-Error "Die APK hat nicht die Kennung dev.jellycloud.player (gebaut mit -Next?): $badging"; exit 2
}
if ($Matches[2] -ne $version) { Write-Error "Die APK ist Version $($Matches[2]), package.json sagt ${version}: neu bauen."; exit 2 }

$name = "Jellycloud-Android-$version.apk"
$dist = Join-Path $root 'dist'
New-Item -ItemType Directory -Force $dist | Out-Null
$apk = Join-Path $dist $name
Copy-Item -LiteralPath $built -Destination $apk -Force
$size = (Get-Item -LiteralPath $apk).Length
$sha = (Get-FileHash -LiteralPath $apk -Algorithm SHA512).Hash.ToLower()
$manifest = [ordered]@{ version = $version; file = $name; size = $size; sha512 = $sha; date = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') }
$manifestFile = Join-Path $dist 'android-latest.json'
[IO.File]::WriteAllText($manifestFile, ($manifest | ConvertTo-Json), $utf8)

$tag = "android-v$version"
Write-Output "Repo:      $Repo (oeffentlich)"
Write-Output "Release:   $tag (Vorabversion)  $name  $([math]::Round($size / 1MB, 1)) MB, SHA-512 $($sha.Substring(0, 16))..."
Write-Output "Dateien:   $apk"
Write-Output "           $manifestFile"
if (-not $Publish) { Write-Output 'Nur vorbereitet: nichts wurde hochgeladen (Veroeffentlichen nur nach Freigabe mit -Publish).'; exit 0 }

$gh = (Get-Command gh -ErrorAction SilentlyContinue).Source
if (-not $gh) { $cand = Join-Path $env:LOCALAPPDATA 'gh-cli\bin\gh.exe'; if (Test-Path $cand) { $gh = $cand } }
if (-not $gh) { Write-Error 'gh (GitHub CLI) nicht gefunden.'; exit 2 }
$env:GH_NO_UPDATE_NOTIFIER = '1'
function Invoke-Gh {
  $prev = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  try { $out = & $gh @args 2>&1 | ForEach-Object { "$_" } } finally { $ErrorActionPreference = $prev }
  $script:ghCode = $LASTEXITCODE
  return $out
}
Invoke-Gh auth status | Out-Null
if ($ghCode -ne 0) { Write-Error 'gh ist nicht angemeldet (gh auth login).'; exit 2 }
Invoke-Gh release view $tag --repo $Repo --json tagName | Out-Null
if ($ghCode -eq 0) { Write-Error "Release $tag gibt es in $Repo schon."; exit 2 }

# Eigene Variable fuer die Kopie: PowerShell unterscheidet bei Namen keine Gross-/Kleinschreibung ($notesFile waere der Parameter $NotesFile)
$notesTemp = Join-Path $env:TEMP "jc-android-notes-$version.txt"
if ($NotesFile) {
  Copy-Item -LiteralPath $NotesFile -Destination $notesTemp -Force
} else {
  [IO.File]::WriteAllText($notesTemp, "Jellycloud f$([char]0x00FC)r Android $version (native App). Installieren: $name herunterladen und $([char]0x00F6)ffnen; ersetzt die bisherige App und $([char]0x00FC)bernimmt ihre Anmeldungen.", $utf8)
}
Invoke-Gh release create $tag $apk $manifestFile --repo $Repo --title "Jellycloud f$([char]0x00FC)r Android $version" --notes-file $notesTemp --prerelease --draft | ForEach-Object { Write-Output $_ }
if ($ghCode -ne 0) { Write-Error 'Anlegen des Entwurfs fehlgeschlagen.'; exit 1 }
Invoke-Gh release edit $tag --repo $Repo --draft=false | ForEach-Object { Write-Output $_ }
if ($ghCode -ne 0) { Write-Error 'Veroeffentlichen fehlgeschlagen (der Entwurf liegt noch im Repo).'; exit 1 }
Remove-Item -LiteralPath $notesTemp -Force -ErrorAction SilentlyContinue

# Gegenprobe ohne Anmeldung, so wie die App es sieht
$base = "https://github.com/$Repo/releases/download/$tag"
$remote = (& curl.exe -sL "$base/android-latest.json") | Out-String | ConvertFrom-Json
Write-Output "Gegenprobe: android-latest.json meldet Version $($remote.version), Groesse $($remote.size) (erwartet $size)."
if ($remote.version -ne $version -or $remote.size -ne $size -or $remote.sha512 -ne $sha) { Write-Error 'Gegenprobe fehlgeschlagen.'; exit 1 }
# Kopie mit FESTEM Namen ins neueste Release (das der Windows-App, "latest"): nur so gibt es einen Download-Link, der immer die neueste
# Android-Version liefert (https://github.com/<Repo>/releases/latest/download/Jellycloud-Android.apk; Kurzlink jellycloud.de/android).
# Die Android-App selbst nutzt weiter die Vorabversion android-v<Version> (android-latest.json). tools\publish-github.ps1 nimmt die Kopie
# in das naechste Windows-Release mit.
$stableName = 'Jellycloud-Android.apk'
$stable = Join-Path $env:TEMP $stableName
$latestTag = [string](Invoke-Gh release view --repo $Repo --json tagName --jq '.tagName' | Select-Object -First 1)
if ($ghCode -ne 0 -or -not $latestTag) { Write-Error "Das neueste Release in $Repo laesst sich nicht bestimmen: $stableName nicht aktualisiert."; exit 1 }
Copy-Item -LiteralPath $apk -Destination $stable -Force
try { Invoke-Gh release upload $latestTag $stable --repo $Repo --clobber | ForEach-Object { Write-Output $_ } } finally { Remove-Item -LiteralPath $stable -Force -ErrorAction SilentlyContinue }
if ($ghCode -ne 0) { Write-Error "Hochladen von $stableName nach $latestTag fehlgeschlagen."; exit 1 }
$stableUrl = "https://github.com/$Repo/releases/latest/download/$stableName"
$headers = & curl.exe -sIL $stableUrl
$len = ($headers | Select-String -Pattern '^content-length:\s*(\d+)' | ForEach-Object { [int64]$_.Matches[0].Groups[1].Value } | Select-Object -Last 1)
Write-Output "Gegenprobe: $stableUrl liefert $len Byte (erwartet $size), liegt in $latestTag."
if ($len -ne $size) { Write-Error 'Gegenprobe des festen Links fehlgeschlagen.'; exit 1 }
Write-Output "Fertig: https://github.com/$Repo/releases/tag/$tag"
