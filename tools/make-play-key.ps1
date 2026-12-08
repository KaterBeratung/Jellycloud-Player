# Legt einmalig den Upload-Schluessel fuer Google Play an: %USERPROFILE%\.jellycloud\play-upload.jks (ausserhalb des Projekts, Alias "upload").
# Das Passwort gibst du hier selbst ein; das Skript speichert es nirgends. Danach baut tools\build-play.ps1 das App-Bundle.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-play-key.ps1
# Google Play signiert die App fuer die Geraete mit einem eigenen Schluessel (Play App Signing); dieser hier weist nur das Hochladen aus.
# Geht er verloren, laesst er sich ueber die Play Console zuruecksetzen. Trotzdem: Datei und Passwort sicher aufbewahren (Passwortmanager).
param([string]$Keystore = (Join-Path $env:USERPROFILE '.jellycloud\play-upload.jks'))
$ErrorActionPreference = 'Stop'
$keytool = Join-Path $env:LOCALAPPDATA 'jc-android\jdk\bin\keytool.exe'
if (-not (Test-Path -LiteralPath $keytool)) { throw "keytool nicht gefunden: $keytool (Werkzeuge in %LOCALAPPDATA%\jc-android)" }
if (Test-Path -LiteralPath $Keystore) { throw "Es gibt schon einen Upload-Schluessel: $Keystore (wird nicht ueberschrieben)" }

function ConvertTo-PlainText([Security.SecureString]$secure) {
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr) } finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($ptr) }
}

$first = ConvertTo-PlainText (Read-Host 'Neues Passwort fuer den Upload-Schluessel (mindestens 12 Zeichen)' -AsSecureString)
$second = ConvertTo-PlainText (Read-Host 'Passwort wiederholen' -AsSecureString)
if ($first -cne $second) { throw 'Die Passwoerter stimmen nicht ueberein; nichts angelegt.' }
if ($first.Length -lt 12) { throw 'Bitte mindestens 12 Zeichen; nichts angelegt.' }

[void](New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Keystore))
# Das Passwort geht nur ueber die Umgebung dieses Prozesses an keytool (nicht in der Befehlszeile)
$env:JC_PLAY_KEY_PASSWORD = $first
try {
    & $keytool -genkeypair -keystore $Keystore -storetype PKCS12 -alias upload -keyalg RSA -keysize 4096 -validity 10000 `
        -dname 'CN=Jellycloud' -storepass:env JC_PLAY_KEY_PASSWORD -keypass:env JC_PLAY_KEY_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw "keytool meldet Fehler $LASTEXITCODE" }
    'Angelegt: ' + $Keystore
    # Fingerabdruck des Upload-Zertifikats (zum Abgleich mit der Play Console)
    & $keytool -list -keystore $Keystore -alias upload -storepass:env JC_PLAY_KEY_PASSWORD | Select-String 'SHA-256|SHA256'
} finally {
    Remove-Item Env:JC_PLAY_KEY_PASSWORD -ErrorAction SilentlyContinue
    $first = $null; $second = $null
}
'Jetzt die Datei und das Passwort sichern (etwa im Passwortmanager). Bauen: tools\build-play.ps1'
