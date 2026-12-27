# Eintrag in Google Play: Texte und Angaben (Entwurf)

Stand 8.12.2026. Vorlage: die Texte und Angaben für den App Store (Apple-Referenz `AppStore-Texte.md`, `Notizen/app-store-angaben.md`),
umgeschrieben auf Handy, Tablet und Fernseher mit Android. Grenzen von Google Play in Klammern. Alles ist ein Vorschlag; was du davon
übernimmst, entscheidest du beim Eintragen.

## Store-Eintrag Deutsch (Standardsprache)

**App-Name (30):** Jellycloud

**Kurzbeschreibung (80):** Deine Filme und Serien vom eigenen Jellyfin-Server, schnell und übersichtlich.

**Vollständige Beschreibung (4000):**

```
Jellycloud ist ein Client für deinen eigenen Jellyfin-Server. Du verbindest die App mit deinem Server und siehst deine Filme und Serien auf Handy, Tablet und Fernseher, überall mit demselben Stand.

STARTSEITE
• „Weiterschauen“ und „Als Nächstes“ führen dich direkt zur richtigen Stelle.
• Neuzugänge deiner Bibliotheken und deine Favoriten in eigenen Reihen.
• Reihenfolge und Auswahl der Reihen legst du selbst fest.

WIEDERGABE
• Spielt direkt ab, was das Gerät kann; alles andere setzt der Server um.
• 4K, HDR und Dolby Vision, sofern Datei, Server und Gerät es unterstützen.
• Tonspur, Untertitel und Qualität wechselst du im laufenden Film.
• Intro überspringen, automatisch zur nächsten Folge.
• Läuft ein Film auf einem anderen Gerät, setzt du ihn hier an derselben Stelle fort.
• Überträgt vom Handy und Tablet auf Chromecast; die App wird zur Fernbedienung.

BIBLIOTHEK
• Filme und Serien mit Filter, Sortierung und Suche.
• Detailseiten mit Besetzung, ähnlichen Titeln und allen Angaben zur Datei.
• Gesehen und Favorit direkt an der Karte.

MEHRERE PROFILE
• Mehrere Server und Benutzer in einer App, Wechsel mit einem Tipp.
• Anmeldung mit Benutzername und Passwort oder per Quick Connect.

SEERR (OPTIONAL)
• Mit einem verbundenen Seerr-Server siehst du Trends und Top 10 und fragst neue Titel an.
• Auf Wunsch eine Mitteilung, sobald ein angefragter Titel verfügbar ist.

FERNSEHER
• Eigene Oberfläche für Android TV und Google TV, bedienbar mit der Fernbedienung.

AUSSEHEN
• Mehrere dunkle Designs mit eigener Akzentfarbe.

Jellycloud braucht einen eigenen Jellyfin-Server. Die App enthält und vermittelt keine Inhalte. Jellycloud ist ein unabhängiges Projekt und steht in keiner Verbindung zum Jellyfin-Projekt.
```

## Store-Eintrag Englisch

**App name (30):** Jellycloud

**Short description (80):** Movies and shows from your own Jellyfin server, fast and clear.

**Full description (4000):**

```
Jellycloud is a client for your own Jellyfin server. Connect the app to your server and watch your movies and shows on phone, tablet and TV, with the same progress everywhere.

HOME
• "Continue Watching" and "Next Up" take you right to the spot.
• New additions to your libraries and your favorites in their own rows.
• You decide which rows appear and in which order.

PLAYBACK
• Plays directly what the device supports; the server converts the rest.
• 4K, HDR and Dolby Vision where file, server and device support it.
• Switch audio track, subtitles and quality during playback.
• Skip intros and continue with the next episode automatically.
• Something playing on another device? Continue it here at the same spot.
• Casts from phone and tablet to Chromecast; the app becomes the remote.

LIBRARY
• Movies and shows with filters, sorting and search.
• Detail pages with cast, similar titles and all details of the file.
• Mark as watched or favorite right on the card.

MULTIPLE PROFILES
• Several servers and users in one app, switch with a tap.
• Sign in with user name and password or with Quick Connect.

SEERR (OPTIONAL)
• With a connected Seerr server you see trends and the Top 10 and request new titles.
• Optional notification as soon as a requested title is available.

TV
• Dedicated interface for Android TV and Google TV, made for the remote.

LOOK
• Several dark themes with your own accent color.

Jellycloud needs your own Jellyfin server. The app does not contain or provide any content. Jellycloud is an independent project and is not affiliated with the Jellyfin project.
```

## Kategorie, Kontakt, Preis

- **Kategorie:** Video-Player und -Editoren (Vorschlag; alternativ Unterhaltung).
- **E-Mail für den Eintrag** (Pflicht, öffentlich sichtbar): dieselbe Support-Adresse wie bei Apple. **Website:** jellycloud.de (freiwillig).
- **Preis:** kostenlos, keine In-App-Käufe, keine Werbung.

## App-Inhalte (Erklärungen in der Play Console)

| Punkt | Vorschlag | Begründung |
|---|---|---|
| Datenschutzerklärung | `https://jellycloud.de/datenschutz/` (vorher um Android ergänzen, siehe unten) | Pflicht für jede App |
| Werbung | Nein | keine Werbung in der App |
| App-Zugriff | „Alle oder einige Funktionen sind eingeschränkt“, mit Prüfzugang (siehe unten) | ohne Server nicht nutzbar |
| Altersfreigabe | Fragebogen: Kategorie „Alle anderen App-Typen“; die App selbst zeigt keine eigenen Inhalte, keine Interaktion zwischen Nutzern, kein Teilen des Standorts, keine Käufe | spielt nur ab, was auf dem eigenen Server liegt; die Stufe bestimmst du |
| Zielgruppe | 18 Jahre und älter | kein Angebot für Kinder; vermeidet die Pflichten des Familienprogramms |
| Datensicherheit | Daten erhoben: nur App-Aktivitäten durch Googles Cast-Bibliothek; „Keine Daten geteilt“ (Vorschlag, siehe unten) | „Keine Daten erhoben“ stimmt seit dem Übertragen auf Chromecast (1.2.134) nicht mehr |
| Nachrichten-App, Gesundheit, Finanzen, Behörden, COVID | Nein | trifft nicht zu |
| Vordergrunddienste, Vollbild-Intents, Standort, Fotos und Videos | nicht verwendet | die Play-Fassung verlangt nur Internet, Netzwerkstatus, Wachhalten (Wiedergabe) und Mitteilungen. `FOREGROUND_SERVICE` bringt Googles Cast-Bibliothek mit, startet aber keinen (kein `startForeground` in 22.3.1, keine `FOREGROUND_SERVICE_*`-Art) |

### Datensicherheit

Es gibt keinen Server des Entwicklers, keine Analyse, keine Werbung und kein Tracking. Die App
spricht nur mit den Servern, die der Nutzer selbst einträgt: dem eigenen Jellyfin-Server (Anmeldung, Listen, Bilder, Wiedergabe, Wiedergabestand)
und, wenn verbunden, dem eigenen Seerr-Server. Bilder von Seerr-Titeln kommen von image.tmdb.org. Trailer, IMDb- und TMDB-Links öffnen sich im
Browser oder in der YouTube-App. Die Play-Fassung fragt GitHub nicht nach Updates. Protokolle (Wiedergabe, Verbindung) bleiben auf dem Gerät
und verlassen es nur, wenn der Nutzer sie selbst teilt.

**Ausnahme Google Cast (seit 1.2.134):** Zum Übertragen nutzt die App Googles Cast-Bibliothek, und die schickt selbst Nutzungsdaten an Google: Ereignisse
der Gerätesuche und der Verbindung, Angaben zum Gerät und zur App, verschlüsselt und laut Google ohne Bezug zur Person; abschalten lässt sich das nicht
(<https://developers.google.com/cast/docs/android_sender/data_disclosure>). Die App öffnet die Bibliothek erst, wenn jemand die Geräteliste öffnet oder eine
Übertragung noch läuft: wer nie überträgt, schickt darüber nichts. Vorschlag nach dieser Seite: **App-Aktivitäten: erhoben, nicht geteilt, verschlüsselt
übertragen, Zweck Analysen, keine Löschung auf Anfrage**; zuständig für die Angaben ist laut Google allein, wer die App einreicht (Stand der Seite: 27.12.2026).
Das Übertragen selbst gibt dem Fernseher Adresse und Token des eigenen Servers, weil der Nutzer es so will.

Für alles andere liegt „nicht erhoben“ nahe; so geben es auch andere Jellyfin-Clients an. Google zählt aber jede Übertragung vom Gerät als
„Erhebung“, wenn sie nicht unter eine Ausnahme fällt. **Vor dem Eintragen Googles Erklärung zur Datensicherheit lesen** und dann entscheiden.
Wenn du dort etwas angibst: „Daten werden bei der Übertragung verschlüsselt“ nur mit Ja beantworten, wenn alle Verbindungen HTTPS sind. Die App
erlaubt bewusst auch `http://` für Server im Heimnetz.

### Prüfzugang (App-Zugriff, englisch zum Einfügen)

Die eckigen Klammern füllst du. Ein eigener Demo-Server mit frei lizenzierten Videos, nie dein eigener Server, nie echte Zugangsdaten.

```
Jellycloud is a client for Jellyfin, the open-source media server people run at home. The app has no content of its own and no account registration: it signs in to an existing account on the user's own Jellyfin server.

To review:
1. Open the app, enter the server address [address] and continue.
2. Sign in with user name [user] and password [password].
3. Home, Movies and Shows tabs, a title's detail page with Play, Search, and Settings in the profile menu (top right).

The Requests tab is optional and needs the user's own Seerr server; it is not needed for the review. The demo server contains only freely licensed sample videos.
```

## Datenschutzerklärung: Ergänzung für Android

Die Seite gilt bisher laut Kopf nur für iPhone, iPad, Apple TV und Mac und nennt den Schlüsselbund. Vorschlag für die Änderungen. Eintragen
musst du sie selbst auf der Webseite; die App ändert dabei nichts.

- **Kopf:** „Gilt für die App „Jellycloud“ auf iPhone, iPad, Apple TV, Mac und Android (Handy, Tablet, Fernseher).“
- **Abschnitt 2, neuer Absatz:** „Unter Android liegen Server-Adresse, Benutzername und Token sowie der Zugang zu Seerr verschlüsselt im
  Speicher der App, mit einem Schlüssel im Android Keystore. Die App schließt ihre Daten von der Sicherung des Systems aus. Die Protokolle
  (Wiedergabe und Verbindungsversuche) bleiben auf dem Gerät, löschen sich nach der eingestellten Frist und verlassen das Gerät nur, wenn du
  sie unter Einstellungen › Info selbst teilst.“
- **Abschnitt 3, neuer Punkt:** „GitHub (nur bei der Installation von GitHub, nicht bei Google Play): Die App fragt höchstens zweimal am Tag
  bei GitHub nach einer neuen Version (abschaltbar unter Einstellungen › Info). Dabei sieht GitHub deine IP-Adresse.“
- **Abschnitt 3, neuer Punkt (auch für Windows):** „Google Cast: Wenn du auf einen Fernseher überträgst, lädt das Gerät den Empfänger des Jellyfin-Projekts und
  spielt den Titel direkt von deinem Server. Dafür bekommt es die Adresse deines Servers und dein Zugangs-Token. Unter Android läuft die
  Übertragung über die Cast-Bibliothek von Google; sie übermittelt Google Nutzungsdaten zur Gerätesuche und Verbindung. Es gilt die
  Datenschutzerklärung von Google. Öffnest du die Geräteliste nie, geschieht nichts davon.“
- **Abschnitt 4, neuer Absatz „Google“:** „Wenn du die App über Google Play nutzt, kann Google nach deinen Einstellungen Absturz- und
  Nutzungsberichte erfassen. Das ist eine Funktion von Google; der Entwickler erhält davon nur, was Google in der Play Console bereitstellt.
  Es gilt die Datenschutzerklärung von Google.“
- **Englische Zusammenfassung:** „… on iPhone, iPad, Apple TV, Mac and Android … stored in the device's Keychain (on Android: encrypted with
  a key in the Android Keystore) … If you use Google Play, Google may collect crash and usage reports according to your settings. If you cast to
  a TV, the device receives your server address and access token; on Android this uses Google's Cast library, which sends usage data to Google.“
