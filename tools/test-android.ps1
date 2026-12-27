# Native Android-App (android/): Tests, Bildaufnahmen und auf Wunsch die APK in einem Aufruf. Werkzeuge aus %LOCALAPPDATA%\jc-android (JDK, SDK, Node).
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\test-android.ps1             Unit-Tests (Player-Modul und App) gegen den Testserver, Bildaufnahmen
#   ... -Apk                                                                                 dazu die signierte APK (app\build\outputs\apk\release)
#   ... -Mobile                                                                              dazu die Capacitor-App (mobile/), die das Player-Modul mitbenutzt
#   ... -Tests 'dev.jellycloud.player.ScreenshotTest'                                       nur bestimmte Testklassen der App (Gradle --tests, mehrere mit Komma)
#   ... -Next                                                                                die APK zum Ausprobieren neben der installierten App ("Jellycloud Next")
#   ... -Play                                                                                die Tests der App in der Fassung fuer Google Play (Bauart play) statt debug
# Der Testserver (tools/mock-server.js, Zugang demo/demo) laeuft dabei auf -Port (Standard 8099, nicht 8097: den nutzen die Szenarien der Windows-App).
param([switch]$Apk, [switch]$Mobile, [int]$Port = 8099, [string]$Tests, [switch]$Next, [switch]$Play)
$ErrorActionPreference = 'Continue'
$Root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $env:LOCALAPPDATA 'jc-android'
$env:JAVA_HOME = Join-Path $tools 'jdk'
$env:ANDROID_HOME = Join-Path $tools 'sdk'
$env:PATH = "$tools\jdk\bin;$tools\node;C:\Windows\system32;C:\Windows"

# Testserver starten und warten, bis er antwortet. Immer ohne Film (404), auch wo es das Testvideo gibt (tools/sample): sonst haette Media3 ihn je nach Tempo
# des Rechners schon gelesen, bevor ein Test den Player anhaelt, und jede Stelle endete an den 60 s des Videos
$env:MOCK_VIDEO = 'ohne-film'
$log = Join-Path $env:TEMP "jc-android-mock-$Port.log"
# Pfad relativ zum Arbeitsordner: Start-Process setzt Argumente mit Leerzeichen ("Jellyfin Client") nicht in Anfuehrungszeichen
$mock = Start-Process -FilePath (Join-Path $tools 'node\node.exe') -ArgumentList @('tools/mock-server.js', $Port) -WorkingDirectory $Root `
    -WindowStyle Hidden -RedirectStandardOutput $log -RedirectStandardError "$log.err" -PassThru
$mockUrl = "http://127.0.0.1:$Port"
$up = $false
for ($i = 0; $i -lt 50 -and -not $up -and -not $mock.HasExited; $i++) {
    try { $up = (Invoke-WebRequest -UseBasicParsing -TimeoutSec 2 "$mockUrl/System/Info/Public").StatusCode -eq 200 } catch { Start-Sleep -Milliseconds 200 }
}
if (-not $up) { "Testserver startet nicht auf Port $Port (belegt?), siehe $log.err"; if (-not $mock.HasExited) { Stop-Process -Id $mock.Id -Force }; exit 1 }

# Eigener Temp-Ordner je Lauf: Conscrypt und Robolectric entpacken dort ihre DLLs und lassen sie unter Windows liegen (Dutzende MB je Lauf)
$temp = Join-Path $env:TEMP "jc-android-test-$PID"
New-Item -ItemType Directory -Force $temp | Out-Null
$env:TEMP = $env:TMP = $temp

$code = 0
try {
    $tasks = @(':player:testDebugUnitTest', $(if ($Play) { ':app:testPlayUnitTest' } else { ':app:testDebugUnitTest' }))
    # Mehrere Muster mit Komma: je eines ein --tests
    if ($Tests) { foreach ($t in $Tests.Split(',')) { if ($t.Trim()) { $tasks += @('--tests', $t.Trim()) } } }
    if ($Apk) { $tasks += ':app:assembleRelease' }
    if ($Next) { $tasks += '-PjcNext' }
    Push-Location (Join-Path $Root 'android')
    & .\gradlew.bat @tasks "-PjcMock=$mockUrl" --no-daemon -q 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -notmatch 'SDK processing|SDK XML version|released at different times' }
    $code = $LASTEXITCODE
    Pop-Location
    if ($Mobile -and $code -eq 0) {
        Push-Location (Join-Path $Root 'mobile\android')
        & .\gradlew.bat assembleRelease testReleaseUnitTest --no-daemon -q 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -notmatch 'SDK processing|SDK XML version|released at different times' }
        $code = $LASTEXITCODE
        Pop-Location
    }
} finally {
    if (-not $mock.HasExited) { Stop-Process -Id $mock.Id -Force }
    # Der Kotlin-Dienst beendet sich erst kurz nach Gradle und haelt so lange noch eine DLL
    for ($i = 0; $i -lt 40 -and (Test-Path -LiteralPath $temp); $i++) {
        if ($i) { Start-Sleep -Milliseconds 250 }
        Remove-Item -LiteralPath $temp -Recurse -Force -ErrorAction SilentlyContinue
    }
}

# Zusammenfassung der Testergebnisse (JUnit-XML) und der Bildaufnahmen
$dirs = @((Join-Path $Root 'android\player\build\test-results'), (Join-Path $Root 'android\app\build\test-results'))
if ($Mobile) { $dirs += (Join-Path $Root 'mobile\android\build\player\test-results'), (Join-Path $Root 'mobile\android\app\build\test-results') }
foreach ($d in $dirs) {
    if (-not (Test-Path $d)) { continue }
    Get-ChildItem $d -Recurse -Filter 'TEST-*.xml' | ForEach-Object {
        $s = ([xml](Get-Content -Raw $_.FullName)).testsuite
        '{0,-58} Tests {1,3}  Fehler {2}  Ausfall {3}  uebersprungen {4}' -f $s.name, $s.tests, $s.failures, $s.errors, $s.skipped
        foreach ($c in $s.testcase) { if ($c.failure -or $c.error) { "   FEHLER $($c.name): " + (("$($c.failure.message)$($c.error.message)") -split "`n")[0] } }
    }
}
$shots = Join-Path $Root 'android\app\build\outputs\roborazzi'
if (Test-Path $shots) { 'Bildaufnahmen: ' + $shots; Get-ChildItem $shots -Filter '*.png' | ForEach-Object { '   ' + $_.Name } }
if ($Apk) { Get-ChildItem (Join-Path $Root 'android\app\build\outputs\apk\release') -Filter '*.apk' -ErrorAction SilentlyContinue | ForEach-Object { 'APK: ' + $_.FullName + ' (' + $_.Length + ' Bytes)' } }
"Exit: $code"
exit $code
