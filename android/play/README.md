# Jellycloud in Google Play (Vorbereitung)

Stand 8.12.2026, Version 1.2.67. **Nichts davon ist bei Google eingereicht.** Entwicklerkonto, Passwort des Upload-Schlüssels, Eintragen in der
Play Console und Hochladen macht der Nutzer selbst. Texte, Angaben und Hinweise für die Prüfung stehen in [eintrag.md](eintrag.md).

## Was im Projekt bereitsteht

| Teil | Inhalt |
|---|---|
| Bauart `play` (`android/app/build.gradle`) | Wie `release`, aber ohne Updates in der App (`BuildConfig.IN_APP_UPDATES = false`: Einstellungen › Info ohne „Updates“, keine Suche beim Start), ohne die Erlaubnis `REQUEST_INSTALL_PACKAGES` und ohne den Empfänger des Installers (`src/play/AndroidManifest.xml`), signiert mit einem eigenen Upload-Schlüssel. Google Play erlaubt keine App, die sich selbst an Play vorbei aktualisiert. |
| Kennung, Version | `dev.jellycloud.player`, Version aus `package.json`; der versionCode hat drei Ziffern je Stelle (1.2.100 → 1002100; bis 1.2.99 waren es zwei, 1.2.93 → 10293, jede neue Nummer liegt darüber). Ziel-API 36 (für neue Apps und Updates ab 31.08.2026 Pflicht), minSdk 24 (Android 7). Die nativen Bibliotheken (androidx) sind für 16-KB-Speicherseiten ausgerichtet (geprüft an der APK 1.2.66). |
| `tools\make-play-key.ps1` | Legt einmalig den Upload-Schlüssel an: `%USERPROFILE%\.jellycloud\play-upload.jks` (außerhalb des Projekts, nie im Repo, nicht im Backup des Projektordners), Alias `upload`. Das Passwort gibst du ein; gespeichert wird es nirgends. |
| `tools\build-play.ps1` | Fragt nach dem Passwort, baut das App-Bundle, prüft Signatur (nicht der Debug-Schlüssel), Manifest (keine Installationserlaubnis, kein Installer-Empfänger) und Version und legt es als `dist\Jellycloud-Play-<Version>.aab` ab. Ohne Schlüssel bricht der Bau sofort mit einem Hinweis ab. |
| `tools\test-android.ps1 -Play` | Die Tests der App in der Play-Fassung (prüft u. a., dass Info keine Updates anbietet). |
| `grafik/` | Symbol 512 × 512 (wie das App-Symbol), Titelbild 1024 × 500 und TV-Banner 1280 × 720 (Wolke mit Schriftzug), erzeugt von `tools/make-icon.js --play`. |

## Vorher wissen

1. **Andere Signatur als die APK von GitHub.** Die Fassung aus Play signiert Google; die APK von GitHub ist mit dem Schlüssel dieses Rechners
   signiert. Android nimmt die eine nicht als Update der anderen an: Wer wechseln will, deinstalliert einmal (Profile, Seerr-Verbindungen und
   Einstellungen gehen dabei verloren) und installiert aus Play neu. Die GitHub-Fassung bekommt weiter Updates in der App, die Play-Fassung nur
   aus Play.
2. **Neues privates Entwicklerkonto:** Vor dem Antrag auf Produktion braucht es einen geschlossenen Test mit mindestens 12 Testern, die
   14 Tage ohne Unterbrechung dabei sind. Konten von Organisationen (mit D-U-N-S-Nummer) sind davon ausgenommen.
3. **Prüfzugang:** Die App ist ohne Jellyfin-Server nicht nutzbar, Google braucht deshalb unter „App-Zugriff“ einen funktionierenden Zugang.
   Wie bei Apple: ein eigener Demo-Server mit frei lizenzierten Videos, aus dem Internet erreichbar, Benutzer ohne Adminrechte. Nie der eigene
   Server, nie echte Zugangsdaten.
4. **Datenschutzerklärung:** `https://jellycloud.de/datenschutz/` gilt laut Kopf bisher nur für iPhone, iPad, Apple TV und Mac und spricht
   vom Schlüsselbund. Vor dem Eintragen um Android ergänzen; ein Vorschlag steht in [eintrag.md](eintrag.md#datenschutzerklärung-ergänzung-für-android).
5. **Bildschirmfotos** fehlen noch (mindestens zwei vom Handy; Tablet und Fernseher eigene). Die Bilder des Testservers sind gemalt und
   erscheinen in den Bildaufnahmen der Tests nur als Platzhalter; Plakate geschützter Filme dürfen nicht hinein. Wie für den App Store:
   am echten Gerät mit einer Bibliothek aus freien Filmen (Big Buck Bunny, Sintel, Tears of Steel) aufnehmen.

## Ablauf

1. Konto in der [Play Console](https://play.google.com/console) anlegen (einmalige Gebühr), Identität bestätigen.
2. Upload-Schlüssel anlegen und sichern (Datei und Passwort, etwa im Passwortmanager):
   `powershell -NoProfile -ExecutionPolicy Bypass -File tools\make-play-key.ps1`
3. App-Bundle bauen: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\build-play.ps1`
4. In der Play Console „App erstellen“: Name „Jellycloud“, Standardsprache Deutsch, App, kostenlos.
5. „App-Inhalte“ ausfüllen (Vorschläge in [eintrag.md](eintrag.md)): Datenschutzerklärung, Werbung, App-Zugriff, Altersfreigabe,
   Zielgruppe, Datensicherheit, übrige Erklärungen.
6. Store-Eintrag: Texte, Grafiken aus `grafik/`, Bildschirmfotos.
7. Geschlossener Test: App-Bundle hochladen, **Play App Signing** annehmen (Google erzeugt den Signaturschlüssel der App, der Upload-Schlüssel
   wird dabei hinterlegt), Tester einladen, 14 Tage laufen lassen.
8. Danach Produktion beantragen. Android TV erst später freischalten (Formfaktor „Android TV“ mit TV-Bildschirmfotos und Banner; Google prüft
   die TV-Bedienung eigens).

Jede neue Version: `package.json` erhöhen wie bisher, `tools\build-play.ps1`, Bundle in der Play Console hochladen. Die APK auf GitHub
(`tools\publish-android.ps1`) bleibt davon unberührt.
