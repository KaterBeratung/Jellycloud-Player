# Liest „Läuft gerade“ von Windows (SMTC): je Sitzung App, Titel, Art und das Vorschaubild (Größe; mit -Save als Datei). Prüfwerkzeug für das
# Szenario now-playing-art (mit echtem mpv); fasst nichts an.
#   powershell -NoProfile -ExecutionPolicy Bypass -File tools\smtc-read.ps1 [-Save <Datei>]
param([string]$Save = '')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Runtime.WindowsRuntime
$asTask = ([System.WindowsRuntimeSystemExtensions].GetMethods() | Where-Object { $_.Name -eq 'AsTask' -and $_.GetParameters().Count -eq 1 -and $_.GetParameters()[0].ParameterType.Name -eq 'IAsyncOperation`1' })[0]
function Wait-WinRt($op, [Type]$type) { $t = $asTask.MakeGenericMethod($type).Invoke($null, @($op)); $t.Wait(-1) | Out-Null; $t.Result }
[Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager, Windows.Media.Control, ContentType = WindowsRuntime] | Out-Null
[Windows.Storage.Streams.IRandomAccessStreamWithContentType, Windows.Storage.Streams, ContentType = WindowsRuntime] | Out-Null
[Windows.Storage.Streams.DataReader, Windows.Storage.Streams, ContentType = WindowsRuntime] | Out-Null
$mgr = Wait-WinRt ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager]::RequestAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager])
$sessions = $mgr.GetSessions()
"Sitzungen: $($sessions.Count)"
foreach ($s in $sessions) {
  $p = Wait-WinRt ($s.TryGetMediaPropertiesAsync()) ([Windows.Media.Control.GlobalSystemMediaTransportControlsSessionMediaProperties])
  $bytes = 0
  if ($p.Thumbnail) {
    $st = Wait-WinRt ($p.Thumbnail.OpenReadAsync()) ([Windows.Storage.Streams.IRandomAccessStreamWithContentType])
    # Über Reflection: der Binder von PowerShell erkennt die Schnittstelle am COM-Objekt nicht, die Laufzeit schon
    $reader = [Windows.Storage.Streams.DataReader].GetConstructor([type[]]@([Windows.Storage.Streams.IInputStream])).Invoke(@($st))
    $n = Wait-WinRt ($reader.LoadAsync(16000000)) ([uint32])
    $data = New-Object byte[] $n
    $reader.ReadBytes($data)
    $bytes = $n
    if ($Save -and $n -gt 0) { [System.IO.File]::WriteAllBytes($Save, $data) }
  }
  "App: $($s.SourceAppUserModelId) | Titel: $($p.Title) | Art: $($p.PlaybackType) | Bild: $bytes"
}
