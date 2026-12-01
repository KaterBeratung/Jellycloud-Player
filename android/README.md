# Jellycloud für Android (nativ, Kotlin und Jetpack Compose)

Die native Android-App entsteht hier Schritt für Schritt nach dem Vorbild der iOS-App: Handy, Tablet, Android TV und Google TV. Bis sie fertig ist, bleibt die
Capacitor-App in `mobile/` die veröffentlichte Android-Version. Während des Aufbaus heißt die App **Jellycloud Next** (Kennung `dev.jellycloud.player.next`)
und lässt sich neben der veröffentlichten App installieren. Später ersetzt sie die Capacitor-App als normales Update mit derselben Kennung
(`dev.jellycloud.player`) und demselben Schlüssel.

**Stand 0.17.0 (Ambient Glow und Startanimation):** Beim Kaltstart zeichnet sich das Wolken-Logo, ein Lichtblitz folgt, der Schriftzug erscheint, dann geht es durch das Logo in die Oberfläche (`app/StartAnimation`, 2,7 s, Tippen überspringt, ruhig bei „Animationen entfernen“). Ambient Glow: ein weicher Lichtschein vom oberen und unteren Rand hinter den Seiten, je Bereich (Startseite bis unter das Banner, Filme und Personen, Serien, Suche, Anfragen, Mediatheken, Anmeldung, Einstellungen; nicht auf Detailseiten und im Player). Regeln in `core/Glow` (Port von `glow.js`), gezeichnet von `design/AmbientGlow` ohne Weichzeichner und ohne Bewegung. Unter Erscheinungsbild: Intensität (0 % = aus), Verlauf oder Einzelfarbe, eigene Einstellung je Bereich, Zurücksetzen. Die Rangziffern der Top 10 nehmen die Farbe ihres Bereichs.
**0.16.0 (Einstellungen):** Aufbau wie die Apple-App: oben das Konto (Profile, Quick Connect, Abmelden mit Rückfrage), darunter Player (Bild, Ton, Untertitel, Qualität, nächste Folge, andere Geräte, Überspringen), Erscheinungsbild (Design, Akzentfarbe, Spoilerschutz), Startseite, Seerr, Mitteilungen, Admin (nur für Administratoren des Servers: Netz, Jellyfin, Seerr) und Info (Version, Gerät, Wiedergabe-Protokoll teilen, Bildspeicher leeren). Eine Zeile, die gerade nichts bewirkt, ist ausgeschaltet und der Hinweis sagt warum; Einstellungen, die die App noch nicht auswertet, stehen nicht da (`ui/settings`).
**0.15.1 (Android 7):** Kein `java.time` mehr (gibt es erst ab Android 8, die App läuft ab Android 7, minSdk 24): Tage und Zeitangaben rechnet `core/Dates`; `DatesTest` vergleicht mit java.time und hält den Code der App frei davon.
**Stand 0.15.0 (Andere Geräte):** Läuft auf einem anderen Gerät desselben Kontos ein Film oder eine Folge, steht unten auf der Startseite eine Glaskapsel („Läuft auf …“). Aufgeklappt zeigt sie je Gerät Bild, Titel, Stelle, Pause/Abspielen (Fernbedienung, nie PlayPause) und „Hier fortsetzen“: das andere Gerät hält an, hier startet der Player an der Stelle, die es beim Anhalten meldet (`core/Handoff`, `app/HandoffHub`, `ui/home/HandoffOffer`). Der Knopf „Läuft gerade“ neben dem Profil öffnet ein Blatt mit allen Streams. Abgefragt wird alle 5 s, nur solange die Startseite vorne ist. Die Gegenseite (Steuerkanal während der Wiedergabe) steckt im gemeinsamen Player (`RemoteChannel`).
**0.14.0 (Mitteilungen):** Die App erkennt Änderungen an den Anfragen bei Seerr (genehmigt, abgelehnt, fehlgeschlagen, erste Folgen, verfügbar, für Verwalter neue Anfragen anderer), indem sie den Stand mit dem zuletzt gesehenen vergleicht (`core/Notifications`, `core/NotificationCenter`). Abgeglichen wird bei bestätigter Verbindung, bei der Rückkehr in die App, beim Laden des Reiters Anfragen, beim Öffnen der Übersicht und alle 15 Minuten, solange die App zu sehen ist; im Hintergrund nie. Die Übersicht öffnet sich über das Profilmenü (roter Punkt am Profilsymbol, „n neue“). Wischen entfernt oder markiert als gelesen, Antippen öffnet den Titel. Mitteilungen des Systems gibt es auf Wunsch, je Profil; die App fragt nach dem Verbinden von Seerr einmal danach (`app/SystemNotifications`, `ui/notifications`).
**0.13.0 (Top 10 und Trends):** Top 10 Filme und Serien aus der eigenen Mediathek in der Reihenfolge der Trends von Seerr. Die Rangziffer steht hinter dem Plakat, mit leuchtendem Rand und Lichtschein (`core/Rankings`, `ui/home/TopTen`). Dazu kommen „Filme im Trend“, „Meine Anfragen“ und die Entdecken-Reihen auf der Startseite sowie der Zeitraum der Top 10 im Editor der Startseite. Ohne Seerr fehlen diese Reihen.
**0.12.0 (Seerr):** Seerr ist je Profil verbunden, mit Passwort oder Quick Connect über Seerr. Gespeichert wird nur die Sitzung, verschlüsselt mit dem Profil (`core/Seerr`, `app/SeerrHub`). Dazu kommen die Seite eines Seerr-Titels mit Anfrage und Staffelwahl, der Reiter Anfragen (Offen/Abgeschlossen, Meine/Alle, Aktionen nach Rechten, Zahl am Reiter) und gemeldete Probleme. Die Suche zeigt „Nicht in der Bibliothek“, die Personenseite die übrige Filmografie (`ui/seerr`).
**0.11.0 (Person):** Personenseite mit Foto oder Initialen, Lebensdaten, Zahl der Titel in der Bibliothek, Biografie und den Titeln der Mediathek (`core/PersonRules`, `ui/person`). Fehlende Angaben lässt die App vom Server nachladen. Die Besetzung der Detailseite zeigt Schauspiel, Regie und Gastrollen mit deutschen Rollen.
**0.10.0 (Suche):** Das Suchfeld ist die Kopfzeile. Gesucht wird nach 350 ms Ruhe, die Treffer erscheinen als Raster wie in der Mediathek. „Keine Ergebnisse“ gilt nur für den beantworteten Text (`core/SearchRules`, `ui/search`). Der Abgleich mit Seerr ist vorbereitet. Das Gerüst der Testfassung ist entfernt.
**0.9.0 (Wiedergabe):** Planer wie in der Apple- und der Windows-App (`core/Playback`: Geräteprofil aus den Decodern, Obergrenze aus `Bitrate.planBitrate`, kleinere Auflösung beim Neukodieren wegen der Datenrate, „Wiedergabe“ mit Grund). Hülle `app/PlaybackHost` für den gemeinsamen Player (nächste Folge, Abschnitte, Spurwechsel, Rückfall). Wiedergabe-Protokoll. Nach dem Schließen zeigt die App sofort die neue Stelle und liest danach still nach.
**0.8.0 (Detailseite):** Bildkopf, Titel oder Logo, Angaben und Tags, Abspielen/Fortsetzen, Gesehen, Favorit, Trailer (YouTube), Mehr, Fassung/Ton/Untertitel, Handlung, Staffeln und Folgen, Kollektion, Besetzung, Ähnliche, Informationen; Kontextmenü beim langen Drücken auf Karten (`ui/detail`, `core/DetailRules`).
**0.7.0 (Mediathek):** Filme und Serien als Raster mit Nachladen, Titelzahl, Bibliothek wechseln, Sortierung, Filter und Genre (`ui/library`, `core/Libraries`).
**0.6.0 (Startseite):** Banner mit Neuem aus der Mediathek, Reihen je Profil geordnet (`core/HomeRows`), „Startseite anpassen“, Ziehen zum
Aktualisieren, geänderte Einträge einzeln ersetzt (`ui/home`).
**0.5.0 (Rahmen):** fünf Reiter mit je eigenem Seitenstapel (`ui/shell`), Zurück-Geste mit Vorschau, schwebende Reiterleiste (breite Fenster:
Seitenleiste), Profilmenü, Einstellungen als Seite. Start, Filme, Serien, Suche und Details zeigen bis K5 bis K9 noch die Seiten der Testfassung.
**0.4.0 (Anmelden):** Anmeldung mit Passwort und Quick Connect, Quick Connect für andere Geräte, Profil-Editor, App-Modell (`app/AppModel`).
**0.3.0 (Kern):** Jellyfin-Client, Heimnetz und Grenzen, Einstellungen und Profile in `core/`. **0.2.0 (Gestaltung):** Gerüst aus der ersten Kotlin-Testfassung (Anmeldung, Start, Listen, Suche, Favoriten, Details, Wiedergabe) und die
Bausteine der Jellycloud-Gestaltung in `app/…/design`: vier dunkle Designs mit Akzentfarbe, Glas, Knöpfe, Felder, Schalter, Tags, Karten, Seitenzustände,
Bewegung. Die Seiten selbst stellen die nächsten Pakete auf diese Bausteine um.

## Aufbau

| Pfad | Inhalt |
|---|---|
| `app/…/design` | Gestaltung (Vorlage: `Design/*.swift` der Apple-App, `app.css` der Windows-App): `Theme` (Designs, Akzent, „Kontrast erhöhen“), `Layout` (Maße für Handy, Tablet, Fernseher), `Type`, `Motion` (Druck, Auftritt, Schimmer, „Animationen entfernen“), `Icons` (Symbole aus `icons.js`), `Glass`, `Buttons`, `Fields`, `Controls`, `MediaTagView`, `Cards`, `RemoteImage` (Coil, Blurhash, Platzhalter mit Namen), `PageStatus` |
| `app/…/core` | Regeln ohne Oberfläche, je eine Nachbildung der gemeinsamen Module der Windows-App (`src/shared`) mit deren Testfällen: `Media`, `MediaTags`, `Format`, `Accent`, `SeerrState`, `Bitrate` (Grenzen, Heimnetz-Regel, Messung), `ServerAddress`; dazu `Models` (Jellyfin-Antworten, kotlinx.serialization), `Artwork` (Bildadressen), `JellyfinClient` (alle Endpunkte von `jellyfin.js`, ohne Weiterleitungen, abbrechbar), `HomeNetwork` (WLAN/Kabel, Mobilfunk, VPN und DNS des Geräts), `Settings` (DataStore, nachsichtig gelesen), `Accounts` (höchstens vier Profile, verschlüsselt mit einem Schlüssel im Android Keystore) |
| `app/…/ui` | Seiten: `connect` (Anmeldung, Quick Connect), `shell` (Reiter, Seitenstapel mit `retained`-Speicher je Seite, Reiterleiste, Kopfzeile, Profilmenü), `home`, `library`, `detail`, `person`, `search`, `seerr`, `notifications`, `settings` |
| `app/` | Die App (Kotlin, Compose). `MainActivity` (die Seiten je Eintrag eines Stapels), `JellycloudApp` (Bildlader), `app/AppModel` (Zustand der App), `app/RootView`, `app/PlaybackHost` (Hülle des Players: plant mit `core/Playback`, Geräteangaben aus `DeviceCodecs`/`DeviceInfo`) |
| `player/` | Der Vollbild-Player (Media3, Java), **gemeinsam mit der Capacitor-App** (`mobile/android/settings.gradle` bindet ihn als `:player` ein). Paket `dev.jellycloud.player.playback`: `PlayerActivity`, eigene Steuerung, Überspringen und Countdown (`SkipRules`, Nachbildung von `src/shared/player-rules.js`), Meldungen an Jellyfin, Steuerkanal. Die App meldet sich über `PlayerHost` an (`PlayerActivity.setHost`) |
| `gradle/libs.versions.toml` | Versionen für beide Builds (auch die Capacitor-App liest ihn). Neue Bibliotheken nur nach Freigabe |

### Player und Hülle

Die Hülle meldet sich mit `PlayerActivity.setHost(host)` an und startet die `PlayerActivity`.

- **Start:** Die Capacitor-App gibt den fertigen Plan schon beim Start mit (Extra `url`). Die native App gibt nur Sitzung und Sprache mit. Der Player öffnet dann sofort mit dem Ladekreis und bittet um den ersten Plan (`request("start", …)`).
- **Pläne:** Für die nächste Folge (`next`), eine andere Spur bei HLS (`switch`) oder den Rückfall auf Transcode (`transcode`) bittet der Player ebenso um einen Plan. Die Antwort kommt mit `load(Bundle)`, ohne Plan mit `closeFromHost()`.
- **Ende:** Am Schluss ruft der Player `finished(position, dauer, ended, fehler, art)` auf.
- **Nach dem Schließen:** `PlayerActivity.afterReports(task)` läuft, sobald die Meldungen an Jellyfin raus sind, etwa um Seiten still zu aktualisieren.
- **Native App:** `app/PlaybackHost` plant mit `core/PlaybackPlanner` und meldet das Schließen zweimal an das App-Modell: sofort (`playbackStoppedTick`, Karten zeigen die neue Stelle) und nach den Meldungen (`playbackEndedTick`, Seiten lesen still nach). Das Protokoll liegt in `logs/wiedergabe.log` im Ordner der App.

## Bauen und testen

Die Werkzeuge liegen außerhalb des Projekts in `%LOCALAPPDATA%\jc-android` (wie für `mobile/`, siehe dort).

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools\test-android.ps1 -Apk
```

Das Skript startet den Testserver der Windows-App (`tools/mock-server.js` auf Port 8099, Zugang `demo`/`demo`) und führt die Unit-Tests des Players und der App aus
(JUnit, Robolectric, Compose). Dazu schreibt es Bildaufnahmen (Roborazzi) nach `app\build\outputs\roborazzi` und baut auf Wunsch die APK
(`app\build\outputs\apk\release\app-release.apk`, signiert mit dem Debug-Schlüssel wie `mobile/`).

- `-Mobile` baut und prüft zusätzlich die Capacitor-App, die denselben Player benutzt.
- `-Tests <Klasse>` führt nur bestimmte Testklassen aus.

| Test | Prüft |
|---|---|
| `player/…/SkipRulesTest` | Überspringen und Countdown (dieselben Fälle wie `test/player-rules.test.js`) |
| `MockServerTest` | gegen den Testserver: Anmeldung (auch falsches Passwort), Startreihen, Filmliste, Wiedergabeplan (Token nie in der Adresse, auch beim Transcode-Rückfall) |
| `StartAnimationTest` | Startanimation beim Kaltstart: läuft über der Oberfläche, gibt nach 2,7 s die Anmeldung frei, Tippen überspringt; Bildaufnahmen `start-animation-*.png` |
| `core/GlowTest` | Ambient Glow (`glow.test.js` samt GlowStyleTests der Apple-App: Standard, Einzelfarbe und Verlauf getrennt gemerkt, tolerantes Lesen, Bereiche mit eigener Einstellung, 0 % = aus, Zurücksetzen, eigene Farben auf 4,5:1 abgedunkelt, Reichweite, Startseite, Speichern und Lesen) |
| `SettingsFlowTest` | Einstellungen gegen den Testserver: Rubriken mit Wert, Auswahl schreibt die Einstellung, ausgeschaltete Untertitelsprache mit Grund, Akzentfarbe, Info, Abmelden nur nach Rückfrage, Admin nur mit Verwaltungsrechten (`/__debug/admin`); Bildaufnahmen `einstellungen*.png` |
| `core/HandoffTest`, `HandoffFlowTest` | „Auf diesem Gerät fortsetzen“, „Läuft gerade“, Fernbedienung (`handoff.test.js` samt HandoffRulesTests der Apple-App: welche Sitzung angeboten wird, Entscheidung nach dem frischen Lesen, Startstelle, Zeitangaben, Ablauf der Übernahme mit Abbruch nach jedem Warten, Streams, erwarteter Stand, Stelle in der Anzeige, Bildfelder); gegen den Testserver: Kapsel und Knopf, fremdes Konto nie angeboten, Pause am anderen Gerät, Übernahme mit Stopp und Start an der gemeldeten Stelle; Bildaufnahmen `fortsetzen-*.png`, `laeuft-gerade.png` |
| `core/NotificationsTest`, `NotificationsFlowTest` | Mitteilungen (`notifications.test.js` samt NotificationRulesTests, NotificationCenterTests und SystemNotificationTests der Apple-App: Erkennung, Wortlaut, Ablage, Abgleich ohne Doppeltes, Profilwechsel, Aus und wieder an, Mitteilungen des Systems, Ziel beim Antippen); gegen den Testserver: erster Abgleich still, genehmigte Anfrage als Eintrag mit Punkt und „1 neue“, Titel öffnen, Systemmitteilung ohne Namen anderer und ihr Antippen, „Alle entfernen“; Bildaufnahmen `mitteilungen*.png` |
| `core/RankingsTest`, `HomeSeerrTest` | Top 10 (`rankings.test.js` samt RankingRulesTests und NumeralAuraTests der Apple-App: Zuordnung, Seiten, Laden, Zwischenspeicher mit Profilwechsel und Frist, Farben der Ziffern mit 4,5:1); Startseite mit Seerr gegen den Testserver, Bildaufnahme `start-top10.png` |
| `core/SeerrRulesTest`, `core/SeerrClientTest`, `SeerrFlowTest` | Seerr (`seerr.test.js`, `seerr-requests.test.js`: Adressen, Bilder, Lesen von Titeln, Staffeln, Anfragen, Problemen, Filmografie, Blättern, Aktionen nach Rechten, Angaben); Client gegen den Seerr-Nachbau des Testservers (Anmeldung, Suche mit Abgleich, Staffeln anfragen und entfernen, Problem melden, Person); Oberfläche: verbinden (ohne Passwort abgewiesen ohne https/Heimnetz) mit der Frage nach Mitteilungen des Systems, Suche, Titelseite, Anfrage, Reiter; Bildaufnahmen `seerr-*.png`, `suche-seerr.png`, `anfragen.png` |
| `core/PersonRulesTest`, `PersonTest` | Seite einer Person und Besetzung (`person.test.js`: Ziele, Lebensdaten, Zeilen, zwei Quellen, Reihen, Kapsel, Besetzung); aus der Besetzung zur Person gegen den Testserver, nur Gastrolle; Bildaufnahme `person.png` |
| `core/SearchRulesTest`, `SearchTest` | Hinweise der Suche und Abgleich mit Seerr (`search.test.js` samt SearchStatusTests der Apple-App); Suche gegen den Testserver (Hinweis, Treffer, „Keine Ergebnisse“, Leeren), Bildaufnahmen `suche.png`, `suche-leer.png` |
| `core/PlaybackRulesTest` | Geräteprofil (`android-profile.test.js`), Adressen nur zum eigenen Server und ohne Token, Auswahl aus PlaybackInfo, Bild kopieren oder neu kodieren und „Wiedergabe“ aus dem Plan (BitrateRulesTests, MediaTagTests der Apple-App), Stückelänge, Überspringen, nächste Folge mit Spoilerschutz, Protokoll geschwärzt |
| `PlaybackPlanTest` | Planer gegen einen nachgebauten Server: Direct Play an der gemerkten Stelle, Rückfall mit Stelle und Spur, Grenze des Servers, passende Auflösung beim Neukodieren, Stereo-Spur an Stereo-Ausgabe |
| `PlaybackFlowTest` | ganze Kette gegen den Testserver: „Wiedergabe“ auf der Detailseite, Abspielen (doppeltes Tippen startet nichts Zweites), Plan im Player ohne Token, Schließen genau einmal bestätigt, Protokoll; Bildaufnahme `detail-wiedergabe.png` |
| `PhoneLaunchTest`, `ScreenshotTest` | Anmeldeseite in Handygröße (Eingaben, Fehlermeldung), Bildaufnahmen `anmelden.png` und `anmelden-klein.png` |
| `core/MediaTagsTest`, `core/FormatAccentTest` | Tags, Player-Tags, Formate und Akzentfarbe mit den Fällen aus `test/media-tags.test.js`, `player-tags.test.js`, `format.test.js`, `accent.test.js` |
| `core/BlurhashTest` | Entschlüsseln eines Blurhash, ungültige Texte |
| `core/BitrateAddressTest` | Serveradresse (`server-address.test.js`), Bitrate und Heimnetz (`bitrate.test.js`: Grenzen, Planung, Menü, DNS, Messung, Merker) |
| `core/JellyfinClientTest` | Client gegen den Testserver (Finden, Anmelden, Quick Connect, Listen, Favorit, Gesehen, Heimnetz) und gegen einen Server im Test (Weiterleitung abgelehnt, ältere Endpunkte, Frist, Einstufung, Heimadresse ohne Token) |
| `core/QuickConnectTest` | Die 13 Fälle aus `quick-connect.test.js` (Code bereinigen, Antworten zuordnen, Zustand der Maske) |
| `ConnectFlowTest` | Anmeldung durch die Oberfläche gegen den Testserver (falsches und richtiges Passwort, Quick Connect mit Bestätigung durch ein zweites Gerät), Bildaufnahmen `anmelden-fehler.png`, `anmelden-quick-connect.png` |
| `NavigatorTest`, `ShellTest` | Seitenstapel (Öffnen, doppeltes Tippen, Zurück, Reiter erneut, Profilwechsel, Sichern); Rahmen gegen den Testserver mit Zurück-Geste (Vorschau, Abbrechen, Ausführen) und Tablet; Bildaufnahmen `rahmen-*.png` |
| `core/HomeRowsTest`, `HomeTest` | Reihen-Regeln (`home-rows.test.js`); Startseite gegen den Testserver (Reihenfolge, Banner, Anordnen ohne Neuladen, Favorit einzeln ersetzt, Editor), Bildaufnahmen `start.png`, `start-anpassen.png` |
| `core/LibrariesTest`, `LibraryTest` | Bibliotheken je Reiter (`nav.test.js`), Zahl, Abfrage; Raster gegen den Testserver (Sortieren, Filter, Nachladen ohne Doppelte), Bildaufnahmen `mediathek-*.png` |
| `core/DetailRulesTest`, `DetailTest` | Staffelwahl und Informationsblock (`season-choice.test.js`, `detail-facts.test.js`); Detailseite gegen den Testserver (Film, Serie mit Staffeln, Favorit einzeln), Bildaufnahme `detail-film.png` |
| `core/SettingsAccountsTest` | Einstellungen nachsichtig gelesen, Profile (höchstens vier, ersetzt statt doppelt, verschlüsselt, fremder Schlüssel) |
| `DesignCatalogTest` | Bausteinkatalog als Bildaufnahmen `katalog-*.png`: vier Designs, Königsblau, erhöhter Kontrast, große Schrift |

Auf einem echten Gerät ist diese Fassung **nicht geprüft**. Diese Windows-VM kann keinen Emulator ausführen.
