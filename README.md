# Jellycloud Player

Die Oberfläche läuft in Electron, abgespielt wird mit **mpv**:
Direct Play ohne Transcoding, HDR10 / HLG / Dolby Vision, Audio-Passthrough (Dolby Digital, DTS, TrueHD, Atmos),
PGS-/ASS-Untertitel.

## Funktionen

- **Direct Play zuerst:** Das Geräteprofil meldet dem Server „alles abspielbar“. Nur wenn die Datei über der Bitratengrenze liegt
  (oder der Server nicht liefern kann), fällt der Client auf HLS-Transcode zurück. Im Heimnetz gibt es keine eigene Grenze, über das Internet
  gilt die Grenze des Servers immer zuerst, siehe *Bitratensteuerung*.
- **HDR:** mpv mit `gpu-next` (libplacebo) und D3D11. HDR-Ausgabe: Automatisch, Durchreichen oder Tone-Mapping nach SDR.
  Dolby Vision (Profil 5/8) wird über die RPU-Daten abgebildet, Profil 7 FEL nur als Basisschicht.
- **Audio:** WASAPI-Passthrough für AC3/E-AC3/DTS/DTS-HD/TrueHD, optional exklusiv (für Bitstream von TrueHD/DTS-HD).
  Die App erkennt das Ausgabegerät (Kanalzahl, Bauart) und wählt danach Stereo oder Surround, siehe *Ton-Ausgabe und Kanalerkennung*.
- **Oberfläche wie Apple TV:** Hero-Banner und Reihen vor allem mit **Neuzugängen** (Banner: nur Neues, Filme und Serien abwechselnd; darunter ganz oben *Weiterschauen* und *Als Nächstes*, dann *Neu in Filme*, *Neu in Serien*, Favoriten), Poster-Raster mit **Tags wie in der Apple-App** (auf Karten die Auflösung, siehe *Tags*) und dem Fortschritt eines angefangenen Films als Ring,
  Detailseite mit Version, Audio und Untertiteln vor dem Start, Staffeln und Folgen, Besetzung, die übrigen Titel seiner Kollektionen, Informationen; jede Karte hat ein **Kontextmenü**
  (Rechtsklick, langes Drücken; siehe *Detailseite und Kontextmenü*).
- **Player:** eigene Steuerung im Liquid-Glass-Stil (Seekbar mit Trickplay-Vorschau, Kapitel, *Intro überspringen*, Rückblick und Vorschau automatisch,
  Bildschirm **Nächste Folge** mit Countdown (im Abspann läuft das Bild klein weiter), Sprache und Untertitel gehen in die nächste Folge mit, **Folgen und Staffeln der Serie** zum Wechseln, Tags wie die Apple-App, Tempo, *Qualität & Bildformat*, *Ton und Untertitel* mit Verzögerung und Größe, Technik-Info). Untertitel
  weichen der Steuerleiste aus. Alle Panels passen ohne Scrollen (zweispaltig bzw. verdichtet).
- **Anpassbar:** Designs wie in der Apple-App (Midnight, Graphite, AMOLED, Midnight Blue; nur dunkle), **Akzentfarbe für Buttons usw.** (Farbfelder,
  Farbwähler, Hex-Code), Postergröße, Glas-Effekte, Sprache (DE/EN). Ecken (18 px) und Bewegung sind fest: Bewegung nimmt allein die Systemeinstellung *Bewegung reduzieren* (Windows: *Animationseffekte*) zurück (src/renderer/js/motion.js), seit 1.2.22 wie die Apple-App ganz: kein Aufsteigen, Schimmern oder Zoom, nur Ein- und Ausblenden.
- **Konto:** Anmeldung mit Benutzer/Passwort oder Quick Connect, mehrere Server, Token per Windows-DPAPI verschlüsselt.
  Seit 1.2.7 wie die Apple-App: Anmeldung mit Marke (Logo, Schriftzug), Kapselfeldern und dem Quick-Connect-Code in Ziffernkacheln; **Quick Connect für
  andere Geräte** (den Code eines anderen Geräts eingeben und bestätigen, ohne Passwort); Profile mit eigenem Namen, neuer Serveradresse (nur derselbe
  Server, das Profil bleibt angemeldet), einer zweiten (externen) Adresse und Entfernen; **Verbindungsprüfung** beim Start, Profilwechsel und bei der Rückkehr in die App.
  Fortschritt, „gesehen“ und Favoriten werden mit dem Server synchronisiert.
- **Trailer:** Auf der Detailseite und im Banner der Startseite läuft der Trailer im Hintergrund, sofort und leise (siehe *Trailer*).
- **Verwaltung für Administratoren:** Server (Info, Bibliotheken durchsuchen, Neustart, Herunterfahren), Aufgaben, Aktivität, Benutzer, Metadaten bearbeiten, identifizieren, Einträge löschen (siehe *Verwaltung*).
- **Lange Untertitel-Listen:** Ab 9 Spuren ordnet die Auswahl auf der Detailseite und das Spur-Panel im Player die Untertitel nach Sprache: gleich zu sehen sind die bevorzugten Sprachen (eingestellte Untertitelsprache, Oberfläche, Tonspur, Englisch) und die gewählte Spur, der Rest steckt hinter *Weitere Sprachen*.
- **Anfragen:** Titel, die es noch nicht gibt, lassen sich über Seerr anfragen (siehe *Anfragen mit Seerr*). Mit Seerr zeigt die Startseite die Reihen *Top 10 Filme*, *Top 10 Serien* und *Filme im Trend*; ohne Seerr gibt es sie nicht (seit 1.2.14, siehe *Anfragen mit Seerr*).
- **Mitteilungen:** Mit Seerr meldet die App, wenn sich bei deinen Anfragen etwas tut (genehmigt, abgelehnt, fehlgeschlagen, erste Folgen, verfügbar; als Verwalter auch neue Anfragen anderer): ein roter Punkt am Profil, unter *Profil › Mitteilungen* öffnet sich die Liste; auf Wunsch auch als Benachrichtigung von Windows bzw. Android, solange die App läuft (siehe *Mitteilungen*).
- **Auf diesem Gerät fortsetzen:** Läuft auf einem anderen Gerät deines Kontos gerade ein Film oder eine Folge (Jellycloud auf iPhone, Apple TV, Android …), steht auf *Start*, *Filme*, *Serien* und *Anfragen* unten eine Kapsel: von hier aus anhalten und fortsetzen oder die Wiedergabe an derselben Stelle hierher holen. Umgekehrt lässt sich eine Wiedergabe hier von einem anderen Gerät übernehmen (siehe *Auf diesem Gerät fortsetzen*).
- **Übertragen auf Chromecast:** Das Cast-Zeichen in der oberen Leiste und im Player zeigt die Geräte mit Google Cast im selben Netz. Der Fernseher holt den Film selbst vom Jellyfin-Server; die App wird zur Fernbedienung (Pause, Springen, nächste Folge, Ton, Untertitel, Lautstärke) und holt ihn an derselben Stelle zurück. Eine Serie läuft dort auch ohne die App weiter (siehe *Übertragen auf Chromecast*).
- **Probleme melden:** Auf der Detailseite öffnet *Problem melden* im Menü „…“ ein Fenster, in dem sich zu Video, Ton, Untertiteln oder Sonstigem ein Problem an Seerr melden lässt, der Kommentar ist freiwillig (siehe *Probleme an Seerr melden*).
- **Discord Rich Presence:** Zeigt in Discord, was du gerade schaust, mit Poster, Folge und Fortschritt und einem Namen, den du selbst wählst (siehe *Discord Rich Presence*). Aus, bis du es einschaltest; die Discord-Anwendung ist eingebaut, es ist keine Einrichtung nötig.
- **Startseite anpassen:** *Einstellungen > Startseite*: Banner an oder aus, Zahl der Folien, Zeitraum der Top 10, Reihen ein- und ausschalten und umsortieren (siehe *Startseite anpassen*).
- **Neu laden:** F5, *Profil › Neu laden*, Metadaten vom Server aktualisieren lassen (siehe *Neu laden und Metadaten*).
- **Autostart:** Optional mit Windows starten, auf Wunsch minimiert.
- **Startanimation:** Beim Start zeichnet sich das Logo, dann fährt die Kamera durch es hindurch in die Oberfläche (siehe *Startanimation*). Immer an (wie in der Apple-App), bei *Bewegung reduzieren* eine ruhige Fassung.

## Starten (Entwicklung)

```bash
npm install
npm start
```

## mpv

mpv ist **fest in die App eingebaut** und nicht einstellbar: Es gibt keine Pfadauswahl, keinen Suchlauf im `PATH`, keine eigene `mpv.conf`
und keine freien mpv-Optionen. Im Projekt liegt unter `vendor\mpv\` ein mpv-Windows-Build (shinchiro, mpv 0.41.0 vom 2026-11-01, von
<https://mpv.io/installation/> verlinkt, SHA-256 `7a887a10…ba110` gegen die GitHub-Angabe geprüft). Der Installer packt ihn mit ein (`resources\mpv`).
Die Einstellungen steuern nur sinnvolle Optionen (HDR, Hardware-Dekodierung, Ton, Untertitel usw.); die App übersetzt sie in mpv-Parameter.
Eine andere mpv-Version einzubauen ist Entwicklersache: `mpv.exe` samt DLLs in `vendor\mpv\` ersetzen und den Installer neu bauen.

mpv steht unter GPL/LGPL (<https://github.com/mpv-player/mpv>). Wer den Installer weitergibt, muss die Lizenzbedingungen von mpv und seinen
Bibliotheken einhalten.

## Aussehen

- **App-Symbol (seit 1.2.142):** dasselbe Symbol wie die Apple-App: ein Play-Dreieck aus Glas auf einem Verlauf von Lila (oben) über dunkel zu Blau (unten). Die Vorlagen liegen in
  `build/symbol/`: `symbol.png` (von Apples Icon Composer gezeichnet), `verlauf.png` (der Verlauf allein) und `play.svg` (der Umriss). `npm run icon` (`tools/make-icon.js`)
  erzeugt daraus `build/icon.ico` (Taskleiste, Fenster, Installer, Verknüpfung; jede Größe, die Windows bei 100 bis 200 % Skalierung braucht, liegt fertig darin, sonst rechnet
  Windows sie selbst, mit Treppen an den Schrägen) und die Startsymbole der Android-App: altes und rundes Symbol, das adaptive aus zwei Ebenen (Verlauf und Dreieck, die Maske
  des Startbildschirms gibt die Form vor) und den einfarbigen Umriss für Symbole in den Farben des Hintergrunds (Android 13). Das Banner im Startbildschirm des Fernsehers zeigt
  weiter die Wolke mit Schriftzug, ebenso Titelbild und TV-Banner für Google Play (Vorlagen in `build/marke/`); auch das kleine Symbol der Mitteilungen auf
  Android bleibt die Wolke. Der Kurzbefehl *Weiterschauen* zeigt das Abspielen im Kreis (vorher das Dreieck allein, das jetzt das App-Symbol ist). 1.2.30 bis 1.2.141 war es eine weiße Glaswolke mit
  Play-Symbol auf demselben Verlauf, 1.2.27 bis 1.2.29 ein lila-blaues Glasquadrat mit leuchtender Wolke.
- **Logo in der Oberfläche:** eine weiße Wolke als Umriss mit Play-Symbol und Leuchten, wie das Logo der Startanimation, auf dem Anmeldebildschirm und unter *Info*, jeweils mit Leuchten in der Akzentfarbe (`.brand-mark`);
  bis 1.2.26 war auch das App-Symbol diese Wolke, freistehend auf transparentem Grund;
  (Bis 0.0.43 war das App-Symbol eine silberne Wolke mit dunklem Rand ohne Leuchten.)
- **Banner der Startseite (seit 1.2.32, Build 98 der Apple-App: „soll mehr Fläche einnehmen“):** Desktop 88 % der Fensterhöhe, höchstens 940 statt 860 px
  (größere Bildschirme bekommen mehr Banner); Handy (Kompaktansicht) 84 statt 78 %, höchstens 800 px, mit mindestens 75 px bis zur Reiterleiste für die
  Überschrift der ersten Reihe; Fernseher unverändert.
- **Standardfarbe:** neutrales Silberweiß (`#f5f5f7`) wie bei Apple TV für Buttons, Navigation, Fortschritt und Markierungen. Die Farbe ist unter *Erscheinungsbild* frei wählbar: seit 1.2.6 dieselben acht Farbfelder wie in der
  Apple-App (Silber, Königsblau, Violett, Rosa, Rot, Orange, Grün, Türkis; `SWATCHES` in `accent.js`, Namen DE/EN), dazu Farbwähler und Hex-Code; eine früher gewählte Farbe, die kein Feld mehr ist, bleibt als eigene Farbe. Die Regeln stehen in `src/shared/accent.js`
  und gelten für Oberfläche und Player gleich: Weiß, Grau und Schwarz passen sich dem Theme an (auf einem hellen Grund würde Weiß zu Fast-Schwarz, sonst wären
  Buttons unsichtbar); helle Akzente bekommen dunkle Schrift und eine abgedunkelte Tönung für durchscheinende Auswahlzustände (`--accent-rgb`);
  Text und Icons in Akzentfarbe werden so weit aufgehellt bzw. abgedunkelt, dass der Kontrast mindestens 4,5:1 beträgt (`--accent-fg`).
  Bestehende Installationen mit dem alten Standard-Blau bekommen einmalig das neue Silberweiß (Konfigurationsversion 3); eine danach bewusst
  gewählte Farbe bleibt.
- **Hintergrundton:** Eine Detailseite nimmt dezent die Farbe ihres Bilds auf (13 % bei Midnight, bei AMOLED weniger); die übrigen Seiten haben
  den *Ambient Glow* (siehe dort). Die Farbe kommt aus dem Blurhash des Servers (`ImageBlurHashes`, ohne Bild zu laden); fehlt er, bleibt der
  Hintergrund neutral. Abschaltbar unter *Erscheinungsbild* („Hintergrund der Detailseite aus dem Bild“). Umsetzung: `ambient.js`, `color.js`,
  CSS-Eigenschaften `--tint`, `--tint-amt`, `--page`.
- **Kopfzeile:** Unter der Windows-Titelzeile stehen alle fünf Reiter mit Symbol und Text sowie das Profil in einer mittigen Glaskapsel. Auf *Start*, *Filme*, *Serien* und *Anfragen* kommt bei aktiven Streams *Läuft gerade* hinzu. Gibt es ein Update, steht es in der rechten Ecke in einer eigenen Kapsel aus demselben Glas („Update verfügbar“, darunter die Version). Die Titelzeile und der freie Platz neben der Navigation dienen als Ziehfläche. Seit 1.2.144 nimmt jeder Punkt der Kapsel Klicks an, auch zwischen den Knöpfen und an ihrem Rand (siehe *Obere Leiste anklickbar*).
  Windows und Android verwenden gemeinsame SVG-Pfade aus [Phosphor Icons](https://github.com/phosphor-icons/core) (MIT, siehe `THIRD-PARTY.txt`). Android übernimmt die Pfade beim Build aus `src/renderer/js/phosphor.json`.
  Seit 1.2.129 kommen alle Symbole beider Apps aus diesem Satz, auch im Player und an den Kurzbefehlen des App-Symbols; eigene Zeichen sind nur noch das Logo und die
  Fensterknöpfe. Ein neues Symbol gehört zuerst in `phosphor.json`; `test/icons.test.js` meldet fehlende, doppelte und unbenutzte.
- **Fünf Reiter wie die Apple-App (seit 1.2.8, Plan P9):** *Start, Filme, Serien, Anfragen, Suche*, immer alle fünf, auch ohne Seerr (die Leiste ändert ihre Breite nicht
  beim Einrichten oder Ausfall von Seerr); am Desktop in der Kapsel, in der kompakten Ansicht unten (ohne Reiter *Einstellungen*). **Strg+1** bis **Strg+5** wählen sie,
  ein Klick auf den gewählten Reiter führt an den Anfang seiner Seite, auf Detailseiten und in den Einstellungen bleibt der Reiter gewählt, aus dem man kam.
  Reihenfolge und Regeln stehen an einer Stelle (`src/shared/nav.js`).
  - *Filme* und *Serien* zeigen **alle Bibliotheken ihrer Art** mit einer Wahl neben dem Titel (nur bei mehr als einer; gemerkt je Reiter): Filme mit Bibliotheken
    ohne Art und gemischten, dahinter Heim- und Musikvideos (bleiben unter Windows und Android erreichbar, Entscheidung E6) und zuletzt die **Kollektionen**; Serien mit
    gemischten. Eine von der Startseite geöffnete Mediathek („Neu in …“) zeigt weiter genau diese, mit dem Ambient Glow der Mediatheken.
  - *Anfragen* zeigt ohne Seerr „Seerr nicht verbunden“ mit *Seerr verbinden*, sonst die Übersicht der Anfragen (seit 1.2.10) bzw. den Stand von Seerr
    (siehe *Anfragen mit Seerr*).
  - *Suche* (seit 1.2.13, Plan P14, wie die Apple-App): ein **zweiter Klick** auf den gewählten Reiter gibt dem Suchfeld den Fokus (auf dem Handy die Tastatur), der
    Suchtext bleibt; der erste Tipp öffnet auf dem Handy keine Tastatur (am Desktop steht der Fokus wie bisher gleich im Feld). Ist aus der Suche eine Detailseite
    offen, führt der Reiter mit dem Suchtext zur Suche zurück. **Strg+K** und **/** springen ins Suchfeld, in der offenen Suche ohne den Text zu verlieren.
- **Suche (seit 1.2.13, Plan P14, wie `SearchView` der Apple-App):** gesucht wird, wenn die Eingabe **350 ms** ruht (Enter sofort); eine veraltete Antwort wird
  verworfen (die Anfrage selbst läuft am Server zu Ende). Zuerst die Treffer der Mediathek (nach Art), darunter **unabhängig** die Treffer von Seerr unter
  *Nicht in der Bibliothek* („Über Seerr anfragen“): abgeglichen über **TMDB-Nummer und Art**, nie über den Titel (die Suche fragt dafür `ProviderIds` mit ab);
  was Seerr als vorhanden kennt oder unter den Treffern der Mediathek steht, fehlt, **teilweise vorhandene Serien bleiben** anfragbar. Was die Seite ohne Treffer
  sagt, entscheidet eine Stelle (`src/shared/search-status.js`): „Keine Ergebnisse für …“ und ein Fehler gelten **nur für den beantworteten Text**, beim
  Weitertippen heißt es „Suche läuft …“; Treffer bleiben stehen, bis die neue Suche antwortet. Ein Ausfall von Seerr oder der Mediathek ersetzt die Treffer der
  anderen Seite nie durch eine Fehlerseite (kleiner Hinweis darüber, bei der Mediathek mit *Erneut versuchen*). Nach einer Anfrage aus der Suche lädt nur Seerr neu.
  Tests: `test/search.test.js` (die sechs Fälle aus `SearchStatusTests`, Abgleichfälle), Szenario `search-page.js` (Port 8988), `web-mode.js` (Reiter auf dem Handy).
  - **Profilmenü** am Profilsymbol: Profile (Haken beim aktiven, darunter „Aktiv · Adresse“; ein Tipp auf ein anderes wechselt), *Mitteilungen* mit der Anzahl ungelesener Einträge, *Quick Connect*,
    *Server oder Profil hinzufügen*, *Verwaltung* (nur Administratoren), *Einstellungen*, *Neu laden*, zuletzt *Abmelden* in Rot mit Rückfrage. Haken und Symbole stehen in einer Spalte.
  - **Menüs (seit 1.2.92, Windows):** alle Menüs (`openMenu`) und das Mitteilungs-Panel (`openPanel`) teilen eine dichte, ruhige Fläche aus der Farbe des
    Themes (`--pop-fill`; ein buntes Plakat dahinter färbt sie nicht), Radius 20, Einträge 36 px mit Radius 14. Die Wahl trägt nur einen schlichten Haken
    (kein Kreis, keine Fläche); hervorgehoben ist genau ein Eintrag, beim Zeigen oder mit der Tastatur. Mit der Maus geöffnet liegt der Fokus zuerst auf dem
    Menü selbst (nichts leuchtet), die erste Pfeiltaste geht zur Wahl. Ein Menü ragt nie über die Kante seines Knopfes hinaus (`placePopover` wechselt am
    Seitenrand die Kante), A–Z und Genres in Spalten nach Inhalt; der Knopf trägt `aria-expanded` und steht gedrückt da, solange sein Menü offen ist.
    Szenario `library-letters.js` (Lage, Maße, Öffnen mit der Maus).
  - Szenario `nav-shell.js`; die kompakten Größen 412 × 891, 360 × 740 und 800 × 411 prüft `web-mode.js`.
- **Apple-TV-Stil:** neutrales Dunkel ohne Blaustich (Apple-Grautöne), großer Hero mit dem Inhalt unten links und Seitenpunkten in einer Glaskapsel
  unten mittig, Reihentitel mit Pfeil (führt zur ganzen Bibliothek), Karten mit größerem Radius, die sich beim Zeigen heben, zur Maus neigen
  und einen Glanzpunkt bekommen (`attachTilt` in `ui.js`; bei *Bewegung reduzieren* bleibt das Bild gerade), Fokusring weiß statt in der Akzentfarbe.
  Die Akzentfarbe bleibt für Buttons, Fortschritt und Markierungen.
- **Kein Scrollbalken (seit 1.1.4):** Die Oberfläche hat nirgends einen sichtbaren Scrollbalken (weder am Fensterrand noch in Menüs, Dialogen und Listen), wie bei Netflix und Apple TV; es bleibt auch kein 12-px-Streifen reserviert, der Inhalt nutzt die volle Breite.
  Gescrollt wird mit Mausrad, Touchpad, Fingern und Tastatur (Bild hoch/runter, Pos1/Ende, Leertaste; `#view` ist fokussierbar). Umsetzung: `* { scrollbar-width: none; }` und `::-webkit-scrollbar { display: none; }` am Anfang von `app.css`; wer eine eigene Breite braucht, muss `scrollbar-width: none` selbst setzen (Klassenregeln schlagen die allgemeine).
  Ausnahme: die Popups im Player-Overlay (Spuren, Info, Folgenliste) haben noch ihren schmalen, durchscheinenden Balken. Szenario `no-scrollbar.js`.
- **Pfeile der Kartenreihen (seit 1.2.98 wie am Mac, Apple Build 147):** Jede waagerechte Reihe hat links und rechts einen runden Glasknopf (44 px, mittig auf dem Bild der Karte),
  auch die **Besetzung** (vorher ging sie nur mit Umschalt und Mausrad). Zu sehen sind sie nur, solange die Maus auf der Reihe steht, und nur in die Richtung, in die es weitergeht; am Ende der Reihe
  ist der Pfeil fort und nimmt keinen Klick an. Ein Klick **blättert an Kartenkanten**: die erste Karte, die rechts nicht ganz zu sehen war, steht danach links am Rand der Reihe (zurück ebenso), nie
  mehr als ein Fenster weit, keine Karte wird übersprungen; bleibt nur der leere Rand hinter der letzten Karte, geht es gleich ans Ende. Ein zweiter Klick während der Bewegung geht von ihrem Ziel
  weiter (Doppelklick: zwei Schritte). Bei „Bewegung reduzieren“ ohne Gleiten. Bis 1.2.97 ging ein Klick 86 % der Fensterbreite weit und endete, wo es sich ergab. Regel in
  `src/shared/card-rows.js` (`reach`, `target`; Tests `test/card-rows.test.js`), Baustein `rowBody` in `ui.js` auf dem Kern `pager.js`. Die Pfeile bleiben eine Hilfe für die Maus: mit der Tastatur geht man die Karten durch.
- **Pfeile an den Staffel-Reitern (seit 1.2.110, Windows):** Mit vielen Staffeln ist die Reiterzeile breiter als ihr Platz; bis 1.2.109 war das nicht zu sehen, und bewegen ließ sie sich nur mit einem
  waagerechten Mausrad. Auf der Detailseite und in der Folgenliste des Players hat sie jetzt dieselben Pfeile wie die Kartenreihen, kleiner (30 px), nur beim Zeigen und nur in die Richtung, in die es
  weitergeht, deckend und ohne Weichzeichner. Der gewählte Reiter steht immer ganz im Bild: beim Öffnen einer späten Staffel und nach einer neuen Fensterbreite sofort, nach der Wahl eines angeschnittenen
  gleitend (bei „Bewegung reduzieren“ ohne Gleiten). Wie viel die Pfeile verdecken, sagt das CSS der Zeile mit `scroll-padding`; was darunter liegt, gilt als nicht zu sehen. Baustein `tabRow` in
  `src/renderer/js/pager.js` (App und Player), Regel `reveal` und `target(…, cover)` in `card-rows.js`. In der Kompakt- und der TV-Form gibt es keine Pfeile. Die Navigation oben bekommt keine: sie ist
  keine Reihe zum Blättern und passt auch in das schmalste Fenster (920 px). Szenarien `row-arrows.js`, `player-episodes.js`.
- **Auftritt der Karten einer Reihe (seit 1.2.98, Apple 147.1):** 35 ms von Karte zu Karte; stehen mehr als acht im Bild (breites Fenster), 280 ms geteilt durch ihre Zahl, eine breite Reihe braucht also
  nicht länger als eine schmale (`riseStepMs`, die Reihe setzt `--rise-step`). Android rechnet ebenso (`RiseRule.rowStepMs`), dort tritt außerdem jede Karte im Bild auf (bis 1.2.97 nur die ersten
  acht: auf einem breiten Tablet stand die neunte schon da, während die vorderen einblendeten) und nach dem ersten Rollen nichts mehr (`RiseGate`: Reihen der Startseite und der Personenseite, Karten
  einer Reihe). Szenario `row-arrows.js`, Android `RowRiseTest`.
- **Platzhalter in Eingabefeldern (seit 1.2.98, Apple 147.9):** 30 % der hellen Schrift, bei „Kontrast erhöhen“ 55 % (`--placeholder`); die Suche behält Weiß mit 45 %.
- **Android, Handy und Tablet (seit 1.2.102, Apple Build 145 und 147):**
  - **Startseite:** Das Banner bleibt hinter der Kopfzeile sichtbar; ihre Fläche kommt erst, wenn der Block des Banners (Logo oder Titel, Angaben, Knöpfe) ihre Unterkante erreicht (145.13, `HomeStore.barSurfaceAt`;
    bis 1.2.101 deckte sie schon nach 8 dp Rollweg). Die Abdunklung für den Seitentitel sitzt an der Kopfzeile statt am Bild und geht mit der Fläche. Kommt über dem Sichtbaren eine Reihe dazu, geht eine oder ändert
    sie sich (Top 10, Seerr-Reihen), bleibt die oberste Reihe unter der Kopfzeile stehen (140.8, `HomeStore.heldRow`; bis 1.2.101 hielt die Liste ihren ersten Eintrag fest, auch wenn er schon hinter der Kopfzeile
    lag). Tablet im niedrigen Fenster (Querformat, geteilter Bildschirm): das Banner lässt immer 80 dp für die erste Reihe (147.8/147.24, `HomeStore.bannerHeight`; bis 1.2.101 war es mindestens 704 dp hoch).
  - **Folgenzeile:** Langes Drücken öffnet das Menü überall auf der Zeile (Rand, Abstand, Bild, Text), ein Tipp auf das Bild spielt, ein Tipp daneben öffnet die Folge; die Welle füllt die runde Zeile (145.1). Bis
    1.2.101 hing das lange Drücken nur an der Textspalte, Rand und Abstand der Zeile nahmen nichts an.
  - **Mediathek:** Das Raster hält am Ende so viel Platz frei, wie die stehende Kapsel über der Reiterleiste hoch ist („Filter und Sortierung merken?“, „Filter zurücksetzen“; gemessen, `StandingCapsules`), und gibt
    ihn nicht zurück, solange die Seite steht (145.19). Bis 1.2.101 hielt nur die gefilterte Mediathek feste 64 dp frei: die Frage verdeckte die letzte Zeile, wenn nur die Sortierung geändert war.
  - **Tastatur:** Seiten mit Eingabefeldern enden über der Tastatur (Unterseiten der Einstellungen, Profil bearbeiten, Quick Connect bestätigen, Problemmeldung): das Feld mit der Einfügemarke bleibt im Bild, der
    Knopf darunter lässt sich herrollen (147.21). Bis 1.2.101 reichten sie unter die Tastatur. Die Blätter (Problem melden, Farbe des Glow) sind dafür nicht geprüft.
  - Tests: `HomeBannerRulesTest`, `HomeHeaderTest`, `EpisodeRowTest`, `KeyboardSpaceTest`, `LibraryTest.platzFuerDieStehendeKapsel`, `ShellTest.tabletMitLeisteUnten`; Tastatur und Fenstergrößen nachgebildet
    (Robolectric), **nicht** am Gerät geprüft.
- **„Bewegung reduzieren“ und Start des Players (seit 1.2.103, Apple Build 145 und 147):**
  - **Windows, Durchsicht:** Ein Schreiber im Fenster hält fest, was sich bei „Bewegung reduzieren“ noch bewegt (laufende Animationen und Übergänge, deren Bilder sich in Lage oder Größe unterscheiden),
    auf allen Seiten, in allen Bereichen der Einstellungen, in Menüs, Rückfrage, Profilmenü, Player und Pausenbildschirm (145.21). Acht Reste sind fort: die Pfeile der Kartenreihen rücken nicht mehr ein, der
    Abspielknopf der Karte und die Farbfelder wachsen nicht, die Punkte des Banners ändern ihre Breite ohne Übergang, „Gesehen“ und der Favorit hüpfen nicht, die Schrift „Gesehen“ blendet nur, im Player
    wachsen die Knöpfe der Zahlenfelder nicht und die schwebenden Knöpfe („Intro überspringen“, „Nächste Folge“) wandern nicht mit der Leiste. Erlaubt bleiben der Ladekreis, der laufende Punkt des Banners,
    die Markierung der Navigation und der Regler der Zeitleiste (sie zeigen einen Stand an).
  - **Windows, Player beim Start (147.20):** Die Leiste blendet erst mit dem Titel ein und gleich in ihrer endgültigen Form. Bei einer Folge stehen „Nächste Folge“ und „Folgen“ vom ersten Bild an da, grau
    und ohne Wirkung, bis die Folgenliste da ist (`episodes: null` = lädt, `[]` = keine); kennt der Player die Folgen der Serie schon (gleicher Server, gleiches Profil), gelten beide sofort. Bis 1.2.102
    stand die Leiste schon während des Ladens da, und beide Knöpfe kamen nach rund einer halben Sekunde dazu und schoben die anderen zur Seite. „Teile“ (mehrteilige Filme) kann weiter später kommen.
  - **Windows, Kopfzeile der Einstellungen (147.23):** nachgemessen, nichts zu ändern: gerollt deckt die Kopfzeile über ihre ganze Höhe (Glas mit Weichzeichner), die Liste der Bereiche bleibt darunter stehen.
  - **Android:** „Animationen entfernen“ und der Kontrast des Systems wirken sofort, ohne Neustart der App (`rememberSystemMotionReduced`, `rememberSystemIncreasedContrast`; bis 1.2.102 las die App beide
    einmal). Der Hinweis einer ganzen Seite mit „Erneut versuchen“ (`PageStatus`) bleibt im niedrigen Fenster (Handy quer, geteilter Bildschirm) über Reiterleiste und stehender Kapsel frei: mittig im
    freien Bereich, sonst nach oben gerückt, und rollbar, wenn er nicht hineinpasst (147.19/147.25, Regel `PageStatusRule.place`). Die flüchtige Kapsel nach einem vergeblichen Versuch („Server antwortet
    nicht“) kann den Knopf dort für rund vier Sekunden verdecken; ein Tipp nimmt sie fort.
  - Szenarien `motion-reduced.js`, `player-bar-start.js`, `settings-spacing.js`; Android `SystemAccessibilityTest`, `PageStatusRuleTest`, `ConnectionTroubleFlowTest`. Android **nicht** am Gerät geprüft; der
    Android-Player ist für 145.21 und 147.20 nur gelesen (nur Ansichts-Animatoren, die der Skala des Systems folgen; Ton- und Untertitelknopf hängen bei Direktwiedergabe an der Meldung von Media3).
- **Android TV: Menü „…“, Mitteilungen, Kopfleiste (seit 1.2.105, Apple Build 145 und 147):**
  - **Detailseite (145.23):** „…“ ist der letzte runde Knopf neben „Abspielen“ (Filme und Folgen, sobald die Dateien bekannt sind). Seine Glaskarte zeigt „Teil“, „Version“, „Ton“ und „Untertitel“, je mit
    dem gewählten Wert und einem Pfeil; Auswählen wechselt in derselben Karte ins Untermenü mit Haken an der Wahl. Eine Wahl schließt die Karte, der Fokus steht wieder auf „…“. Bis 1.2.104 standen dafür
    Felder in einer Reihe unter dem Bild. Die übrigen Aktionen (Von vorn, Trailer, Favorit, Gesehen, Problem melden) bleiben eigene runde Knöpfe.
  - **„Zurück“ je Ebene (B145-J):** in jedem Menü mit Untermenüs (Filter der Mediathek, „Liste und Filter“ in Entdecken, „…“) schließt „Zurück“ der Fernbedienung zuerst das Untermenü; der Fokus steht dann
    auf dessen Eintrag (`SubmenuState`, `PanelFocus.RETURN`), auch wenn im Hauptmenü eine andere Zeile den Haken trägt. Erst der nächste Druck schließt die Karte. Handy und Tablet unverändert: Zurück und ein
    Tipp daneben schließen das Menü, wie bei Android.
  - **Mitteilungen (B145-I):** eigene Seite im Aufbau der Einstellungen (`TvNotifications`): oben die Zeilen „Alle als gelesen markieren“ (nur mit Ungelesenem) und „Alle entfernen“ (rot), darunter je
    Mitteilung eine Zeile über die Breite mit Plakat (46 × 69 dp), Überschrift, Text, Stand und Zeit; mit dem Fokus weiß mit dunkler Schrift. Der Fokus beginnt auf der ersten Mitteilung. Auswählen öffnet
    den Titel, zurück liegt der Fokus wieder auf der Mitteilung; langes Drücken zeigt „Als gelesen/ungelesen markieren“ und „Entfernen“ in der Glaskarte an der Zeile. Verschwindet die Zeile mit dem Fokus,
    bekommt ihn die an ihrem Platz; ist die Seite danach leer, steht er auf dem gewählten Reiter der oberen Leiste (dorthin fällt er von selbst, der Test hält es fest). Gebaut wird nur, was im Bild steht (bis zu 100 Mitteilungen). Bis 1.2.104 der Aufbau des Handys mit „Mehr“ im Kopf,
    der Fokus begann dort.
  - **Kopfleiste mit einem Knopf (147.26):** die Glasleiste der runden Knöpfe zählt ihre Knöpfe selbst; ein einzelner steht in einem Kreis (bis 1.2.104 ein Oval, 4 dp breiter als hoch), etwa unter Anfragen
    ohne das Recht, alle Anfragen zu sehen.
  - Tests: `TvTest` (`mehrMenueMitUntermenues`, `mitteilungenAufDemFernseher`, `kopfleisteMitEinemKnopf`, `buchstabenInDerTafel`), `MenuFocusTest`; nachgebildet in Robolectric, **nicht** auf einem Fernseher
    geprüft. Eigene Auslegung, wo Apples Quelltext nicht lesbar war: „…“ trägt nur die Spurwahl, und die Schriftgrößen der Mitteilungszeile folgen den Zeilen der Einstellungen.
- **Android TV: der Fokus wartet auf eine Seite, die lange lädt (seit 1.2.106):** öffnet man eine Seite, deren Inhalt erst vom Server kommt (Person, Seerr-Titel), geht der Fokus in sie, sobald sie etwas zum
  Wählen hat, auch wenn das lange dauert. Bis 1.2.105 fragte die App nur 300 Bilder lang (rund 5 s bei 60 Hz); danach blieb der Fokus auf dem Reiter der oberen Leiste, und die Leiste stand über der Seite.
  Nach den ersten 300 Bildern schaut die App nur noch, wenn sich an der Oberfläche etwas ändert (`afterEachChange` in `StackHost`); eine Seite ohne Wählbares kostet nichts. Führt der Nutzer den Fokus in
  der Leiste inzwischen selbst (links, rechts, Auswählen: `TvBarFocus.led`), bleibt er dort, und „nach unten“ führt in die Seite. Tests `TvTest` (`fokusWartetAufEineLangsameSeite`,
  `gefuehrterFokusBleibtInDerLeiste`) und `TvBarRuleTest`; **nicht** auf einem Fernseher geprüft.
- **Android: „Läuft gerade“ ist mit dem Tipp zu (seit 1.2.107):** ein Tipp auf einen Titel im Blatt schließt es verbindlich, das Gleiten nach unten ist nur noch die Bewegung dazu. Bis 1.2.106 galt es erst
  als zu, wenn die Bewegung zu Ende war. Endete sie vorher (ein Finger hält das Blatt an, oder die Startseite geht, bevor es unten ist), blieb es gemerkt offen und ging bei der Rückkehr auf die Startseite von
  selbst wieder auf; so einmal in einem Testlauf unter Last gesehen. Solange es gleitet, zeigt es die Streams vom Tipp (vorher leerte sich die Liste mitten in der Bewegung, weil die Abfrage mit der neuen
  Seite ruht). Test `HandoffFlowTest.tippAufTitelSchliesstDasBlattEndgueltig` (stellt den angehaltenen Fall nach; der Auslöser im Testlauf selbst ließ sich nicht nachstellen).
- **Seerr-Titel: Ton-Knopf des Trailers (seit 1.2.108, Windows):** läuft auf der Seite eines Seerr-Titels der Trailer im Hintergrund, steht sein Ton-Knopf wie auf der Detailseite am Ende der Knopfreihe
  (Klick: Ton an und aus; Darübergehen: Lautstärke, auch mit dem Mausrad; der Wert wird gespeichert), und im Menü „…“ steht „Trailer ausblenden“. Bis 1.2.107 hängte die Seite den Knopf nie ein: der
  Trailer lief dort, wie er eingestellt war, und ließ sich weder laut noch leise stellen. Die Knopfreihe zeichnet sich nach jeder Antwort von Seerr neu (Anfrage, Kontingent, Abgleich mit der Mediathek);
  der Ton-Knopf bleibt dabei derselbe und blendet nicht neu ein. Szenario `seerr-trailer.js` (gegen echtes YouTube).
- **Trailer, freier Blick: die Seite unter dem Kopf bleibt stehen (seit 1.2.109, Windows):** läuft der Trailer eine Weile ohne Bedienung, blenden nur noch die Knöpfe aus. Handlung, Staffeln und Folgen,
  Besetzung und ähnliche Titel bleiben sichtbar und bedienbar, auf der Detailseite wie auf der Seite eines Seerr-Titels. Logo, Angabenzeile und Tags gleiten an die Stelle der Knöpfe, direkt über die Handlung
  (links oder mittig, je nach Stil); die Handlung steht deshalb nicht mehr zusätzlich beim Logo. Der Übergang unten in die Seite bleibt, wie er mit laufendem Trailer ist, damit sie auch über hellen Szenen
  lesbar ist. Bei „Bewegung reduzieren“ gleitet das Logo nicht, es blendet um. Bis 1.2.108 verschwand alles unter dem Kopf. Szenarien `trailer-corner.js`, `trailer.js`, `trailer-series.js`, `seerr-trailer.js`.
- **Seerr, Beispiel der internen Adresse (seit 1.2.112, Windows):** das leere Feld *Interne Adresse* (Einstellungen > Seerr) nennt als Beispiel auch eine Domain mit https, nicht nur eine Adresse im
  Heimnetz. Angenommen wurden Domains schon vorher. Szenario `second-address.js` prüft, dass der Text in beiden Sprachen auch im schmalsten Fenster ganz zu lesen ist.
- **Seerr-Titel: „In Seerr öffnen“ (seit 1.2.113, Windows, Handy und Tablet):** im Menü „…“ der Seite eines Seerr-Titels, hinter „Merken“ und „Trailer“. Öffnet die Seite des Titels bei Seerr
  (`<Seerr-Adresse>/movie/<Nummer>` bzw. `/tv/<Nummer>`) im Browser, über die Adresse, die gerade antwortet (intern oder extern; beim Klick gefragt). In der Adresse stehen nie Zugangsdaten. Am Fernseher
  gibt es den Eintrag nicht (dort ist meist kein Browser). Tests `external-links.test.js`, `ExternalLinksTest`, `SeerrFlowTest`, Szenarien `seerr-title.js` und `second-address.js`.
- **Quick Connect ist eine eigene Seite (seit 1.2.114, Windows):** öffnet man die Maske auf der Startseite, ist von der App darunter nichts mehr zu sehen. Bis 1.2.113 schien das Banner durch: die Maske
  blendet die App über `visibility` aus, und die aktive Folie setzte das für sich wieder auf sichtbar (`.hero-slide.active`, jetzt `inherit`). *Abbrechen* und Escape führen an dieselbe Stelle zurück,
  auch bei gerollter Startseite. Szenario `quick-connect.js`.
- **Android TV: Kopfzeile unter Anfragen, Glasleiste, Anmeldung (seit 1.2.115, Apple Build 122 und 132):**
  - **Anfragen (132.4):** die runden Knöpfe der Kopfzeile öffnen Menüs wie unter Filme und Serien. *Ansicht*: „Meine Anfragen“ und „Verwalten“ (nur mit dem Recht, alle Anfragen zu sehen), darunter
    „Gemeldete Probleme“ (nur mit dem Recht dazu; ohne beides gibt es den Knopf nicht). *Anzeige*: „Offen“ und „Abgeschlossen“. Der Fokus beginnt auf der gewählten Zeile und steht nach der Wahl wieder auf
    dem Knopf; „nach oben“ führt in die obere Leiste. Bis 1.2.114 schalteten die Knöpfe um, ohne zu zeigen, was es gibt, und die Probleme hatten einen dritten Knopf. Wird das Recht entzogen, während
    „Verwalten“ gewählt ist, gelten wieder die eigenen Anfragen.
  - **Glasleiste (132.11):** die Leiste der Knöpfe ist dasselbe Glas wie die obere Leiste (`tvBarGlass`); bis 1.2.114 war sie heller und ohne Schatten.
  - **Anmeldung (132.7):** der Fokus steht im ersten Feld, das noch fehlt: ohne gemerkte Adresse im Server-Feld, nach dem Abmelden im Benutzernamen (bis 1.2.114 auch
    dann im Server-Feld). Mit Startanimation setzt ihn die App erst, wenn sie gegangen ist (ein Feld mit Fokus öffnet die Tastatur).
  - **„Erneut versuchen“ (122.3):** „nach unten“ aus der oberen Leiste erreicht den Knopf in der Mitte der Seite von jedem Reiter aus, unter Filme und Serien über die Knöpfe der Kopfzeile. Das ging schon
    vorher; ein Test hält es jetzt fest.
  - Tests `TvTest` (`anfragenKopfzeileMitMenues`, `anmeldungHatDenFokus`, `knopfInDerMitteVonJedemReiter`); nachgebildet in Robolectric, **nicht** auf einem Fernseher geprüft.
- **Personen ohne Foto:** runde Scheibe in der Akzentfarbe mit Initialen (Klasse `noimg`).
- **Design-Grundlagen wie in der Apple-App (seit 1.2.6, Paket P5):** Werte als Tokens am Anfang von `app.css` (und für den Player in `player.css`):
  - *Feste Farben:* Fehler und Gefahr `--danger-fg` #ff6b86, Punkt für Ungelesenes `--badge` #ff4245 (für die Mitteilungen), **Schalter „an“ fest grün** `--switch-on`
    #34c759 mit weißem Knopf, nie in der Akzentfarbe (Silberweiß wäre vom Knopf nicht zu unterscheiden).
  - *Bewegung:* keine Kurve mit Überschwinger mehr (`--ease-spring` entfällt, Verschieben mit `--ease`); lange, gestaltete Bewegungen (Startanimation) behalten ihre Werte.
  - *Drücken:* eine Reaktion für jeden Knopf (`PressFeedback`): sofort 0,94 und Deckkraft 0,72 (0,1 s), weich zurück (0,3 s); breite Knöpfe und Menüzeilen 0,97;
    Karten federn auf 0,95 ein und dunkeln kurz ab. Eigene CSS-Eigenschaft `scale` (verträgt sich mit Hebung und Einblenden), Übergang `--press-tr` am Knopf;
    während des Drückens wächst der unsichtbare Trefferstreifen (`::before`) so weit, wie der Knopf schrumpft, damit ein Klick am Rand nicht verloren geht.
  - *Knöpfe und Felder:* Kapseln, 48 hoch (`--control-h`), 20 seitlich; Hauptknopf in der Akzentfarbe, zweiter Knopf als Glasfläche, Symbolknopf rund 46, gesperrt 50 %;
    `.sm` nur in Werkzeugleisten, `.xl` nur für *Abspielen*. Felder gleich hoch wie die Knöpfe (Anmeldung, Seerr), mehrzeilige behalten ihre Form;
    fehlerhafte Eingabe (`.invalid` oder `aria-invalid`) mit Kontur 1,5 in der Fehlerfarbe.
  - *Glas mit Weichzeichner nur an schwebenden Bedienelementen* (Kopfleiste samt Update-Kapsel, Navigation, Menüs, Hinweise, Pfeile der Reihen, Seitenpunkte, Tab-Leiste; Entscheidung E11):
    Segment-Schalter, Suchfeld, Felder, Knöpfe und die Abdunklung hinter Fenstern sind ohne `backdrop-filter`.
  - *Kurze Hinweise* (seit 1.2.123 alle gleich, wie `NoticeCapsule` der Apple-App): `toast()` in `ui.js` und die wartenden Hinweise in `notice-capsule.js` („Verbunden über …“,
    „Neu: …“, „Aktualisiert auf Version …“) benutzen dieselbe Kapsel (`capsule.js`): unten in der Mitte, 56 hoch, Symbol links, ein Satz halbfett, eine
    Aktion als Knopf rechts. Es steht immer nur eine da; sie geht nach vier Sekunden (mit Knopf nicht, solange die Maus oder der Fokus darauf liegt), ein Klick blendet sie aus.
    Ein gewöhnlicher Hinweis kommt sofort und ersetzt den vorigen, die wartenden kommen danach der Reihe nach. Steht *Auf diesem Gerät fortsetzen*,
    stehen sie alle darüber.
  - *Gefundenes Update* (seit 1.2.129, Wunsch des Nutzers): eine Glaskapsel in der rechten Ecke der Kopfleiste (`update-capsule.js`, `.upd-cap`), aus demselben Glas und so hoch wie
    die Leiste in der Mitte: „Update verfügbar“, darunter die Version; beim Laden „Update wird geladen“, danach „Update bereit“. Sie bleibt, bis eine Suche kein Update mehr findet,
    und ist die einzige Meldung dafür. Ist neben der Leiste zu wenig Platz (Fenster unter rund 1100), bleibt ein runder Knopf mit Symbol, der Text steht dann im Tooltip.
  - *Kennzeichen:* nur der Punkt am Profil (`--badge`), unabhängig von Design und Akzentfarbe; die Zahl der neuen Mitteilungen steht nur im Profilmenü
    („n neue“). Am Reiter „Anfragen“ steht seit 1.2.126 keine Zahl mehr (Wunsch des Nutzers), auch nicht unter Android.
  - *Zustände:* ein Baustein `pageStatus()` in `ui.js` für Leer, Fehler (mit *Erneut versuchen*, während des Versuchs gesperrt) und Hinweis mit Hauptaktion; als ganze
    Seite in der Mitte des Inhaltsbereichs, der Knopf 18 darunter verschiebt den Hinweis nicht, die Fläche fängt keine Klicks ab; `inline` im Inhalt. Keine Seite baut
    ihren Leer- oder Fehlerzustand selbst (Startseite, Mediathek, Suche, Detailseite, Verwaltung). Laden zeigen die Seiten weiter mit Platzhaltern in Form des Inhalts.
    Mediathek: scheitert das Nachladen, bleibt das Geladene und der Fehler steht am Ende der Liste; nach einem Fehler lädt nichts von selbst nach.
  - Szenario `page-status.js`; Farbfelder und Schalter in `accent-look.js`.

## Konto, Profile und Quick Connect (seit 1.2.7)

Angeglichen an die Apple-App (Plan P8; Regeln in `src/shared/quick-connect.js` und `src/shared/backend.js`, Oberfläche in `views/login.js`, `views/quick-connect.js`,
`views/connect-parts.js` und *Einstellungen › Konto*):

- **Anmeldung:** Marke (Logo 132, Schriftzug *JELLYCLOUD*, ein Satz), drei Kapselfelder ohne Beschriftung darüber, *Anmelden* erst mit Adresse und Benutzer,
  *Mit Quick Connect anmelden* als zweiter Knopf. Ein Fehler markiert das betroffene Feld (Adresse oder Benutzer und Passwort). Quick Connect ersetzt die Maske:
  Glaskarte (Rundung 22) mit dem Code in sechs Ziffernkacheln (42 × 54), „Warte auf Bestätigung …“, *Zurück* bringt die Maske mit den Eingaben wieder.
  Beim Hinzufügen steht *Abbrechen* oben links.
- **Quick Connect für andere Geräte** (im **Profilmenü** am Profilsymbol, seit 1.2.8; in 1.2.7 unter *Einstellungen › Konto*): den sechsstelligen Code eingeben, den ein anderes Gerät
  unter „Mit Quick Connect anmelden“ zeigt, und *Bestätigen* (`POST /QuickConnect/Authorize?code=&userId=`). Die Maske liegt über der ganzen App (darunter
  verdeckt, gesperrt und ohne Tastenkürzel, der Trailer der Startseite hält an), zeigt immer, **als wer und wo** angemeldet wird, und meldet: Code ungültig oder
  abgelaufen, schon bestätigt, Quick Connect am Server aus (mit *Erneut prüfen*), Server nicht erreichbar, keine Antwort in der Frist, Anmeldung abgelaufen.
  Eine Bestätigung zur Zeit; ein spätes Ergebnis nach dem Schließen ändert nichts. **Der Code wird nirgends gespeichert oder protokolliert** und ist nach dem
  Erfolg und beim Schließen weg.
- **Profile:** eigener Name (nur auf diesem Gerät), neue Serveradresse nur für **denselben** Server (gleiche Kennung aus `/System/Info/Public`, die Anmeldung gilt
  dort; die Anmeldung geht nie an einen Server mit anderer Kennung); Name, Seerr-Sitzung und Reihen der Startseite ziehen mit. Ein Profil gehört seit 1.2.129 zu Server
  und Benutzer: wer sich unter einer anderen Adresse desselben Servers anmeldet, bekommt kein zweites Profil, sie wird zur externen Adresse des vorhandenen. Leitet eine
  gespeicherte Adresse inzwischen auf https oder zu einem anderen Rechner um, ersetzt die App sie von selbst, wenn dort derselbe Server antwortet (gefragt wird ohne
  Anmeldung; einer Umleitung von https auf http folgt sie nie). Entfernen meldet das Profil mit
  seiner eigenen Anmeldung am Server ab (Rückfrage). *Abmelden* fragt nach und erklärt, dass nur dieses Profil mit seiner Seerr-Anmeldung geht.
- **Verbindungsprüfung** (`checkConnection`): Jellyfin `/Users/Me` und Seerr `/status` + `/auth/me` nebeneinander, je Adresse **eine** Frist von 5 s, dann die
  zweite; bei Netzfehlern wird nichts gelöscht. Anlässe: Start, Profilwechsel, Rückkehr in die App (Fenster wieder sichtbar), Wechsel des Netzes, Ende der
  Wiedergabe, *Erneut versuchen* und jede Anfrage, die an der Verbindung scheitert, auch wenn die Seite den Fehler für sich behält.
  Seit 1.2.9 wartet der Start nur auf Jellyfin (`checkConnection({ seerr: false })`), Seerr meldet sich über `seerrCheck` nach.
- **Ausfall und Rückkehr** (seit 1.2.139): schweigt die erste Adresse, bleibt ihre Frage noch bis 30 s offen, je Dienst höchstens eine (`askAddress` in
  `backend.js`): ein Server, der erst aufwacht oder immer langsam ist, kommt damit trotzdem an. Solange ein Dienst nicht antwortet, fragt **ein** Takt für die ganze
  App ihn still nach, 10 s nach dem Ende der vorigen Prüfung (`pulseAsks` in `connection-trouble.js`, `pulse` in `connection.js`); er ruht ohne Anmeldung, bei
  verdecktem Fenster und während der Wiedergabe. Ist der Player weg, auch nach einem gescheiterten Start, fragt er sofort. Was eine Seite schon geladen hat,
  bleibt solange stehen. Ist der Dienst wieder da, auch unter der anderen Adresse oder nach einem bloßen Aussetzer, holen die Seiten einmal
  still nach, was ausblieb, gescheiterte Bilder erscheinen, der Kanal der Fernsteuerung verbindet sofort neu, und nichts springt. Nachgeladen wird nur, wenn seit
  dem letzten Mal eine weitere Anfrage scheiterte (`missed`): eine, die auf Dauer scheitert, lädt nichts im Kreis.
- **Wechsel der Adresse mitten in der App:** was an der alten noch wartet, bricht ab und geht sofort an die neue (`whileUsed` in `jellyfin.js`, Code `MOVED`; nur
  Lesendes). „Verbunden über … (extern)“ erscheint erst, wenn es drei Sekunden dabei bleibt: ein Server, der nur etwas länger brauchte, ist dann schon still zurück.
- Der Stand steht unter *Konto › Verbindung*. **Abgelaufen** ist eine Anmeldung seit 1.2.129 erst, wenn der eigene Server sie ablehnt: auf ein 401 fragt die App
  `/Users/Me` und, lehnt auch das ab, die Kennung des Servers ohne Token (`askJellyfin` in `backend.js`, `explainRefusal` in `connection.js`). Gilt sie noch, fehlt dem
  Konto nur eine Berechtigung; antwortet dort ein anderer Server (fremdes WLAN mit derselben Adresse), versucht sie die zweite Adresse, und das Profil bleibt angemeldet.
- **Selbst signierte Zertifikate** (seit 1.2.127 für Jellyfin **und** Seerr, `createServerFetch` in `src/main/net-fetch.js`): vertraut Windows dem Zertifikat eines
  Servers nicht, sagt das die Meldung, und *Trotzdem verbinden* schaltet *Netzwerk › Selbst signierte Zertifikate* ein und versucht es gleich noch einmal
  (`connectProblem` in `trouble.js`; Anmeldung, Seerr, Adresse ändern). Electron merkt sich das Urteil über ein Zertifikat je Netz-Sitzung; die Verbindungen zu den
  eigenen Servern laufen dann deshalb über eine eigene Sitzung, die nur die Rechner annimmt, die die App selbst angesprochen hat. Bilder von TMDB und
  Updates prüfen immer streng. Ausnahme: der WebSocket der Fernsteuerung (siehe *Auf diesem Gerät fortsetzen*).
- **Start ohne Server:** statt der Anmeldung „Server nicht erreichbar“ mit *Erneut versuchen* und dem Weg zu einem anderen Profil; die Anmeldung bleibt.
  Antwortet er wieder, geht die App von selbst auf.
- Szenario `quick-connect.js`; Unit-Tests `quick-connect.test.js` (13 Fälle der Apple-App), `profiles.test.js`, `server-address.test.js` (7 Fälle der Apple-App).

## Einstellungen

**Reihenfolge wie die Apple-App (seit 1.2.22, Plan P23):** Konto; Wiedergabe, Sprache & Untertitel, Netzwerk (der „Player“ der Apple-App); Bild & HDR und Ton (nur
Windows); Erscheinungsbild, Startseite; Anfragen (Seerr), Mitteilungen; Discord (nur Windows); Allgemein; Info. Ohne Bereich in der Adresse öffnet das Konto.
Auf dem Handy eine Liste in vier Gruppen (Konto; Wiedergabe; Darstellung; Anfragen & App). Was eine Plattform nicht hat, steht dort nicht.

**Einstellung ohne Wirkung im gewählten Zusammenhang** (Regel der Apple-App): die Zeile bleibt sichtbar, ist ausgegraut, nimmt nichts an, und unter der
Gruppe steht in einem Satz warum (`dependent` in `views/settings-parts.js`). So bei der Untertitelsprache („Vorgabe des Servers“, „Aus“; die Regel
`JCMedia.subtitleModeNeedsLanguage` wählt auch die Spur, Fälle aus `TrackChoiceTests` in `test/track-choice.test.js`), *Automatisch springen*, den
Trailer-Einstellungen ohne automatisches Abspielen, *Anzeigen nach* ohne Pausenbildschirm, der Bitratengrenze ohne Transcoding, *WASAPI exklusiv*
ohne Passthrough und *Minimiert starten* ohne Autostart. Unter dem Untertitel-Modus steht ein Hinweis je Modus. Unteroptionen des Banners
(*wechselt automatisch*, *Folien*) stehen nur mit Banner da. Geprüft: `tools/shots/settings-rules.js`.

Bereiche im Einzelnen, orientiert an dem, was verbreitete Mediaplayer und mpv-Frontends anbieten:

| Bereich | Auswahl |
| --- | --- |
| Erscheinungsbild | Design (Midnight, Graphite, AMOLED, Midnight Blue), Akzentfarbe (Farbfelder, Farbwähler, Hex), **Ambient Glow**, Postergröße, Glas-Effekte, Sprache |
| Startseite | **Banner** (an/aus, wechselt automatisch, Folien 3 bis 10), **Top 10** (Zeitraum, „Aktuell“) und **Reihen** (jede ein- und ausschaltbar, mit Pfeilen umsortieren, je Profil; ohne Seerr stehen die Seerr-Reihen gesperrt da), Zurücksetzen |
| Bild & HDR | HDR-Ausgabe, Tone-Mapping-Verfahren, Spitzenhelligkeit, Hardware-Dekodierung, Grafik-API (D3D11/Vulkan), Skalierungsqualität, Video-Sync, Bewegungsglättung, Debanding, Zeilensprung, Helligkeit/Kontrast/Sättigung/Gamma |
| Ton | Ausgabegerät (mit Anzeige des erkannten Geräts), Kanäle (Auto/Stereo/5.1/7.1), Passthrough (nur digitale Ausgänge), WASAPI exklusiv, Nachtmodus |
| Sprache & Untertitel | Audiosprache, Untertitel-Modus (Server/Aus/Erzwungen/Immer/Intelligent), Untertitelsprache, Größe, Position, Farbe, Umrandung (Android: Schalter), Hintergrundkasten, Fett, Schriftart (nur Windows), ASS-Stil, Live-Vorschau |
| Wiedergabe | **Trailer** (automatisch, stumm starten, Verzögerung, Knöpfe ausblenden, Lautstärke, Qualität bis 4K), nächste Folge automatisch, **Überspringen** (Intro und Abspann: Knopf zeigen/Automatisch/Aus, Rückblick und Vorschau: Automatisch/Aus, *Automatisch springen* sofort oder nach 3/5/8/10 s), **Standardbild** (Automatisch/Einpassen/Füllen/Dehnen), Rücksprung beim Fortsetzen; nur Windows: Vollbild beim Start, Sprungweiten, Mausrad, Pausenbildschirm, Pause beim Minimieren, Bildschirm anlassen |
| Netzwerk | Grenze des Servers (mit *Prüfen*), Bitratengrenze (Stufen und Namen wie im Player: *Automatisch*, *4K* 40, *1080p hoch* 20, *1080p* 8, *720p* 4, *480p* 2 Mbit/s); nur Windows: Transcoding erlauben, Puffergröße, Vorausladen, selbstsignierte Zertifikate (für Jellyfin und Seerr) |
| Anfragen (Seerr) | Verbindung zu Seerr **für das aktive Profil**: Stand mit Hinweis, Adresse (vorbelegt), Anmeldung mit einem Jellyfin-Konto (vorbelegt, änderbar), *Erneut prüfen*, *Trennen* mit Rückfrage, *Erneut anmelden* bei abgelaufener Sitzung |
| Discord | **Rich Presence** (zeigt, was du schaust): Schalter, Verbindung testen, Statuszeile, **Name in Discord** (frei wählbar, Knopf *Servername*), Poster-Quelle (Automatisch/TMDB/Server/Kein), Titel verbergen, Link zur Titelseite (Knopf und anklickbarer Titel), optional eine eigene Application-ID mit Anleitung |
| Allgemein | mpv-Status (nur Anzeige), **mit Windows starten**, **minimiert starten**, Fenster merken, Spoilerschutz, Bildspeicher leeren, alles zurücksetzen |
| Konto, Info | **Aktuelles Profil** (Server, Benutzer, Adresse, *Verbindung*), **Profile** (höchstens **vier** je Gerät wie in der Apple-App; ein gemerktes Profil meldet sich immer neu an, ältere über der Grenze bleiben; ein Tipp öffnet *Name*, *Serveradresse*, *Wechseln*, *Entfernen*), *Server oder Profil hinzufügen*, *Abmelden* mit Rückfrage (Quick Connect für andere Geräte liegt im Profilmenü); Tastenkürzel |

## Ton-Ausgabe und Kanalerkennung

Surround-Ton auf einer Stereo-Anlage führte früher zu Stille: Ein Bitstream (AC3/DTS) kommt bei Geräten ohne Decoder nicht an, und Mittel-/Surround-Kanäle
landen auf nicht vorhandenen Lautsprechern. `src/main/audio-output.js` fragt deshalb beim Start im Hintergrund die Windows-Wiedergabegeräte ab
(Core Audio über einen einmaligen PowerShell-Aufruf, ohne Native-Modul): Kanalzahl des Mixers und Bauart des Ausgangs (Lautsprecher, Kopfhörer, HDMI, S/PDIF ...).
Daraus ergibt sich bei **Kanäle: Auto**:

| Gerät | Ergebnis |
| --- | --- |
| Kopfhörer, Headset, Stereo-Mixer (2 Kanäle) | Stereo-Downmix |
| 6 oder 8 Kanäle (AV-Receiver per HDMI, Surround-Klinke) | Kanalzahl des Geräts |
| Gerät nicht erkannt | wie bisher `auto-safe` (Windows entscheidet) |

Weitere Regeln:

- **Passthrough nur an digitalen Ausgängen** (HDMI, S/PDIF). An Kopfhörern und Lautsprechern bleibt er aus, auch wenn er eingeschaltet ist
  (die Einstellungen zeigen das an). Gewählte Kanäle (Stereo/5.1/7.1) gelten immer.
- **Spurwahl:** Bei Stereo-Ausgabe wird, wenn vorhanden, die Stereo-Spur derselben Sprache genommen (kein Kommentar), sonst die Surround-Spur heruntergemischt.
- **Transcode:** Der Server bekommt bei Stereo-Ausgabe `MaxAudioChannels: 2` und mischt selbst herunter.
- **Rückfall:** Öffnet mpv die Tonausgabe nicht (Gerät lehnt Bitstream, exklusiven Modus oder die Kanalzahl ab) und das Bild läuft trotzdem, schaltet der Player nach
  wenigen Sekunden selbst auf PCM-Stereo im gemeinsamen Modus um und zeigt einen Hinweis. Die Tonspur wählt er dabei neu: mpv legt sie ab, wenn die Ausgabe scheitert, und eine neu geöffnete
  Ausgabe allein bringt sie nicht zurück (bis 1.2.128 blieb der Film danach stumm).
- **Kein Decoder** (seit 1.2.129): Kann mpv Ton oder Bild nicht lesen, spielt es sonst still oder schwarz weiter. Der Player erkennt es am Protokoll von mpv und lässt den Server umwandeln, mit einem
  Hinweis; darf der Server das nicht, steht da, dass sich Bild oder Ton auf diesem Gerät nicht abspielen lässt.
- **Im Player umschaltbar:** *Ton und Untertitel → Kanäle* (Auto / Stereo / 5.1 / 7.1) wirkt sofort und gilt bis zum Ende der Wiedergabe. Die Technik-Info zeigt, was mpv
  tatsächlich ausgibt (z. B. „stereo · 48 kHz“ oder „Bitstream“).

Grenze: Ob die in Windows eingestellte Lautsprecherkonfiguration der angeschlossenen Anlage entspricht (z. B. 5.1 eingestellt, aber nur zwei Lautsprecher), kann die App nicht wissen.
Dann hilft der Umschalter im Player oder die feste Wahl *Stereo* in den Einstellungen.

## Transcoding

Direct Play bleibt der Normalfall. Läuft über den Server ein HLS-Transcode (Bitratengrenze oder Rückfall), gilt:

- **Spuren und Untertitel wechseln:** Im Transcode steckt nur die angeforderte Tonspur im Strom. Die Spurliste kommt daher vom Server; ein Wechsel lädt den Eintrag an der
  aktuellen Position neu (neue PlaybackInfo, der alte Transcode wird beendet). Die beim Start gewählte Sprache wird gleich mit angefragt, sodass Anzeige und Ton übereinstimmen.
  Textuntertitel liefert der Server als eigene Datei, Bilduntertitel brennt er ein. Was in der nächsten Folge spielt: siehe *Sprache und Untertitel in der nächsten Folge*.
- **Dateien neben dem Film** (seit 1.2.129): Ton und Bilduntertitel in eigenen Dateien kann nur der Server einmischen. Sie stehen an ihrer Stelle im Menü, wenn er umwandeln darf; ihre Wahl plant neu,
  die Wahl einer Spur der Datei führt zurück zu Direct Play. Blendet der Server Untertitel aus, zählt die App sie beim Zuordnen mit (`fileStreams` in `src/main/profile.js`).
- **Qualität im Player:** Der Reglerknopf in der rechten Leiste öffnet *Qualität* mit den Stufen der Apple-App: *Automatisch*, *4K* 40, *1080p hoch* 20,
  *1080p* 8, *720p* 4, *480p* 2 Mbit/s. Hat der Server eine Grenze für das Internet, nennt *Automatisch* sie („bis 11 Mbit/s“, seit 1.2.95 wie Apple
  Build 122) und darunter stehen nur die Stufen bis zu ihr; einen eigenen Eintrag *Grenze des Servers* gibt es nicht mehr. Die Wahl lädt an der aktuellen
  Position neu. Sie gilt bis zum Ende der Wiedergabe (auch für folgende Folgen); die Einstellung *Bitratengrenze* bleibt der Standard für den nächsten
  Start; liegt sie außerhalb der Stufen (10 oder 5 Mbit/s aus Versionen bis 1.2.124), steht sie als eigene Zeile im Menü und bleibt dort, auch wenn im Player etwas anderes
  gewählt wird. Ist *Transcoding erlauben* aus (nur Windows), fehlt der Abschnitt. Android hat dasselbe Menü seit 1.2.95 (*Qualität & Bildformat* in der Kapsel des
  Players, im Querformat mit weichem Rand als Hinweis auf weitere Einträge). Dort bleiben beim Neuladen auch die im Direct Play gewählte Tonspur und
  der Untertitel erhalten: `FileTracks` ordnet die Spuren der Datei den Stream-Nummern des Servers zu (dieselbe Regel wie `mpvTrackId` unter Windows),
  und eine Pause bleibt eine Pause.
- **Automatischer Rückfall:** Scheitert Direct Play beim Öffnen (Format, Server, Netz), fordert der Player einmal einen Transcode an derselben Stelle an
  (nur wenn *Transcoding erlauben* an ist), sonst erscheint die Fehlermeldung.
- **Ohne Umwandlung** (*Transcoding erlauben* aus, nur Windows): Es läuft nur, was direkt läuft, sonst nennt eine Meldung den Grund und die Einstellung. Seit 1.2.129
  hält die App das selbst ein: Jellyfin nennt auch mit `EnableTranscoding: false` eine Adresse für die Umwandlung, wenn ein Titel nicht direkt läuft, und bis 1.2.128
  spielte die App sie. Ton und Bilduntertitel in eigenen Dateien fehlen dann im Menü. Darf nur das Konto nicht umwandeln lassen, fragen beide Apps einmal mit den Spuren
  der Datei neu.
- **Schnelle Sprünge** (Pfeiltasten, Sprungknöpfe) werden im Transcode zu einem Sprung zusammengefasst, weil jeder Sprung beim Server eine neue Codierung startet.
- **Genaue Sprünge** (unter Windows seit 1.2.128): Vor und zurück geht es genau so weit wie eingestellt, wie auf der Zeitleiste, unter Android und in der Apple-App; mehrere schnelle
  Drucke zählen vom Ziel des vorigen (`seekBy` in `src/main/mpv.js`). Vorher endete ein Sprung beim direkten Abspielen am nächsten Schlüsselbild. x264 und x265 setzen oft
  nur alle zehn Sekunden eins, aus 10 s wurden so bis zu 20. Der Preis, gemessen mit dem mitgelieferten mpv ohne Grafikkarte: 0,27 statt 0,08 s bis zum Bild bei 1080p,
  0,37 statt 0,10 s bei 4K. In der Pause bleibt nach einem Sprung hinter den Schluss das letzte Bild stehen, bis der Film weiterlaufen soll; dann ist er zu Ende. Hat die
  Datei Ton, meldet mpv dieses Ende nicht, bis 1.2.129 blieb das Bild deshalb auch nach *Weiter* stehen; seitdem fragt die App danach. Tests mit dem echten mpv in
  `test/mpv-real.test.js`.
- **Warten auf das Bild** (seit 1.2.128): Auch nach einem Sprung erscheint der Kreisel, sobald das neue Bild länger als einen Augenblick braucht (`seeking` von mpv), und
  die Zeitleiste steht solange. Vorher stand nur das alte Bild da, und die Zeit lief schon weiter. Wie bei Apple und Android ohne Text.
- **Sprungknöpfe drehen** (seit 1.2.99, wie die Apple-App seit Build 146): Bei jedem Sprung dreht der Pfeilkreis des Knopfes einmal in Pfeilrichtung
  (zurück gegen, vor mit dem Uhrzeigersinn, 0,48 s), die Zahl darin bleibt stehen. Ein zweiter Druck während der Drehung hängt eine weitere an, statt
  von vorn zu beginnen: gezählt wird in ganzen Drehungen, in Ruhe steht der Pfeil immer aufrecht. Unter Windows drehen die Knöpfe auch bei `J` und `L`
  (dieselben Sprünge), nicht bei den Pfeiltasten (kleiner Sprung); `jump` in `src/player/player.js` setzt `rotate` am Kreis (`svg > g`), den Übergang
  macht `.ibtn.jump` in `player.css`. Android: `JumpTurn` im Player-Modul, der Pfeil ist eine eigene Ansicht über der Zahl. *Bewegung reduzieren*
  (Windows) bzw. *Animationen entfernen* (Android): keine Drehung, der Kreis blendet nur kurz ab.
- **Kurze Netzabbrüche** beim direkten Abspielen (seit 1.2.128) merkt man nicht: mpv liest solche Dateien mit FFmpeg statt mit seinem eigenen curl, verbindet sich mit
  wachsendem Abstand neu und liest an derselben Stelle weiter, während der Puffer läuft (gemessen: Ausfälle bis 25 s und Antworten 502 bis 504 eines Proxys). Bis
  1.2.127 wirkte die Einstellung dafür nicht: mpv holt HTTP über curl, das nach Millisekunden aufgibt. Kommt 25 s lang nichts mehr an, lädt der Player neu (siehe
  *Abgerissener Strom*); sucht mpv nur lange, etwa in einer Aufnahme ohne Index, wartet er weiter. Bei curl bleiben der Strom des Umwandlers (FFmpeg überspränge
  dort nach einem längeren Ausfall Stücke des Films) und Aufnahmen ohne Index (`.ts`) über https (FFmpeg baut für jede der vielen Anfragen eine neue Verbindung
  auf). Einer Weiterleitung folgt FFmpeg nicht, denn es schickte das Token auch an einen fremden Rechner: dann öffnet der Player dieselbe Adresse mit curl, das es dort weglässt. Schweigt der
  Server, endet auch dieser Versuch eine Minute nach dem Start (curl wartete ohne Ende), und der Player weicht aus oder nennt den Fehler.
- **Zertifikate für mpv** (seit 1.2.128, `src/main/certificates.js`): mpv vertraut bei https allem, was auch die App annimmt. Vorher fragte es nur Windows, und Anmeldung
  und Bilder gingen, aber kein Film startete, wenn Windows die Wurzel noch nicht kannte (auf einem frischen PC fehlen viele; gemessen mit SSL.com, das auch für
  Cloudflare ausstellt, HARICA, Certum, SwissSign und Buypass) oder der Server nur sein eigenes Zertifikat ohne die Zwischenstellen schickt (Chromium holt sie sich,
  mpv nicht). Jetzt bekommt mpv die Wurzeln von Mozilla und Windows und die Kette, mit der Chromium den Server geprüft hat (`chain` in `net-fetch.js`), in
  `certificates.pem` im Datenordner; geschrieben wird die Datei nur, wenn sich etwas ändert.

## Zurück-Taste und Beenden

Die Bedienung wartet nie auf den Server. *Zurück* (Knopf, Esc, Backspace, Maus-Seitentaste) zeigt sofort einen Ladekreis und beendet mpv, die „Stopped“-Meldung mit der
Position geht im Hintergrund an den Server (Zeitgrenze 8 s). Die Listen „Weiterschauen“ und „Als Nächstes“ laden erst neu, wenn die Position angekommen ist (höchstens 1,5 s Wartezeit,
bei langsamem Server ein zweites Mal danach). Seit 1.2.36 geschieht das an Ort und Stelle wie nach „Gesehen“ im Kontextmenü (`itemStateChanged` mit Folge und Serie): die Seite
darunter wird nicht neu aufgebaut, keine Platzhalter, kein Sprung an den Anfang (vorher lud sie sichtbar bis zu zweimal). Szenario `player-close.js`. Ein Start, der beim Schließen noch lädt, wird still abgebrochen. Beim Beenden der App wartet sie kurz auf die letzte Meldung.

## Stream-Beendigung

**Seit 1.2.19 (Plan P20, nach `Playback/PlaybackLifecycle.swift` und `Notizen/stream-beendigung.md` der Apple-App).** Findet keine beabsichtigte
Wiedergabe mehr statt, endet die Sitzung beim Server spätestens nach 30 Sekunden; sonst liefe ein Strom (und beim Server eine Umsetzung) weiter, nachdem
der Rechner eingeschlafen oder die App verlassen worden ist. Beendet wird immer über den vorhandenen Weg des Schließens (Stelle und `Playing/Stopped` an
den Server, dann das Ende der eigenen Umsetzung), genau einmal; Anhalten, Springen, Puffern und Spurwechsel berühren die Regel nicht.

- **Gemeinsame Regel** (`src/shared/lifecycle.js`): beabsichtigt ist eine Wiedergabe, solange die App vorne ist (spielend oder angehalten) oder sie außerhalb
  der App weiterläuft. Beim Verlassen wird die Stelle gesichert, nach 20 s endet die Sitzung; wer früher zurückkommt, spielt weiter, wer nach mehr als
  30 s zurückkommt, findet den Player geschlossen. Ein Herzschlag alle 5 s bemerkt, dass das Gerät länger als 30 s geschlafen hat. Eine Frist gehört zu
  genau der Wiedergabe, für die sie begann: ein danach gestarteter Film wird von ihr nie beendet.
- **Windows** (`src/main/power.js`): wie auf dem Mac spielt ein Fenster, das nicht vorne ist, weiter (*Pause beim Minimieren* bleibt eine eigene
  Einstellung). Vor dem **Ruhezustand** (`powerMonitor` „suspend“) geht das Ende sofort hinaus und der Player schließt. Nach dem Aufwachen endet eine
  Wiedergabe, wenn der Rechner länger als 30 s geschlafen hat; als Schlaf zählen die Zeit zwischen „suspend“ und „resume“ und jede Lücke, in der der
  Hauptprozess nicht lief (Modern Standby friert Programme ein, ohne „suspend“ zu melden).
- **Android** (`PlayerActivity`): verlässt man den Player (Home, Sperren, andere App), hält er an, sichert die Stelle und schließt nach 20 s; nach mehr
  als 30 s Abwesenheit schließt er bei der Rückkehr.
- **Umsetzung des Servers beenden:** liefert der Server einen HLS-Strom (Transcode oder Direct Stream über `TranscodingUrl`), folgt dem Ende
  `DELETE /Videos/ActiveEncodings?deviceId=…&playSessionId=…` (vorher nur beim Transcode).
- Tests: `test/lifecycle.test.js` (die 20 Fälle aus `PlaybackLifecycleTests` und einer mehr), `test/power.test.js`; 18 Gegenproben. Szenario
  `back-latency.js` mit Ruhezustand während eines Transcodes und Aufwachen ohne Schlaf. **Nicht geprüft:** ein echter Ruhezustand des Rechners und
  Modern Standby, Android am Gerät.
- **Abgerissener Strom (seit 1.2.34):** Meldung „Wiedergabe stoppt nach rund 30 Sekunden“ (unterwegs, Transcode über HLS): laut Serverprotokoll schloss
  der Player selbst und meldete das Ende bei 34 s, erst danach beendete der Server ffmpeg. Meldet mpv das Dateiende, obwohl der Titel laut Jellyfin noch
  mehr als eine Minute bzw. 5 % läuft (`PlayerRules.streamInterrupted`), ist der Strom abgerissen und nicht der Film zu Ende: der Player lädt an derselben
  Stelle neu (Hinweis „Verbindung abgerissen, lädt an dieser Stelle neu“), höchstens zweimal kurz hintereinander, danach eine Meldung statt
  „am Ende beendet“ (sonst gälte der Film als gesehen). Bei Direct Play zählt das Ende der Datei, wie mpv sie kennt, auch wenn die Laufzeit bei
  Jellyfin abweicht. Nachgestellt mit dem eingebauten mpv: ein hängendes Segment lässt das Bild einfrieren, ein fehlendes überspringt mpv; warum der
  Strom beim Nutzer endete, zeigt erst das Wiedergabe-Protokoll. Seit 1.2.128 gilt dasselbe für einen Sprung, während der Server weg ist: mpv springt dann
  von sich aus auf das letzte Bild und meldet das Ende, und die Folge galt als gesehen. Jetzt lädt der Player am Ziel des Sprungs neu (`aim` in `mpv.js`), seit 1.2.130
  auch nach einem Sprung im Medienfenster von Windows.
- **Wiedergabe-Protokoll (seit 1.2.34, `src/main/playback-log.js`):** je Wiedergabe `logs\wiedergabe.log` im Datenordner (die vorige als
  `wiedergabe-vorher.log`), zu öffnen unter *Einstellungen › Info › Protokolle zeigen*: Titelart und Laufzeit, Methode (Direct Play, Transcode, HLS),
  Grenzen, Puffer, Dateiende, Neuladen, Befehle des Steuerkanals, **Grund des Endes** (Ende des Titels, Schließen, Fenster, Steuerkanal, mpv beendet) und
  Warnungen von mpv (`request_log_messages warn`; Wiederholungen zusammengefasst, höchstens 2000 Zeilen). Serveradressen werden zu `<server>`,
  seit 1.2.128 auch der bloße Name des Servers und IP-Adressen, Zugangsdaten in Adressen zu `***`; nichts geht ins Netz. Tests: `test/playback-log.test.js`, Szenario `stream-resume.js` (Test-mpv mit
  `FAKE_EOF_ONCE_AT`, `FAKE_EOF_EVERY`, `FAKE_STALL_AT`, `FAKE_LOST_SEEK`).
  **Seit 1.2.111 nennt die Zeile `titel` auch, warum so geliefert wird:** Datenrate der Datei und des Bildes (`datei`, `bild`, bit/s), die Gründe des
  Servers (`gruende`, aus `TranscodeReasons`, nie seine Adresse), eine angefragte kleinere Auflösung oder Datenrate des Tons (`kleiner`), seit 1.2.116 die Ziele
  des Servers für Bild und Ton (`zielBild`, `zielTon`) und ob er das Bild kopiert (`bildKopiert`), Ton- und Untertitelnummer, die
  Obergrenze und woher sie kommt (`obergrenze`: Grenze des Servers, Wahl oder ohne). Zeitmarken in ms seit dem Start: `zeiten.grenze` (Netz und Grenze
  bekannt), `zeiten.antwort` (PlaybackInfo beantwortet), `laeuft.nachMs` (mpv hat geladen), `erstes-bild.nachMs` (das erste Bild steht, einmal je Laden).
  Damit lässt sich ein langsamer Start oder eine unerwartete Umwandlung am Protokoll des Nutzers ablesen.
- **Schneller starten unterwegs (seit 1.2.111):** mpv bekommt `--demuxer-lavf-o=http_multiple=0`: FFmpegs HLS-Modul fragt sonst das zweite Stück voraus und
  gibt das erste erst weiter, wenn der Server auf das zweite antwortet; das tut er erst, wenn es umgewandelt ist. Das erste Bild kam so eine ganze
  Stücklänge zu spät (gemessen mit dem mitgelieferten mpv an einem nachgestellten Umwandler: 6,5 statt 5,0 s). Test mit dem echten mpv:
  `test/mpv-real.test.js` (erstes Bild, während das zweite Stück noch fehlt). Dazu fragt ein Start Heimnetz und Grenze nicht mehr jedes Mal neu ab
  (siehe *Bitratensteuerung*).
- **Schneller fortsetzen unterwegs (seit 1.2.119):** Wandelt der Server um, liegt der Film in Stücken bereit (Länge siehe *Bitratensteuerung*). Bis 1.2.118 begann mpv beim
  Fortsetzen auf die Zehntelsekunde genau und lud dafür erst das Stück bis zu dieser Stelle, ohne etwas zu zeigen. Mit *Rücksprung beim Fortsetzen* (Vorgabe 5 s) beginnt
  der Film jetzt am Anfang des Stücks (`hr-seek=no` nur für das Laden), im Mittel so weit vor der Stelle wie eingestellt, nie dahinter (`TranscodeRules.resumeBack`).
  Direct Play, Neuladen für Spur oder Qualität, ein Rücksprung von 0 s und jeder Sprung bleiben genau, seit 1.2.124 auch ein Film, dessen Schlüsselbilder der
  Server nicht kennt (MP4, siehe *Bitratensteuerung*): dort läge der Anfang des Stücks bis zu 30 s vor der Stelle. Wie viel das spart, hängt davon ab, wo im
  Stück die Stelle liegt. Gemessen mit der App an einem lokalen Jellyfin 12.4 (4K mit 11 Mbit/s, Leitung mit 20 Mbit/s und 30 ms Laufzeit): 7,0 → 3,3 s für eine Stelle am
  Ende eines Stücks, 3,7 → 3,1 s kurz nach dem Anfang. Test mit dem echten mpv in `test/mpv-real.test.js`.
  Verworfen: `--demuxer-lavf-probe-info=no` wäre noch einmal schneller, mpv kennt dann aber den Nullpunkt des Stroms nicht, die Stelle liegt 10 s daneben.

## Detailseite und Kontextmenü

**Seit 1.2.15 (Plan P16, wie `DetailView`, `PlayAction`, `SeasonChoice` und `ItemActions` der Apple-App).**

- **Abspielen:** die Beschriftung sagt, was startet: „Abspielen“, angefangen „Fortsetzen ab 12:40“, bei Serien mit der Folge davor („S1 E4 Fortsetzen ab
  21:09“, „S1 E5 Abspielen“). Dieselbe Regel gilt auf der Seite eines Seerr-Titels, der in der Mediathek liegt (`Format.playLabel` in `src/shared/format.js`).
  Eine Serie startet ihre nächste Folge, sonst die erste Folge der gezeigten Staffel.
- **Staffel beim Öffnen:** die der nächsten Folge (nach Id, sonst nach Nummer), sonst die erste richtige Staffel, nicht die Extras (Staffel 0 steht beim
  Server vorn). Dieselbe Regel nimmt „Abspielen“ einer Serie auf Karten, im Banner und im Kontextmenü (`src/shared/season-choice.js`). Nächste Folge und
  Staffeln lädt die Seite gleichzeitig (vorher nacheinander, die Staffeln zweimal).
- **Knöpfe (seit 1.2.47 wie Apple Build 112):** Abspielen, *Gesehen* (rund, gesehen fährt der Knopf zur Kapsel „Gesehen“ aus) und „…“. Im Menü stehen *Von vorn*
  (nur bei angefangenen Filmen und Folgen) und *Trailer*, dann Teil, Version, Ton und Untertitel mit der Wahl, die gerade gilt, dann Favorit, *Weitere
  Staffeln anfragen* und *Problem melden* (beide nur mit Seerr), zuletzt *Neu laden*, *Metadaten* und für Administratoren *Verwalten*. Favorit und Gesehen nennen,
  was sie tun („Als ungesehen markieren“).
- **Tags:** vorn die Wiedergabe, dann Bild und Ton, nur die hervorgehobenen (siehe *Tags*); ob gesehen, zeigt seit 1.2.47 der Knopf. Die Angabenzeile (Wortlaut aus
  `format.js`) nennt vorn bis zu drei Genres, soweit der Platz reicht, bei Folgen stattdessen „S1 · E3“, bei Serien die Zahl der Staffeln ohne Extras.
- **Informationen** am Ende der Seite, immer offen, statt der aufklappbaren *Technischen Details*: *Allgemein* (Genre, Erschienen, Laufzeit, Freigabe,
  Studio), *Sprachen* (je Tonspur Sprache, Format, Kanäle; Untertitel als Sprachen, jede einmal) und *Datei* der gewählten Version (Version, Video,
  Container und Größe, *Wiedergabe* wie das Tag). Bewusst ohne Datenrate, Farbtiefe und Bildrate (`src/shared/detail-facts.js`).
- **Kollektionen des Titels (seit 1.2.129, ab Jellyfin 12):** Unter der Besetzung, über *Empfohlen* und *Ähnliche Titel*, steht je Kollektion, in der ein Film oder
  eine Serie liegt, eine Reihe mit den übrigen Titeln: höchstens drei Reihen und je 20 Titel, die ältesten zuerst, benannt wie am Server. Die Überschrift führt zur
  Seite der Kollektion; liegt sie im Verlauf direkt darunter, dorthin zurück. Auch diese Seite beginnt mit dem ältesten Titel, eine eigene Sortierung bleibt gemerkt.
  Die App fragt `GET /Items/{id}/Collections`, das es erst ab Jellyfin 12 gibt: ältere Server zeigen keine Reihe und keinen Hinweis. Die Seite wartet nie auf die
  Antwort. Kommt eine Reihe erst, wenn man ihre Stelle schon sieht oder der Fokus darunter steht, erscheint sie beim nächsten Besuch, statt etwas zu verschieben
  (`lateRow` in `ui.js`, auch für *Empfohlen* und *Ähnliche Titel*). Szenario `title-collections.js`.
- **Kontextmenü auf jeder Karte** (Startseite, Mediathek, Suche, Personen, Ähnliche, Folgen der Detailseite; Top 10 am Plakat, nicht an der Ziffer):
  Rechtsklick öffnet es am Mauszeiger, langes Drücken (Android) und die Kontextmenü-Taste bzw. Umschalt+F10 unter dem Plakat. Einträge: *Fortsetzen* bzw.
  *Abspielen*, bei angefangenen Titeln *Von vorn* und *Aus „Weiterschauen“ entfernen* (als ungesehen markiert, Jellyfin kennt kein eigenes Entfernen),
  *Als gesehen/ungesehen markieren*, *Zu Favoriten*/*Favorit entfernen*. Ordner und Personen haben keines. Ein Klick daneben, Escape, das Mausrad und ein
  Seitenwechsel schließen es.
- **Danach stimmt der Stand überall, ohne Neuaufbau** (`itemStateChanged` in `actions.js`): die Startseite holt ihre Reihen neu und tauscht sie in einem
  Zug (Banner, Scrollstelle und die Stelle jeder Reihe bleiben, keine Platzhalter, kein Einsteigen; im Banner folgt nur „Fortsetzen“/„Abspielen“); andere Seiten bauen die Karten des Eintrags an ihrem
  Platz neu; die Detailseite lädt Haken, Tags, *Abspielen* und die Folgen der gezeigten Staffel neu (der Trailer läuft weiter). Seiten im Speicher des
  Routers ziehen nach, die Startseite beim Zurückkehren. Das gilt auch für Gesehen und Favorit auf der Detailseite selbst. Scheitert die Änderung, bleibt alles.
  Seit 1.2.129 holen die Karten ihren Stand gemeinsam statt einzeln (je Anfrage höchstens 60), eine ältere Antwort überschreibt keine neuere (`refreshCards` in
  `ui.js`), und „Gesehen“ an einer Kollektion lädt alle Seiten still nach, weil es für alles darin gilt. Die Seite der Kollektionen lädt bei jeder Änderung nach, die
  Suche holt die Karten ihrer Kollektionen mit: sie zählen ungesehene Titel. Seite einer Person und Suche bauen beim stillen Nachladen nur neu, was anders dasteht
  (`showsCards`); ändert sich währenddessen ein Stand, fragen sie noch einmal (`askCards`).
- Tests: `test/season-choice.test.js` (Fälle aus `SeasonChoiceTests`, „Abspielen“ einer Serie gegen einen Server), `test/format.test.js` (dazu
  `PlayAction.label`), `test/detail-facts.test.js` (Informationsblock); 17 Gegenproben. Szenario `item-menu.js` (Port 8986, echte Mausklicks), angepasst
  `subtitles.js`, `trailer.js`, `seerr-issue.js`, `compact-audit.js`. Nur gegen den Mock-Server geprüft; langes Drücken auf einem echten Android-Gerät
  ist nicht geprüft (im Test ein nachgebildetes Ereignis).
- **Seit 1.2.25 (Apple-App Build 93 bis 95):** Handlungen mit HTML erscheinen formatiert (Absätze, Listen, fett, kursiv, Links nur http/https, im Browser
  des Systems; `rich-text.js` liest sie in ein inertes Dokument und übernimmt nur Erlaubtes), in der Folgenliste als Vorschau ohne Leerzeilen. Jede Folge
  steht auf einer gemeinsamen Karte (Bild und Text, deckende Fläche). Auf der Seite einer Folge führt der Name der Serie vorn in der Angabenzeile zur Serie
  (statt der Brotkrume über dem Titel). Das Bild im Banner zoomt langsam heraus statt hinein. „Kontrast erhöhen“ des Systems (`prefers-contrast: more`)
  macht gedämpfte Schrift und Kanten kräftiger. Die Startanimation hält ihr erstes Bild, bis die Startseite steht (höchstens 1,5 s), und läuft dann ohne
  Ladearbeit (`splash.js`, Vorlauf). Szenario `rich-text.js`; `access-audit.js` und `startup-anim.js` ergänzt.

## Trailer

Hat ein Eintrag einen YouTube-Link bei den Trailern (Metadaten des Servers), startet auf der Detailseite nach einer Verzögerung der Trailer über dem Hintergrundbild
(*Einstellungen > Wiedergabe > Trailer*: automatisch an/aus, **auch auf der Startseite**, **stumm starten**, Verzögerung 0 bis 10 s, **Knöpfe ausblenden nach** 0 bis 60 s, **Lautstärke**, **Qualität**; Standard: an, auch auf der Startseite, stumm, Start **sofort (0 s)**, Ausblenden ab 10 s, Lautstärke **10 %**, bis 4K; bei einem Update ziehen die alten Standardwerte (Start nach 2 oder 8 s, Ausblenden nach 15 oder 20 s, 100 %) mit, eigene Werte bleiben). Die Steuerung ist bewusst schlank: Am Ende der Aktionsleiste (hinter *Abspielen*, *Gesehen* und *…*) sitzt nur **ein** runder Lautsprecher-Knopf. Fährt die Maus darüber, **wächst der Knopf nach rechts zu einer Glaskapsel mit dem Lautstärkeregler** (Knopf und Regler sind **ein** Glasteil: die Kapsel hat genau das Glas der Knöpfe, der Knopf selbst ist solange durchsichtig, es gibt keine Naht und keine doppelte Schicht; sie liegt frei über dem Bild,
die Aktionsleiste springt nicht; reicht rechts der Platz nicht, wächst sie nach links). Sie **fährt von selbst wieder ein**: 0,7 s nachdem die Maus weg ist oder die Tastatur den Regler verlässt, 2,2 s nach Mausrad, Klick oder Tab auf den Knopf (solange die Maus darauf steht, der Regler gezogen wird oder die Tastatur ihn bedient, bleibt sie).
Das Mausrad über dem Knopf stellt die Lautstärke ebenfalls ein (Schritte von 5 %, ganz links = stumm). *Trailer ausblenden*
steht im Menü *…*. Die eingestellte Lautstärke wird gemerkt und gilt für jeden Trailer; stumm schalten ändert sie nicht. Scrollt die Seite aus dem Blick (oder ist das Fenster verdeckt), hält der Trailer an und läuft beim Zurückkommen sofort weiter (dauert es länger als eine Minute, wird der Player ganz abgebaut, um Arbeitsspeicher freizugeben, und beginnt beim Zurückkommen von vorn), und er endet,
sobald ein Film startet oder die Seite verlassen wird. *Trailer* im Menü *…* öffnet den Link weiterhin extern.

Freier Blick (wie bei Netflix): Läuft der Trailer sichtbar und es passiert 10 s nichts (einstellbar, 0 = nie), blenden die Knöpfe und die mittigen Angaben des Kopfes in 1,8 s aus. Das **Logo** (ohne Logo der Titel)
gleitet auf 80 % verkleinert an deren Stelle, darunter stehen Angabenzeile und Tags; ihre Unterkante liegt an der Unterkante des Kopfes, also direkt über der Handlung. **Alles unter dem Kopf bleibt stehen** und
bedienbar: Handlung, Staffeln und Folgen, Besetzung, ähnliche Titel (seit 1.2.109; vorher blendete es mit aus). Das Ganze dauert rund 4 Sekunden (`fadeSec` in `trailer.js`): das Logo startet erst nach 30 % der Zeit,
wenn die Zeilen unter ihm schon fast weg sind, mit sanftem Anlauf, und kommt abgebremst an (`cubic-bezier(0.4, 0, 0.15, 1)`); die Angaben blenden ein, wenn es fast da ist. `trailer.js` misst die Strecken
(`focusDistances`: `--tr-tx`, `--tr-ty` für das Logo, `--tr-il`, `--tr-ib` für die Angaben), alles läuft über `transform` und `opacity`. Bei „Bewegung reduzieren“ gleitet nichts: das Logo blendet mit den Knöpfen aus
und an seinem neuen Platz wieder ein. Mausbewegung (ab etwa 8 Pixeln, kleines Zittern zählt nicht), ein Klick, eine Taste, das Mausrad oder Scrollen bringt alles zurück, auch mitten im Ausblenden und ohne Sprung
(schneller, in 0,45 s); ein Klick auf die Stelle eines ausgeblendeten Knopfs löst ihn nicht aus, was zu sehen ist (eine Staffel, eine Folge), nimmt ihn an. Nach weiteren 10 s Ruhe beginnt es von vorn.

**Stil beim Ausblenden** (*Einstellungen > Wiedergabe > Trailer*, `trailer.focusStyle`): *Logo in die Ecke* (`corner`, Standard) stellt Logo und Angaben an die linke Kante, bündig mit der Handlung darunter; *Logo unten
mittig* (`poster`) lässt sie in der Mitte. **Weiter unten gescrollt** (etwa beim Ansehen von Besetzung oder Folgen) startet der freie Blick nicht; erst wer zurück nach oben scrollt, bekommt ihn nach der Ruhezeit. Das
Szenario `trailer-corner.js` zeichnet den Ablauf pro Bild auf und prüft ihn (kein Sprung, gleichmäßig in eine Richtung, weicher Anlauf und Ende, Landung in der Ecke, nie über sichtbaren Text, sauberes Zurückkommen).

Qualität: Einstellbar sind *Bis 4K* (Standard), *Full HD* und *720p*. Die Einbettung bekommt einen festen Rahmen in der Größe der Stufe (4K: 3840 × 2160, auf die Bildfläche herunterskaliert), weil YouTube die Stufe
nach der Größe des Players wählt, und wird ausdrücklich um die Stufe gebeten (*hd2160*, *hd1080*, *hd720*). Meldet das Video, welche Stufen es hat, wird die beste bis zur eingestellten angefordert (ein Video ohne 4K läuft in
seinem Besten). Der Trailer blendet erst ein, wenn die Einbettung mindestens 1080p (bei Full HD und 720p: 720p) meldet, spätestens nach 9 s, damit der unscharfe Anfang nicht zu sehen ist; 4K baut sich danach auf. Mehr als YouTube liefert
(Bandbreite, Auflösung des Uploads) lässt sich nicht erzwingen. 4K braucht eine schnelle Leitung und einen Rechner, der es flüssig dekodiert; ruckelt es, hilft *Full HD*.

**Kein Nebel vor dem Trailer:** Über dem Hintergrundbild liegt eine Abdunkelung (Schleier oben, unten läuft das Bild in die Seite aus; wie auf dem Mac, seit 1.2.128 ohne den dunklen Streifen links aus der Zeit, als der Kopf dort
stand), die das Bild ruhig wirken lässt, den laufenden Trailer aber trüben würde. Sie besteht aus registrierten Zahlen (`@property`, `--sh-t` oben, `--sh-m` Mitte, `--sh-p`/`--sh-e` Lage der unteren Stufen) und blendet in 0,9 s ab,
sobald der Trailer sichtbar ist: oben und in der Mitte 0 %, der Übergang unten in die Seite beginnt erst im unteren Drittel. Dazu bleibt ein weicher Schatten hinter dem mittigen Kopf (höchstens 44 % Schwarz), die Angaben stehen
heller und mit einem Schatten am Text, damit sie auch über hellen Szenen lesbar sind. Im freien Blick geht auch der Schatten hinter dem Kopf; der Übergang unten bleibt unverändert, darauf stehen Logo, Angaben und die Handlung.

**Auf der Startseite** spielt das große Banner den Trailer des gezeigten Titels ab (die YouTube-ID wird beim Wechsel zur Folie geholt, nicht für die ganze Liste). Im Banner läuft der Trailer höchstens in Full HD (steht *Bis 4K*, gilt dort 1080p; das Banner ist nie größer, 4K wäre nur Last), ohne Netz (`navigator.onLine`) startet er gar nicht, und das Bild darunter hört auf zu zoomen. Das Banner bleibt dann auf der
Folie stehen (kein Zeitbalken an den Punkten), bis der Trailer zu Ende ist, und geht danach nach 1,2 s zur nächsten; lässt er sich nicht abspielen (kein YouTube-Link, gesperrt, Fehler), gilt wieder die übliche Zeit (9 s). Der Ton-Knopf
sitzt hinter *Details*. **Nichts verschwindet:** Label, Titel/Logo, Angaben, Beschreibung und Knöpfe bleiben im Banner immer stehen (den freien Blick mit Ausblenden gibt es nur auf der Detailseite); die Abdunklung ist dort nur leichter
(links 36 % statt 62 %, oben 22 % statt 45 %, unten bleibt der Übergang in die Seite) und der Text hat einen stärkeren Schatten. Wechselt man zu einer anderen Seite, endet der Trailer; die
Startseite bleibt im Speicher des Routers, der ihr dafür `deactivate()` und beim Zurückkommen `activate()` meldet (der Trailer der aktiven Folie startet dann neu). Schalter: *Auch auf der Startseite*.
**Glas-Knöpfe ohne Weichzeichner:** Seit 1.1.0 haben **alle** Knöpfe, Reiter (auch die Staffel-Reiter der Serienseite, dort zeigten sie denselben Streifen an den letzten Bildpunkten am Rand), Auswahlfelder und Rundknöpfe (`.btn`, `.tab`, `.chip-btn`, `.opt`, `.tool`) keinen Weichzeichner; nur die Kopfleiste und die Pfeile der Reihen behalten ihn. Zuvor galt es für die Glas-Knöpfe der Aktionsleiste (Detailseite), die Auswahlfelder der Filmseite und die Knöpfe im Banner der Startseite, in jedem Zustand: ohne Trailer, solange er noch unsichtbar lädt und läuft, und nach dem Einblenden. Der Weichzeichner liest das laufende Video hinter sich und zeigte beim Darüberfahren einen senkrechten, geradlinigen Streifen im Knopf (Kachelfehler der Grafikkarte, in der VM ohne GPU nicht nachstellbar); das Video läuft schon unsichtbar, bevor der Trailer einblendet, deshalb trat der Streifen auch davor auf. Die Glasfläche (Lichtkante, Verlauf) bleibt, steht der Trailer im Bild, wird sie fest leicht dunkel getönt. Aktive Knöpfe (Favorit, Gesehen) behalten ihre Akzentfarbe. Szenario: `tools/shots/trailer-buttons.js`.

**Keine Naht in der Trailer-Mitte:** Der Rahmen der Einbettung (4K: 3840 × 2160) wird auf die Fläche herunterskaliert. Fiel die Mitte des Rahmens bei diesem Maßstab zwischen zwei Bildpunkte, stand beim Fortsetzen des Trailers (zum Beispiel nach einem verdeckten Fenster, wenn YouTube sein Pausen-Symbol einblendet) eine dünne dunkle Linie quer durchs Bild. `fit()` in `trailer.js` legt den Maßstab deshalb auf ein Raster, bei dem die halbe Rahmenbreite und -höhe auf ganzen Bildpunkten liegen (4K: Vielfache von 1/120, höchstens rund 2 % größer, das Bild bleibt deckend; berücksichtigt die Windows-Skalierung `devicePixelRatio`), und setzt die Rahmenmitte auf einen ganzen Bildpunkt (`--tr-cx`/`--tr-cy`). Gemessen mit `tools/shots/trailer-resume.js`: vorher dunkelste Zeile 0,85 bis 0,89 der Nachbarzeilen genau in der Mitte, nachher 0,997.

**Kein Play-/Pause-Symbol von YouTube:** Die Einbettung blendet bei jedem Anhalten und Fortsetzen (`pauseVideo`/`playVideo`) ihre Steuerfläche ein: den grauen Kreis mit Pause-Zeichen in der Bildmitte (je nach Rechner mehrere Sekunden lang) und den Ladekreis. Dafür gibt es keinen Einbettungs-Parameter, und die Oberfläche kommt als fremde Seite nicht an den Rahmen heran. Der Hauptprozess aber darf Code in jeden Rahmen schicken: `quietEmbedFrame()` in `main.js` hängt jedem Rahmen der Adresse `https://www.youtube-nocookie.com/embed/…` ein Stylesheet an (`document.adoptedStyleSheets`, `display: none` für `player-middle-controls`, `.ytPlayerControlsContainerHost` und die klassischen Elemente `.ytp-bezel`, `.ytp-large-play-button`, `.ytp-spinner` u. a.). Das geschieht schon beim Übernehmen der Navigation (`did-frame-navigate`, der Rahmen ist da noch leer) und noch einmal nach dem Laden (`did-frame-finish-load`), also vor dem ersten Bild des Players; mehrfaches Einschleusen hängt nichts doppelt an. Das Video und die Schnittstelle (`postMessage`) bleiben unberührt, ein eigener Skriptkontext in fremden Rahmen (`nodeIntegrationInSubFrames`) ist nicht nötig, Sandbox und Kontext-Isolierung der Oberfläche bleiben wie sie sind; Fehler beim Einschleusen werden still abgefangen. Deshalb halten Fenster verdeckt oder Seite aus dem Blick den Trailer einfach an (`pauseVideo`) und setzen ihn beim Zurückkommen fort (`playVideo`, gut 300 ms, derselbe Player, Ebene bleibt sichtbar). Gemessen im Rahmen selbst (`WebFrameMain.executeJavaScript`): ohne Stylesheet liegt die Sichtbarkeit der Mittelknöpfe nach dem Fortsetzen gut 4 s lang bei 1,0, mit Stylesheet in jeder Messung bei 0, auch im zweiten, neu angelegten Rahmen. Szenarien: `tools/shots/trailer-symbol.js` (mit Gegenprobe ohne Stylesheet) und `tools/shots/trailer-resume.js`. Hinweis: Die Klassennamen gehören YouTube; ändert YouTube sie, kommt das Symbol zurück, bis die Liste in `main.js` (`EMBED_HIDE_CSS`) angepasst ist.

**Kein Dauerlauf:** Ein Trailer läuft pro Besuch nur **einmal**. Die Einbettung hat weder `loop` noch `playlist`; ist der Trailer zu Ende, wird der Player ganz entfernt (sonst könnte ihn ein Zurückscrollen, ein Fensterwechsel oder `playVideo` neu starten) und
das Hintergrundbild bleibt. Im Banner merkt sich jede Folie, dass ihr Trailer schon lief: beim nächsten Durchlauf des Karussells bleibt es bei Bild und Zeitbalken. Ein neuer Besuch (Seite neu geöffnet, zurück auf die Startseite) spielt den Trailer wieder.

**Haarlinie am unteren Rand:** Bild, Trailer und Abdunklung sind eigene Ebenen und werden (vor allem während die Seite einblendet, und bei Windows-Skalierung wie 125 %) auf unterschiedliche Bildpunkte gerundet; dann blitzt eine Zeile in den Farben des Bildes über der
Unterkante von Banner beziehungsweise Hintergrund der Detailseite. Gegenmittel: die Höhen sind ganze 4-px-Schritte (`round(down, …, 4px)`, die Kante liegt bei 100 bis 200 % Skalierung auf einem Bildpunkt) und ein Band in der Seitenfarbe (`.hero-host::after`, `.detail-body::before`, ±3 px)
deckt die Kante ab.

Technik: YouTube-Einbettung ohne Cookies (`youtube-nocookie.com`) in einem eingeschränkten Rahmen (`sandbox`, nur Autoplay erlaubt), gesteuert per `postMessage` ohne fremdes Skript; im Rahmen blendet der Hauptprozess nur die Steuerfläche der Einbettung per Stylesheet aus (siehe „Kein Play-/Pause-Symbol von YouTube“).
YouTube verlangt für Einbettungen einen Referer (sonst Fehler 153). Die Oberfläche liegt unter `file://` und sendet keinen, deshalb setzt der Hauptprozess für genau diese eine Anfrage
`Referer: https://jellycloud.player/`. Nur YouTube-Links werden abgespielt, Trailer als Datei auf dem Jellyfin-Server nicht. Zeigt YouTube einen Fehler, bleibt es still beim Hintergrundbild.

## Anfragen mit Seerr

*Einstellungen > Anfragen (Seerr)* verbindet die App mit Seerr (Jellyseerr / Overseerr): mit dem **Jellyfin-Konto** (das Passwort wird nicht gespeichert, nur das Session-Cookie von Seerr, verschlüsselt)
(einen API-Schlüssel nimmt die App seit 1.2.4 nicht mehr, wie die Apple-App). Die Verbindung gilt **je Profil**: jedes Profil meldet sich selbst an, ein Profilwechsel nimmt sein eigenes Seerr mit; gespeichert werden Adresse, Benutzername, die Jellyfin-Kennung von Seerr und die verschlüsselte Sitzung. Nach *Trennen* bleibt die Adresse vorbelegt. Die Zugangsdaten bleiben im Hauptprozess. Ist Seerr verbunden, zeigt die **Suche** unter den Treffern der Bibliothek die Gruppe *Nicht in der Bibliothek* (seit 1.2.13; vorher *Bei Seerr anfragen*):
Titel, die es noch nicht gibt, mit Poster von TMDB (über das App-Protokoll, nur feste Größen) und der Schaltfläche *Anfragen*. Bereits Angefragtes, in Bearbeitung Befindliches oder teilweise Verfügbares
zeigt seinen Stand als **Tag** statt der Schaltfläche (Bezeichnung und Farbe allein aus `src/shared/seerr-state.js`, gezeichnet mit den Farbpaaren der Tags: grün *Verfügbar*, Türkis-Blau *Teilweise*, blau *Angefragt* / *Genehmigt*, orange *In Bearbeitung*, Orange-Rot *Abgelehnt* / *Fehlgeschlagen*; überall gleich wie in der Apple-App), Verfügbares fehlt (es steht schon in der Bibliothek). Bei Serien öffnet *Anfragen* die Staffelauswahl (seit 1.2.11). Fehler sind verständlich (Kontingent, schon angefragt, Sitzung abgelaufen);
eine abgelaufene Seerr-Sitzung führt **nicht** zur Jellyfin-Anmeldung, sondern zu einem Hinweis mit Weg in die Einstellungen.

**Seerr je Profil und vier Zustände (seit 1.2.9, Plan P10, wie die Apple-App):**
- *Einstellungen › Anfragen (Seerr)* (nach `SeerrSection`): nicht eingerichtet Adresse (die zuletzt verwendete, auch von einem anderen Profil), **Jellyfin-Konto**
  (vorbelegt mit dem des Profils, änderbar) und Jellyfin-Passwort, *Verbinden* erst mit allen dreien; eingerichtet der **Stand** mit Symbol und Hinweis (*Verbunden*,
  *Seerr ist nicht erreichbar*, *Anmeldung nicht mehr gültig*, *Verbindung fehlgeschlagen*), *Adresse*, *Anmeldung: Jellyfin-Konto (Name)*, *Erneut prüfen* und
  *Trennen* mit Rückfrage. Ist die Anmeldung abgelaufen, steht darunter *Anmeldung abgelaufen* mit Konto und Passwort und *Erneut anmelden*. Das Passwort bleibt
  nach keinem Versuch im Feld. Die Seite prüft beim Öffnen; antwortet Seerr nicht, sieht der Takt der App still nach (siehe *Ausfall und Rückkehr*).
- **Anmeldung:** gemerkt werden nur die Sitzung (`connect.sid`, verschlüsselt), der Name des Jellyfin-Kontos, dessen Kennung und die Nummer des Seerr-Benutzers, wie Seerr sie
  unter `/auth/me` nennt; eine Anmeldung, zu der Seerr kein Jellyfin-Konto nennt, gilt nicht. Erneutes Anmelden meldet die alte Sitzung bei Seerr ab.
- **Fremde Sitzung:** meldet Seerr später unter der gespeicherten Sitzung ein anderes Jellyfin-Konto als das gemerkte (bei Einträgen ohne gemerktes Konto: das des
  Profils) oder dasselbe unter einer anderen Nummer als der gemerkten, meldet die App sie bei Seerr ab, verwirft sie, vergisst im selben Schritt alles, was sie sich von
  Seerr gemerkt hat, und bietet *Erneut anmelden* an; Adresse und Konto bleiben. Ohne Sitzung geht keine Anfrage mehr an Seerr.
- **Rechte** kommen allein aus `/auth/me` (Name, Bitfeld), bei jeder Prüfung neu und nur im Speicher; unbekannte Rechte schalten nichts frei.
- **Abgelehnt (seit 1.2.128):** ohne gültige Sitzung antwortet Seerr genauso wie ohne das Recht (403), und manche Aktion ohne Recht lehnt es mit 401 ab. Nach jeder
  Ablehnung fragt der Client deshalb `/auth/me`; in der App heißt 401 danach immer „Anmeldung abgelaufen“ und 403 immer „nicht erlaubt“. Vorher stand bei einer
  abgelaufenen Anmeldung oft „Keine Berechtigung oder Kontingent erreicht“ da.
- **Zustände im Reiter *Anfragen*:** nicht eingerichtet (*Seerr verbinden*), verbunden, nicht erreichbar (*Erneut versuchen*), Anmeldung abgelaufen (*Erneut
  anmelden*, führt in die Einstellungen); ein Ausfall oder Ablauf löscht nichts, Jellyfin läuft unberührt weiter. Der Reiter sieht beim Öffnen nach.
- **Prüfung** (`connection.js`): beim Start wartet die App nur auf Jellyfin; Seerr meldet seinen Stand nach (ein hängendes Seerr hielt den Start bis 1.2.8 bis zu
  30 s auf). Profilwechsel, Trennen und Verbinden verwerfen Sitzung, Rechte und die gemerkte Trend-Liste des vorigen Stands; eine Antwort, die noch zum vorigen
  Profil gehört, kommt nicht mehr an (`SEERR_STALE`). Abmelden, Profil entfernen und Trennen melden die Sitzung auch bei Seerr ab.
- **Sprache:** Titel, Suche, Trends und Personen fragt die App mit `language=<Kurzform>` (Sprache der App, bei *automatisch* die des Systems); Anmeldung, Rechte
  und Anfragen ohne. Alle Anfragen an Seerr ohne Cookie-Speicher und ohne Zwischenspeicher der Antworten (`cache: no-store`), Frist 20 s.
- Tests: `test/seerr-profile.test.js` (Fälle aus `SeerrProfileTests` und die plattformunabhängigen Fälle 1, 2, 9 bis 11), Szenario `seerr-states.js` (Port 8993).
  Nur gegen den Mock-Seerr geprüft, nicht gegen einen echten Seerr-Server.

**Reiter *Anfragen* (seit 1.2.10, Plan P11, wie `RequestsView` der Apple-App):**
- **Plakatraster** wie Filme und Serien, der Stand als Tag unten links (Bezeichnung und Farbe aus `seerr-state.js`), darunter Titel und eine kurze Angabe
  (Jahr, bei Serien die angefragten Staffeln, sonst *Film*/*Serie*, 4K, im Verwalten „von Name“). Titel, Jahr und Bild holt der Reiter je Plakat nach
  (`seerrMedia`, höchstens sechs zugleich, gemerkt je Profil und Seerr-Sitzung).
- **Meine Anfragen** und, nur mit dem Recht alle zu sehen (*Anfragen verwalten* oder *Anfragen ansehen*), **Verwalten** (Wahl neben der Überschrift);
  wird das Recht entzogen, schließt *Verwalten*. Anzeige **Offen / Abgeschlossen** („offen“ = ausstehend, gescheitert, genehmigt und noch nicht da).
- **Aktionen** nur nach den Rechten aus `/auth/me` (`actionsFor` in `src/shared/seerr-requests.js`): ohne *verwalten* nur *Anfrage zurückziehen* für eigene
  wartende; mit *verwalten* *Genehmigen*, *Ablehnen* (wartende), *Erneut versuchen* (gescheiterte) und abgesetzt *Anfrage entfernen* (jede). Erreichbar über den
  runden Knopf oben rechts auf dem Plakat (am Desktop beim Zeigen, auf dem Handy immer), das Kontextmenü (Rechtsklick, langes Drücken, Kontextmenü-Taste).
  Zurückziehen, Ablehnen und Entfernen fragen nach (Entfernen: „Der Titel und seine Dateien bleiben unberührt“); eine Aktion je Anfrage zur Zeit, das Plakat
  ist währenddessen gesperrt. Lehnt Seerr eine Aktion ab, steht „Das ist mit deinem Seerr-Konto nicht möglich …“ da; danach lädt die Liste neu, Startseite und Suche
  verwerfen ihren gemerkten Stand.
- **Antippen** öffnet den Titel: liegt er in der Mediathek (über die TMDB-Nummer), die Detailseite, sonst das Seerr-Fenster.
- **Blättern zu je 50** (`createPaging`): die nächste Seite, wenn das Ende in Sicht kommt, und von selbst, solange die gewählte Anzeige den Bildschirm nicht
  füllt (24 Plakate); doppelt Geliefertes zählt einmal, eine leere oder nichts Neues bringende Seite beendet das Blättern. Neuladen (F5, Knopf, nach einer
  Aktion) holt in einem Abruf so viel, wie geladen war; Ansicht und Anzeige bleiben gemerkt.
- Tests: `test/seerr-requests.test.js` (die sechs Fälle aus `SeerrRequestPagingTests`, Lesen einer Anfrage, Fälle 3 und 4 aus `seerr-integration.md` gegen den
  Test-Seerr), Szenario `requests-tab.js` (Port 8991). Nur gegen den Mock-Seerr geprüft; die Kompaktansicht mit Anfragen ließ sich nicht automatisch prüfen
  (das Desktop-Programm wird nie kompakt, im Browser-Test liest Seerr kein Cookie), geprüft ist nur die Regel für den Aktionsknopf.


**Seite eines Titels (seit 1.2.11, Plan P12, wie `SeerrDetailSheet` der Apple-App; kein Dialogfenster mehr):** Ein Klick auf eine Seerr-Karte (Suche, *Filme im Trend*,
*Details* im Banner, Reiter *Anfragen*, weitere Titel einer Seite) öffnet den Titel über **einen** Weg (`src/renderer/js/seerr-open.js`): liegt er in der Mediathek
(Abgleich über die TMDB-Nummer, nie über den Titel), seine Detailseite dort, sonst seine Seite bei Seerr (`#/seerr/<art>/<nummer>`, `views/seerr-title.js`, im Verlauf
wie jede Seite; „Zurück“ führt dorthin, wo man herkam). Ein Öffnen zur Zeit. Die Seite folgt der Detailseite: Bildkopf (TMDB `w1280`, Trailer im Hintergrund wie
dort), Plakat, Titel, Tagline, Angabenzeile (Jahr, Freigabe für das Land des Geräts, in Deutschland „FSK 16“, Laufzeit, Staffeln, Bewertung), der Stand als Tag,
die Knöpfe, Handlung und Genres; darunter **Staffeln** mit Folgen, Jahr und Stand, die **Besetzung** (vorn Regie bzw. die Schöpfer und Drehbuch, je Person einmal mit
allen Aufgaben, dann die Darsteller mit Rolle, hinten Produktion und Musik), **weitere Titel** (Filmreihe, *Empfohlen*, *Ähnliche Titel*, je mit Stand) und die
**Informationen** in Gruppen (Allgemein, Bewertungen mit TMDB und IMDb samt Stimmen, Produktion; `src/shared/seerr-facts.js`). Was schon bekannt ist, steht sofort da.
- **Hauptknopf:** *Abspielen*, wenn der Titel in der Mediathek liegt (bei Serien die nächste Folge), sonst *Film anfragen*, *Serie anfragen* bzw. *Weitere Staffeln
  anfragen*; neben *Abspielen* ist die Anfrage weiterer Staffeln ein zweiter Knopf. **Nur allgemeine Anfragen, nie 4K**, auch mit dem Recht dazu.
- **Serien:** die **Staffelauswahl** (`views/season-chooser.js`) zeigt vorhandene und angefragte Staffeln mit ihrem Stand, aber nicht wählbar; offene sind
  vorausgewählt, höchstens so viele, wie das Kontingent noch zulässt (es zählt bei Serien Staffeln, nicht Anfragen; sind mehr gewählt, ist *Anfragen* gesperrt und ein
  Satz nennt den Grund, seit 1.2.129); der Fokus liegt auf der ersten offenen (ein zweiter schneller Tastendruck fragt nicht gleich alle an). Angefragte Staffeln stehen bei Seerr zunächst
  nur in den Anfragen des Titels und gelten als angefragt, solange die Anfrage nicht abgelehnt ist. Nennt Seerr keine Staffeln, wird die ganze Serie angefragt.
- **Hinweis unter den Knöpfen:** das **Kontingent** vorher („Noch 2 von 3 Anfragen in 7 Tagen.“; erschöpft ist der Knopf gesperrt), fehlendes Recht („Dein
  Seerr-Konto darf keine Serien anfragen.“, auch bei offenen Staffeln einer teilweise vorhandenen Serie), gesperrte Titel, Fehler. Ein zweiter Klick während einer
  Anfrage zählt nicht; bleibt die Antwort aus, liest die Seite zuerst den Stand bei Seerr, statt erneut zu senden (angekommen erkennt sie an den gewählten
  Staffeln bzw. am Stand). Lehnt Seerr wegen des Kontingents ab oder legt es nichts an, steht genau das da (seit 1.2.129). Danach verwerfen Startseite, Suche und
  Anfragen ihren gemerkten Stand.
- Die Karten der Suche und der Trends fragen Filme weiter direkt an; bei Serien öffnet ihr *Anfragen* die Staffelauswahl.
- Tests: `test/seerr-title.test.js` (die acht Fälle aus `SeerrDetailsTests`, die Fälle 5 bis 8 und 11 aus `seerr-integration.md`), Szenarien `seerr-title.js`
  (Port 8990) und `seerr.js`. Nur gegen den Mock-Seerr geprüft.

**Personen (seit 1.2.12, Plan P13, wie `PersonView` und `CastRow` der Apple-App):** Die Besetzung der Detailseite (Schauspiel, Regie, Gastrollen, höchstens 30)
und der Seite eines Seerr-Titels ist **eine** Reihe (`views/cast-row.js`): jede Person mit Kennung ist ein Verweis auf ihre Seite (Druck wie die Karten, per
Tastatur erreichbar), ohne Kennung wird sie nur angezeigt. Bis 1.2.11 suchte ein Klick in der Mediathek nur den Namen, unter Seerr-Titeln ging gar nichts.
- **Seite einer Person** (`views/person.js`, `#/person/<kennung>` aus der Mediathek, `#/person/tmdb/<nummer>` aus Seerr; Hintergrund wie die Mediatheken): Foto oder
  Initialen, Name, Lebensdaten („Geboren am 7. April 1980 in Norwood, London“, „46 Jahre alt“ bzw. „Gestorben am … (78 Jahre)“), die Zahl der Titel in der
  Mediathek, Biografie (*Mehr*); darunter die Titel der Mediathek (*Filme*, *Serien*, *Folgen* für Gastrollen in Serien, die nicht als Ganzes dastehen) und, mit
  Seerr, die übrige **Filmografie** ohne diese Titel (*Weitere Filme*, *Weitere Serien*, *Hinter der Kamera*; ohne Titel der Mediathek heißen die ersten beiden
  *Filme* und *Serien*). Je Titel eine Karte mit Jahr und Rolle bzw. Aufgabe und dem Stand bei Seerr, das Bekannteste zuerst, gleiche Titel einmal. Der Name steht
  sofort da, seit 1.2.129 oben neben dem Foto: was nachkommt, schiebt ihn nicht mehr hoch.
- **Zwei Quellen, eine Seite:** Mediathek (Jellyfin) und Seerr werden **nur über die TMDB-Nummer** der Person verbunden, nie über den Namen (`/Persons` sucht nach
  dem Namen, zugeordnet wird über `ProviderIds.Tmdb`). Fehlen der Mediathek Biografie, Geburtstag oder Bild, ergänzt Seerr sie; Vorhandenes bleibt. Hat die
  Person bei Jellyfin gar keine Angaben, bittet ein Administrator den Server **einmal** je Sitzung, sie nachzuladen (nichts wird ersetzt), und die Seite zeigt sie,
  sobald sie da sind. Jellyfins Tage (Mitternacht beim Server, in UTC) landen mit zwölf Stunden Aufschlag auf dem richtigen Tag.
- Eine Anfrage aus der Filmografie aktualisiert nur die Stände der Karten; die Reihen bleiben stehen. Eine unbekannte Person zeigt „Person nicht geladen“ mit
  *Erneut versuchen*.
- Code: `src/shared/person.js` (Lebensdaten, Reihen, Abgleich, Besetzung), `src/shared/seerr.js` (`person`, `filmography`, `crewRole`), `src/shared/jellyfin.js`
  (`getPerson`, `getPersonItems`, `personByTmdb`, `refreshPerson`).
- Tests: `test/person.test.js` (die sieben Fälle aus `SeerrPeopleTests`, die Regeln der Seite, die Person der Mediathek gegen den Test-Server; 13 Gegenproben),
  Szenario `person-page.js` (Port 8989). Nur gegen den Mock-Server geprüft.

**Filme im Trend auf der Startseite:** Ganz unten auf der Startseite steht die Reihe *Filme im Trend, über Seerr*. Sie holt `GET /discover/trending` (Seerr mischt dort Filme, Serien und Personen) und behält nur
die **Filme**: ohne Serien, Personen, Doppelte und gesperrte Titel (Stand 6; gelöschte, Stand 7, bleiben und lassen sich wieder anfragen), bis zu 20, gelesen über höchstens drei Seiten; scheitert eine spätere Seite, bleibt es bei dem, was da ist. Die Karten sind dieselben wie in der Suche (`views/request-card.js`): Poster von TMDB,
*Anfragen*-Knopf bei offenen Titeln, sonst der Stand als Tag (*Angefragt*, *In Bearbeitung*, *Teilweise*, grün *Verfügbar*); ein Klick auf das Poster öffnet die Seite des Titels. Die Liste bleibt zehn Minuten im Speicher der Oberfläche (die Startseite wird etwa nach
jedem Film neu aufgebaut, das soll Seerr nicht jedes Mal fragen); Anfragen aus der Reihe ändern den gemerkten Stand mit. Die Reihe wartet nicht auf die Bibliotheks-Reihen und blockiert sie nicht.
**Seit 1.2.14 (Entscheidung E8, wie die Apple-App)** gibt es die Reihe **nur mit Seerr und nur mit Titeln**: ohne Seerr fehlt sie (kein Hinweis zum Einrichten mehr), bei einem Ausfall oder einer abgelaufenen Anmeldung ebenso (keine leere
Reihe). Ausblenden lässt sie sich wie jede Reihe (*Einstellungen > Startseite > Reihen*); ein früher ausgeschalteter eigener Schalter (`appearance.homeTrending`) wurde beim Update zu „ausgeblendet“ (bei jedem Profil). Die **Trend-Folien im Banner**
und ihre Einstellung sind entfallen: das Banner zeigt nur Neues aus der Mediathek.

**Top 10 Filme und Top 10 Serien (seit 1.2.14, Plan P15, wie `TopTenRow` und `RankingStore` der Apple-App):** welche Titel der **eigenen Mediathek** gerade im Trend liegen. Die Rangfolge kommt von Seerr
(`GET /discover/trending?mediaType=movie|tv&timeWindow=day|week`), gezeigt wird nur, was es in der Mediathek gibt und was das Profil sehen darf (Verzeichnis TMDB-Nummer → Eintrag, schlank mit `Fields=ProviderIds`,
seitenweise), in der Reihenfolge der Trends, höchstens zehn, ohne Ersatzinhalte; dafür liest die App höchstens fünf Seiten. Ein älteres Seerr, das Art und Zeitraum übergeht, liefert die Trends von heute; die Reihe sagt das so.
- **Darstellung:** hohe, schmale Rangziffer hinter dem Plakat (1,2 × Plakathöhe, das Plakat ist 1,12 × so breit wie in den übrigen Reihen und überdeckt die Ziffer seitlich), deckend dunkel gefüllt, mit einem Rand im Farbverlauf und
  einem Schein entlang der Kontur in der Farbe des **Ambient Glow** ihres Bereichs (Top 10 Filme: Filme, Top 10 Serien: Serien; Farbton ±28/34°, ein gewählter Verlauf ist der Verlauf des Randes, Stärke mit der Wurzel der
  Intensität), dahinter ein großer Lichtschein im Glockenabfall. Ohne Ambient Glow ein farbloser Rand ohne Schein. Am Desktop leuchten Rand und Scheine unter dem Zeiger voll, sonst zu 80 %. Rand und Ziffer sind SVG, der weiche Schein
  ist einmal in ein Canvas gezeichnet (als SVG-Filter hielt der Browser je Ziffer zwei große Zwischenflächen vor). Regeln in `src/shared/rankings.js` und `src/shared/glow.js` (`numeralAura`), Oberfläche `views/top-ten.js`.
- **Laden:** die Startseite wartet nie darauf; die Reihen stehen an ihrem Platz (Standard: nach *Als Nächstes*) und füllen sich, sobald die Rückseite antwortet. Die Rangfolge gilt **30 Minuten** je Server, Profil, Seerr und Zeitraum
  (im Hauptprozess), die Einträge selbst (Gesehen, gemerkte Stelle) werden bei jedem Aufbau frisch geholt; *Neu laden* holt auch die Rangfolge neu. **Platzhalter nur beim ersten Laden**; danach stehen die Reihen von vorhin sofort da.
  Ein Profil- oder Seerr-Wechsel verwirft alles, eine späte Antwort des alten Profils kommt nicht mehr an. Scheitert das Laden, bleibt eine schon geladene Liste stehen; sonst fehlen die Reihen. **Ohne Seerr geht keine Anfrage hinaus.**
- **Beim Start aus der Ablage (seit 1.2.101, wie Apple 145.22):** die zuletzt geladene Rangfolge liegt in `top10.json` im Datenordner der App (ein Platz: Zeitraum, Zeitpunkt, die Einträge der Mediathek; statt Adresse und Konto
  nur eine Kurzkennung des Schlüssels). Nach dem Start stehen die Reihen damit **beim ersten Aufbau der Startseite** da, ohne Platzhalter und ohne Anfrage an Seerr (`topTenRemembered`, zusammen mit den übrigen Reihen gelesen);
  bis 1.2.100 kamen sie erst mit der Antwort von Seerr und schoben sich dann vor *Neu in …*. Die 30 Minuten gelten auch für die Rangfolge aus der Ablage; danach wird neu geladen, und scheitert das (Seerr nicht erreichbar), bleiben
  die Reihen von vorhin stehen. Kommt der frische Stand, bleibt eine Reihe mit **demselben Stand unberührt**, dieselben Titel mit neuem Stand (gesehen, gemerkte Stelle) werden an ihrem Platz getauscht (Rollstelle bleibt, kein
  Auftritt), eine **andere Rangfolge** beginnt vorn und ihre Karten treten gemeinsam auf (115.5). Abmelden und das Trennen von Seerr leeren Speicher und Ablage, von einem entfernten Profil bleibt nichts liegen; unlesbare oder
  fremde Daten zählen nicht. Regeln in `src/shared/rankings.js` (`createStore` mit `io`, `parseSaved`), Datei über `slotIo` in `src/main/config.js`; in der Web-Fassung liegt der Platz im Speicher des Browsers.
  Ebenso steht seit 1.2.137 *Meine Anfragen* sofort da (`views/seerr-rows.js`, `savedRequests`): ein Platz im Speicher der Oberfläche mit dem, was die Karten zeigen, und
  einer Prüfsumme aus Profil, Adresse, Konto und Sprache. Antwortet Seerr nicht, bleiben Anfragen und Top 10 stehen und folgen dem neuen Stand von selbst, sobald es wieder
  antwortet (bei offener App sieht sie alle 10 s nach). Ist die Anmeldung abgelaufen, stehen sie nicht da; dasselbe Konto hat sie nach der Anmeldung wieder.
- **Die oberste sichtbare Reihe bleibt stehen (seit 1.2.101, wie Apple 140.8):** kommt über dem Sichtbaren eine Reihe dazu, geht eine oder wird sie höher (Top 10, Seerr-Reihen, *Filme im Trend*), behält die oberste Reihe unter
  der Kopfleiste ihren Platz (`holdView` in `views/home.js`). Der Browser verankert sonst am Rand der Reihe darüber, und der Inhalt rutschte um die Höhe der neuen Reihen nach unten.
- **Android (seit 1.2.101):** derselbe Speicher für die ganze App (`AppModel.rankings`, Datei `top10.json` im privaten Ordner der App, `Rankings.Store` mit `FileSlot`); die Startseite liest ihn neben den Reihen des Servers,
  noch vor ihrem ersten Aufbau (`HomeStore.load`). Die Reihen bleiben, solange Seerr noch prüft oder gerade nicht antwortet (bis 1.2.100 fielen sie dann weg), und gehen mit einer abgelaufenen Sitzung, dem Trennen von Seerr
  und dem Abmelden. Server und Seerr heißen im Schlüssel nach ihrer ersten Adresse (`origin`, wie unter Windows): ein Wechsel auf die zweite Adresse behält die Rangfolge.
- **Einstellungen > Startseite > Top 10:** Zeitraum (*Heute*, *Diese Woche*; nur, was das Seerr liefert), Zeile *Aktuell* („Seerr · diese Woche · 7 Filme, 2 Serien“) und ein Fußtext. Ohne Seerr: „Seerr ist nicht verbunden“.
- **Arbeitsspeicher:** gemessen in der VM (Seitenprozess, gleiche Schritte): mit beiden Reihen rund 1 bis 2 MB mehr als ausgeblendet; alle Prozesse zusammen 20 bis 55 MB mehr (Kacheln im Grafikprozess, der in der VM ohne
  Grafikkarte bei jeder Änderung um rund 100 MB schwankt).
- Tests: `test/rankings.test.js` (die Fälle aus `RankingRulesTests` ohne die entfernte TMDB-Anbindung und aus `NumeralAuraTests`, Laden gegen den Test-Server; 16 Gegenproben), Szenario `top-ten.js` (Port 8987). Nur gegen den
  Mock-Server geprüft; die Handy-Ansicht mit Top 10 ist nicht automatisch prüfbar (im Browser-Test kein Seerr).

Technisch: `src/main/seerr.js`, API `/api/v1` (`auth/jellyfin`, `search`, `request`, `issue`, `discover/trending`, `movie/{id}`, `tv/{id}`); die Detailantwort wird auf feste Typen und Längen reduziert (`normalizeDetails`), Bildpfade gelten nur in der Form, die das App-Protokoll annimmt. Alle Anfragen laufen mit `credentials: omit`, damit Chromiums Cookie-Speicher das Seerr-Cookie nicht heimlich
mitschickt (sonst würde eine falsche Anmeldung durch ein altes Cookie akzeptiert und ein Profil sähe das Seerr eines anderen). Getestet gegen einen Mock-Seerr, **nicht** gegen einen echten Seerr-Server.

### Neu aus Build 94/95 der Apple-App (seit 1.2.25)

- **Seerr ohne Passwort** (`backend.seerrConnectQuick`, `seerr.js` `quickConnect*`): Seerr holt einen Quick-Connect-Code, die App bestätigt ihn mit der Sitzung des
  Profils bei Jellyfin, Seerr liefert die Sitzung (Seerr 3.4 oder neuer). Nur über https oder im Heimnetz (private Seerr-Adresse oder Heimnetz-Prüfung der
  Bitratensteuerung), genau ein Code, sofort; die Sitzung muss dem Jellyfin-Konto des Profils gehören, sonst wird sie verworfen. Code und Geheimnis werden
  nie gespeichert. Einstellungen › Anfragen: oben „Ohne Passwort verbinden“, darunter „Oder mit Passwort“. Danach fragt die App einmal je Gerät
  „Mitteilungen aktivieren?“ (`config.noticesOffered`). Auf der Startseite steht ohne Seerr einmal je Profil der Hinweis „Seerr verbinden“ (`seerr-tip.js`).
- **Startseite:** „Meine Anfragen“ (die zehn jüngsten mit Stand), „Merkliste“, „Beliebte Filme/Serien“ und „Demnächst: Filme/Serien“ (`seerr-rows.js`,
  `home-rows.js` `DISCOVER`); ausgeblendete Reihen fragen Seerr nicht. Der Titel der beliebten Reihen führt zur ganzen Liste mit Genre-Wahl
  (`#/discover/movie|tv`, `discover.js`).
- **Seite eines Seerr-Titels:** „Merken/Gemerkt“ (nur wenn Seerr `onUserWatchlist` nennt) und „Mediathek“ zur Detailseite, wenn der Titel schon da ist.
- **Anfragen verwalten** (Menü einer Anfrage, Regeln in `seerr-requests.js`): Einzelheiten als Kopf (wer, wann, wer entschieden hat), „Staffeln ändern“
  (ausstehende Serie; eigene oder Verwalter), „Anfrage ändern“ (Zielserver, Profil, Ordner, „Anfragen als“; `request-editor.js`, der ganze Stand geht an
  `PUT /request/<n>`), „Als verfügbar markieren“ (`POST /media/<n>/available`, mit Rückfrage).
- **Gemeldete Probleme** (`#/issues`, `issues.js`, Knopf im Reiter Anfragen mit einem der Rechte): Liste Offen/Gelöst wie die Mitteilungen, die Meldung als
  Gespräch mit Antwortfeld, „Als gelöst markieren“/„Wieder öffnen“, löschen mit Rückfrage; Rechte wie Seerr.
- **Personen:** fehlt die Biografie in der Sprache der App, kommt die englische.
- Szenarien `seerr-quick.js`, `seerr-home-rows.js`, `requests-manage.js`, `issues-manage.js`; Unit-Tests `seerr-discover.test.js` und Ergänzungen in
  `backend.test.js`, `seerr-requests.test.js`. Nur gegen den Testserver geprüft, **nicht** gegen einen echten Seerr.

## Mitteilungen

**Seit 1.2.16 (Plan P17, wie `AppNotifications`, `NotificationsView` und `NotificationCenterModel` der Apple-App).** Seerr meldet einer App keine Ereignisse;
die App erkennt eine Änderung, indem sie die Anfragen liest und mit dem zuletzt gesehenen Stand vergleicht (`src/shared/notifications.js`).

- **Erkennung:** der erste Abgleich eines Profils mit einem Seerr-Server ist still (nur merken). Danach je eigene Anfrage: angefragt → genehmigt,
  verfügbar (nur wenn der Titel wirklich da ist), erste Folgen, abgelehnt, fehlgeschlagen; erneut versucht ist keine Nachricht. Eine eigene Anfrage, die die
  App noch nie gesehen hat und die seit dem letzten Abgleich gestellt wurde, zählt wie eine wartende. Bei Staffeln zählen die angefragten Staffeln, nicht der
  Stand der Serie. **Eigene Entscheidungen sind keine Nachricht** (nennt Seerr den Nutzer als Bearbeiter, auch bei der automatischen Genehmigung); was er in
  der App an einer Anfrage ändert, ebenso. Konten, die alle Anfragen sehen, bekommen „Neue Anfrage“ für wartende Anfragen anderer.
- **Kennung** je Anfrage und Art: dieselbe Änderung ergibt nie zwei Einträge, auch nicht nach einem Neustart; entfernte bleiben entfernt. Höchstens 100.
- **Anlässe statt Dauerabfrage:** bestätigte Verbindung zu Seerr (Start, Profilwechsel, Rückkehr in die App), Laden der eigenen Anfragen im Reiter
  *Anfragen* (deren Liste wird mitverwendet), Öffnen der Übersicht (ausdrücklich), eine eigene Aktion an einer Anfrage, bei offener, sichtbarer App jede
  Minute, solange Seerr antwortet (seit 1.2.97, Apple 119.9; die offenen Seiten laden weiter jede Viertelstunde still nach; antwortete Seerr zuletzt nicht, sieht die App
  stattdessen nach der Verbindung, und die Seiten erfahren es mit); sonst liegen zwischen zwei Abgleichen mindestens
  30 Sekunden. Nie zwei zugleich; was der Nutzer währenddessen liest, entfernt oder einstellt,
  bleibt. Lässt sich der Titel einer Änderung nicht holen, kommt die Nachricht beim nächsten Abgleich. Die Zeit des Abgleichs hat zwei Minuten Spielraum für
  Uhren, die voneinander abweichen.
- **Ort:** Bei ungelesenen Mitteilungen erscheint ein roter Punkt am Profil. *Profil › Mitteilungen* öffnet die Liste als **Dropdown** (`notices-panel.js`,
  `openPanel` in `ui.js`): dieselbe Glasfläche, Lage und Animation wie das Profilmenü und rechtsbündig mit ihm, Kopf mit *Mehr* (*Alle gelesen*, *Alle
  entfernen*, ohne Rückfrage wie die Mitteilungszentrale), darunter je Mitteilung eine Karte (`notice-row.js`, seit 1.2.123 mit eigener Fläche, Rundung 22, Abstand 8)
  mit Plakat (46 × 69, ohne Plakat das Symbol Film bzw. Serie), Überschrift (ungelesen halbfett mit Punkt), Text, Stand als Tag und Zeit („vor 3 Minuten“), unten der Satz zum Abgleich.
  Antippen schließt das Dropdown, öffnet den Titel (Mediathek, sonst seine Seite bei Seerr) und merkt ihn als gelesen; Rechtsklick, langes Drücken und die
  Menü-Taste: *Als gelesen/ungelesen markieren*, *Entfernen* (statt Wischen). Escape schließt, Pfeiltasten wechseln die Zeile. Die Kapsel „Neu: …“ öffnet
  ebenfalls das Dropdown. Die Seite `#/notifications` (`views/notifications.js`, dieselben Zeilen) bleibt für die TV-Ansicht. Bis 1.2.90 waren die
  Mitteilungen eine eigene Seite aus dem Profilmenü und der Punkt saß am Profilsymbol.
- **Einstellungen › Mitteilungen** (je Profil, sie gelten auch für jede neue Verbindung mit Seerr): Hauptschalter (aus: kein Abgleich, kein Punkt, keine Zahl; die Liste bleibt; wieder an:
  der erste Abgleich ist still, nichts aus der ausgeschalteten Zeit kommt nach), darunter *Mitteilungen des Systems* (siehe unten) und die Arten einzeln,
  *Neue Anfragen* nur mit dem Recht, alle zu sehen.
- **Mitteilungen des Systems** (seit 1.2.17, Plan P18, wie `SystemNotificationMessage` und `SystemNotificationRows` der Apple-App): lokal erzeugt, wenn ein
  Abgleich Neues findet, kein Dienst im Netz; **Standard aus**, je Profil einzuschalten. Derselbe Wortlaut wie die Übersicht (Überschrift
  als Titel, Text als Inhalt), aber **nie der Name eines anderen Benutzers** („„Titel“ wurde angefragt.“); verborgene Inhalte (Sperrbildschirm): „Neuigkeit
  zu einer Anfrage“. Kennung aus einem Kennwert des Profils (Prüfsumme, keine Adresse, kein Benutzer) und der Kennung des Eintrags: dieselbe ersetzt sich,
  die eines anderen Profils nie. **Antippen** holt die App nach vorn und öffnet den Titel wie eine Karte der Übersicht, aber **nur im Profil der Mitteilung**
  (kein Profilwechsel von selbst); offene Fenster, Menüs und die Quick-Connect-Maske schließen sich; der Eintrag gilt dann als gelesen. Gelesen oder entfernt
  nimmt die Mitteilung zurück (auch aus dem Infocenter), Profil entfernen, abmelden und Seerr trennen alle des Profils. Bei vorderem Fenster ohne Ton.
  **Nur solange die App läuft** (Entscheidung E15: kein Dienst, kein Infobereich, kein Abgleich im Hintergrund; die Zahl am App-Symbol ist zurückgestellt).
  - *Windows* (`src/main/system-notify.js`, `Notification` von Electron unter der App-Kennung `dev.jellycloud.player`): keine Erlaubnis zum Anfragen, und
    Windows sagt der App nicht, ob es die Benachrichtigungen zeigt: eingeschaltet steht deshalb *Windows-Einstellungen öffnen* darunter
    (`ms-settings:notifications`). Das Antippen merkt sich der Hauptprozess, bis die Oberfläche bereit ist (`notify:take`).
  - *Android* (`mobile/android/.../NotificationPlugin.java`, Kanal „Mitteilungen“): die Erlaubnis (`POST_NOTIFICATIONS`, ab Android 13) fragt die App erst
    beim Einschalten; verweigert, steht der Schalter auf *Aus*, darunter *Systemeinstellungen öffnen* und der Hinweis; der Wunsch bleibt gemerkt. Antippen
    öffnet die App (auch aus dem beendeten Zustand); das Ziel holt die Oberfläche ab, sobald sie steht. Nur mit der nachgebildeten Brücke geprüft
    (`android-host.js`), **nicht auf einem Gerät**.
- **Ablage:** je Profil und Seerr-Server, Namen als Prüfsummen (keine Adressen, keine Kennungen), keine Zugangsdaten. Windows: `userData\notifications\*.json`;
  Web und Android: eigene Schlüssel `jellycloud.notify.*` im Speicher der Seite (der sichere Speicher der Android-App führt nur die Konfiguration). Gelöscht,
  wenn das Profil entfernt oder abgemeldet wird; Seerr trennen nimmt die Mitteilungen dieses Seerr mit; eine neue Adresse des Servers zieht sie mit.
- **Wortlaut** (`NotificationText` der Apple-App): „Dein angefragter Film ist jetzt verfügbar“, Serien mit ihren Staffeln („Staffeln 2, 3 von „…“ wurden
  deiner Mediathek hinzugefügt.“), „Erste Folgen sind verfügbar“, „Anfrage genehmigt“, „Anfrage abgelehnt“, „Anfrage fehlgeschlagen“, „Neue Anfrage“.
- Tests: `test/notifications.test.js` (die 14 Fälle aus `NotificationRulesTests`, die Fälle aus `NotificationCenterTests` ohne die zur Zahl am App-Symbol,
  die 6 aus `SystemNotificationTests`, ein Fall durch den echten `SeerrClient`; 25 + 16 Gegenproben), `test/system-notify.test.js` (Windows mit einer
  Attrappe), drei Fälle der Rückseite gegen den Test-Seerr in `test/seerr-requests.test.js`; Szenarien `notifications.js` (Port 8985) und `system-notify.js`
  (Port 8984, Benachrichtigungen abgefangen) mit 4 + 5 Gegenproben an der Oberfläche, `android-host.js` für die Android-Hülle. Nur gegen den Mock-Seerr
  geprüft, nicht gegen einen echten Seerr-Server.

## Auf diesem Gerät fortsetzen

**Seit 1.2.18 (Plan P19, nach `Core/Handoff.swift`, `Playback/RemoteControlChannel.swift`, `Features/Home/HandoffOffer.swift` und der Referenz
`Notizen/wiedergabe-uebernahme-architektur.md` der Apple-App, Regeln 1 bis 12).** Alles läuft über die öffentlichen Schnittstellen des eigenen
Jellyfin-Servers (HTTP und WebSocket), kein weiterer Dienst. Jedes Gerät ist beides: Quelle, solange es spielt, und Ziel, solange dort jemand auswählt, was
er sehen möchte (*Start*, *Filme*, *Serien*, *Anfragen*).

- **Quelle (steuerbar während der Wiedergabe):** mit dem Player meldet die App Steuerung an (`SupportsMediaControl: true`) und öffnet den Steuerkanal
  `ws(s)://<Server>/socket?deviceId=<Kennung>`, angemeldet über den Kopf `Authorization` (nie ein Token in der Adresse); beim Ende beides zurück.
  Lebenszeichen in der halben Frist des Servers (`ForceKeepAlive`), Wiederaufbau nach 5, 10, 20, 40, dann alle 60 s. Angenommen werden nur `Stop` (wie
  der eigene Knopf: zuerst `Playing/Stopped` mit der genauen Stelle, dann das Ende der eigenen Umsetzung), `Pause`, `Unpause`, `PlayPause`; alles andere
  und Unlesbares wird übergangen. Programmname `Client="Jellycloud"` wie bei allen Jellycloud-Apps.
  - *Windows* (`src/main/remote-channel.js`): der eingebaute WebSocket von Node in Electron 45 (Kopfzeilen geprüft, Entscheidung E14), keine neue
    Abhängigkeit. Grenzen: kein Proxy des Systems und keine Ausnahme für selbst signierte Zertifikate (dann wird die Sitzung nirgends angeboten).
  - *Android* (`mobile/android/.../RemoteChannel.java`, im Player `PlayerActivity`): OkHttp 4.12 (mit Zustimmung des Nutzers, E14).
- **Ziel (`src/renderer/js/handoff.js`, Regeln in `src/shared/handoff.js`):** seit 1.2.32 (Build 98 der Apple-App, Regel 18) eine Abfrage für die Angebote
  und „Läuft gerade“: alle 5 s `GET /Sessions?ActiveWithinSeconds=960`, nur solange die erste Seite von *Start*, *Filme*, *Serien* oder *Anfragen* vorne ist
  (seit 1.2.129; bis dahin nur *Start*), nicht in der Suche, nicht auf den Seiten darunter, nicht im Hintergrund und nicht während hier gespielt wird. Kapsel und
  Abfrage gibt es einmal je Rahmen (`app.js`), nicht je Seite: beim Wechsel zwischen den vier Reitern bleibt die Kapsel stehen. Der Stand liegt in
  `src/renderer/js/sessions-feed.js`. Angeboten wird eine Sitzung nur mit allen fünf Bedingungen:
  nicht dieses Gerät, **eigenes Konto**, spielt ein Video, steuerbar, Meldung höchstens 90 s alt; die jüngste zuerst. Die Übernahme selbst liest
  frisch mit `ControllableByUserId` (wie bisher).
- **Kapsel (seit 1.2.32 wie Build 98, Regeln 13 bis 17):** Glas über dem Inhalt (unten mittig, höchstens 460 px; auf dem Handy über der Reiterleiste). Zu:
  Gerät, „Läuft auf <Gerät>“ bzw. „Pausiert auf <Gerät>“ (mehrere: „Läuft auf <n> Geräten“), der Titel, ein Pfeil. Ein Klick lässt dieselbe Fläche nach
  oben zur Steuerkarte wachsen (Zeilenhöhe 0fr → 1fr, unten verankert, kein Sprung): je Gerät (höchstens drei) kleines Bild, Titel, Folge, Gerät, Stelle
  mit Zeit (läuft jede Sekunde weiter, höchstens 12 s über die Meldung), ein runder Knopf **Pause/Abspielen** und „Hier fortsetzen“. Zu mit dem Pfeil,
  einem Klick daneben (die Fläche dafür gibt es nur, solange die Karte offen ist) oder Escape. Das Ende jeder Seite hält ihr Platz; Hinweise stehen darüber,
  auch „Verbunden über …“ (bis 1.2.128 entfiel dieser, solange die Kapsel stand).
  Lange Titel (seit 1.2.35): in der Kapsel, der Karte und „Läuft gerade“ bis zu zwei Zeilen, erst danach „…“, der ganze Titel im Tooltip; die Kapsel
  wächst dafür um die zweite Zeile (unten verankert). Szenario `handoff.js` misst Zeilen, Abschneiden und Höhe.
- **Fernbedienung:** der runde Knopf hält die Wiedergabe auf dem anderen Gerät an oder setzt sie fort, ohne sie zu übernehmen:
  `POST /Sessions/<Id>/Playing/Pause` bzw. `/Unpause` nach dem gezeigten Stand, **nie `PlayPause`** (auf einen veralteten Stand bewirkte er das
  Gegenteil). Während ein Befehl unterwegs ist, nimmt der Knopf keinen zweiten an; nach Erfolg gilt der erwartete Stand höchstens 12 s gegen die
  Abfrage. Die Rückseite nimmt den Befehl nur für ein Angebot der letzten Abfrage an (eigenes Konto, steuerbar). Scheitert er: „Steuerung nicht möglich“.
  Als Empfänger genügen Windows (`player.js remote`) und Android (`PlayerActivity.onRemoteCommand`) schon: Pause und Abspielen werden umgesetzt und
  sofort mit `IsPaused` gemeldet.
- **„Läuft gerade“ (seit 1.2.32, Regeln 19 bis 21, `src/renderer/js/now-playing.js`):** Knopf in der Navigationskapsel, links neben dem Profil, nur
  solange etwas läuft und eine der vier Seiten vorne ist; ohne Zahl im Symbol (Bildschirmleser: „Läuft gerade, 2 Streams“), nicht auf dem Fernseher. Das Blatt
  zeigt je Stream Bild, „Name · Programm · Gerät“, Titel, Folge, „Pausiert“ und die Stelle. Einem Administrator nennt der Server alle Konten, anderen nur
  die eigenen; Pause/Abspielen nur bei eigenen, steuerbaren Streams, fremde nur ansehen.
- **Ablauf der Übernahme:** Eintrag prüfen → Sitzungen frisch lesen → entscheiden → Stopp (`POST /Sessions/<Id>/Playing/Stop`, nur eine eben gelesene
  eigene Sitzung) → höchstens 1,5 s auf die genaue Stelle warten → Start hier über den normalen Weg der Wiedergabe. Spielt das andere Gerät inzwischen
  etwas anderes oder nimmt den Stopp gerade nicht an, startet hier nichts („Fortsetzen nicht möglich“ mit Grund); bei jedem Fehler vor dem Stopp läuft
  es dort weiter. Nach jedem Warten wird geprüft, ob die Übernahme noch gilt (Profil, Vordergrund, kein eigener Player).
- **Einstellung:** Einstellungen › Wiedergabe › *Andere Geräte* › „„Auf diesem Gerät fortsetzen“ anzeigen“ (Standard an). Aus: keine Kapsel; die Abfrage
  läuft für „Läuft gerade“ weiter. Den Stopp anderer Geräte nimmt die App während der Wiedergabe trotzdem an.
- Tests: `test/handoff.test.js` (die 24 Fälle aus `HandoffRulesTests` und der Ablauf der Übernahme), `test/remote-channel.test.js` (Windows-Kanal gegen
  den WebSocket des Testservers), `test/handoff-backend.test.js`; 28 Gegenproben. Szenario `handoff.js` (Port 8983, beide Rollen; 6 Gegenproben an der
  Oberfläche). Der Testserver kennt `/socket`, die eigene Sitzung der App und gestellte Sitzungen anderer Geräte (`/__debug/session`, `/__debug/socket`).
  **Nicht geprüft:** zwei echte Geräte und ein echter Jellyfin-Server (Apple ↔ Windows ↔ Android), Reverse Proxy mit WebSocket, Android am Gerät.

## Übertragen auf Chromecast

Seit 1.2.133 (Windows) und 1.2.134 (Android; nicht auf Android TV und nicht im Browser). Auf dem Gerät läuft der Empfänger des Jellyfin-Projekts
(`F007D354` oder der, den der Server im Konto nennt): er holt den Titel selbst vom Server und meldet ihm die Stelle, die App ist die Fernbedienung.

- **Bedienung:** Das Cast-Zeichen steht links vom Profil und im Player neben „Vollbild“. Es öffnet die Liste der Geräte (gesucht wird nur, solange sie offen ist).
  Ist eines verbunden, laufen Filme und Folgen dort statt hier; ein Titel aus dem laufenden Player zieht an seiner Stelle um, sobald das Gerät bereit ist. Eine
  Kapsel wie „Läuft auf …“ steht auf jeder Seite; aufgeklappt hat sie Zeitleiste, Sprünge, nächste Folge, Ton und Untertitel, Lautstärke, „Hier fortsetzen“ und
  „Übertragung beenden“. Hat jemand anderes die Wiedergabe gestartet, gibt es nur „Trennen“, und die App fragt, bevor sie etwas ersetzt.
- **Gleiche Wahl wie im Player:** Stelle, Rücksprung, Fassung, Ton und Untertitel folgen denselben Regeln (`TrackWish`). Die nächsten Folgen gehen als Warteschlange
  mit („Nächste Folge automatisch“), die Serie läuft also auch weiter, wenn die App zu ist. Wählt der Server für die nächste Folge andere Spuren, lädt die App sie
  gleich mit den richtigen.
- **Die App beendet nie von selbst:** Schließen, Ruhezustand oder ein Netzwechsel lassen den Fernseher weiterspielen. Reißt die Verbindung ab, kommt sie von selbst
  wieder (Windows versucht es 5 Minuten, unter Android entscheidet das Googles Bibliothek); nach einem Neustart der App (bis 12 Stunden) schließt sie sich derselben
  Übertragung wieder an. Ein Profilwechsel trennt nur, das Abmelden beendet vorher die eigene Übertragung.
- **Android kann weniger:** Googles Bibliothek hält eine Verbindung. Beim Wechsel des Geräts endet erst das alte, dann beginnt das neue. Sie sagt auch nicht, was dort
  läuft, bevor sie verbindet: endet die Verbindung, verbindet sich die App nicht von selbst neu, sondern bietet „Erneut versuchen“ und „Hier abspielen“ an, sonst
  startete der Empfänger womöglich über einer anderen App. Wer sich nach „Trennen“ abmeldet, beendet eine dort noch laufende Übertragung nur unter Windows.
- **Welche Adresse das Gerät bekommt:** Es kennt weder `localhost` noch Namen, die nur das Heimnetz auflöst, noch ein VPN. Die App nennt ihm deshalb die Adresse, unter
  der derselbe Server (gleiche Kennung) dort erreichbar ist, und versucht eine nach der anderen. **Eine https-Adresse wird nie still gegen http getauscht**, die App
  fragt vorher; ein selbst erstelltes Zertifikat nimmt der Chromecast nie an.
- **Zugang zum Konto:** Der Empfänger bekommt das Token, ohne geht es nicht. Unter Windows muss sich das Gerät vorher als echtes Google-Cast-Gerät ausweisen
  (`google-cast-auth.js`), sonst fragt die App; unter Android prüft das Google. Nachrichten und Medienstände stehen nie im Protokoll, das Token nie in der Ablage.
- **Was der Empfänger nicht richtig macht**, gleicht die App aus (am echten Empfänger 1.3.2 gemessen): ein Tonwechsel lädt neu, weil sein eigener Befehl in jedem vierten
  Fall scheitert; jede Warteschlange endet mit einem Titel, den es nicht gibt, sonst liegt sein Startbild über dem nächsten Film; bleibt eine alte Textspur stehen,
  schaltet die App sie ab; nimmt der Server sein Ende einer Wiedergabe nicht an, meldet es die App in seinem Namen; hängt er an einem unerreichbaren Server, beginnt er neu.
- **Aufbau:** Regeln in `src/shared/google-cast.js` (Gegenstück `core/Cast.kt`, dieselben Testfälle), Ablauf in `src/main/google-cast.js` (`app/CastHub.kt`). Windows spricht
  das Protokoll selbst (`google-cast-discovery.js`, `-channel.js`, `-proto.js`, `-auth.js`), ohne neue Abhängigkeit; Android nutzt Googles Cast-Bibliothek, und die wird erst
  geöffnet, wenn jemand die Geräteliste öffnet oder eine Übertragung noch läuft. „cast“ heißt im Projekt schon die Besetzung, deshalb `google-cast`, `.gcast` und `casting_*`.
- Tests: `test/google-cast*.test.js` mit einem nachgebauten Gerät (`test/fake-cast.js`), Szenarien `google-cast.js` (Oberfläche) und `google-cast-device.js` (App und Gerät im
  Ganzen). In der Entwicklung sucht die App nie im echten Netz, nur das Gerät aus `JC_FAKE_CAST` (`host:port`). Von Hand geprüft mit dem echten Empfänger von Jellyfin in einem
  Browserfenster gegen einen echten Jellyfin 12.4. **Nicht geprüft:** ein echter Chromecast.

## Probleme an Seerr melden

Ist Seerr verbunden, steht auf der Detailseite im Menü „…“ nach dem Favoriten **Problem melden** (Symbol `warning`; seit 1.2.47 wie Apple Build 112 nur dort, vorher ein eigener Knopf in der Leiste). Es öffnet ein Fenster (`views/issue-dialog.js`), das nach der **Art** fragt (Video, Ton, Untertitel, Sonstiges, entspricht `issueType` 1 bis 4 bei Seerr) und einen **freiwilligen Kommentar** (bis 2000 Zeichen) entgegennimmt;
*Melden* ist erst nach der Wahl einer Art möglich. Ohne Kommentar geht ein Ersatztext mit der Art hin („Problem mit Ton (ohne Beschreibung, gemeldet über den Jellycloud Player)“), weil Seerr keine leere Meldung annimmt.

- **Wohin:** Filme und Serien über ihre TMDB-Nummer (`ProviderIds.Tmdb`), Staffeln und Folgen über die Serie dahinter. Bei einer Folge gehen Staffel und Folge mit (`problemSeason`, `problemEpisode`), bei Serie und Film 0 (alle). Die Überschrift nennt, worum es geht („Starfall Station · Staffel 1, Folge 2“).
  Ohne TMDB-Nummer fehlt der Eintrag im Menü (der Titel ließe sich bei Seerr nicht zuordnen), ohne Seerr-Verbindung ebenso.
- **Seerr-Nummer:** Seerr verlangt die eigene Medien-Nummer (`mediaInfo.id`), nicht die von TMDB; der Hauptprozess holt sie beim Melden aus den Details (`/movie/{id}` bzw. `/tv/{id}`). Kennt Seerr den Titel noch nicht (Bibliothek nicht synchronisiert), steht im Fenster der Hinweis,
  die Bibliothek in Seerr zu synchronisieren.
- **Fehler** erscheinen im Fenster, es bleibt offen und der getippte Text geht nicht verloren: kein Recht (403, „Dein Seerr-Konto darf keine Probleme melden“), Titel unbekannt, Seerr nicht erreichbar, abgelaufene Sitzung (Hinweis mit Weg in die Einstellungen, **nicht** die Jellyfin-Anmeldung).
  Schließt man das Fenster, während gesendet wird, und es scheitert, kommt der Fehler als Hinweis unten.
- **Technik:** IPC `seerr:issue` in `main.js` prüft jedes Feld einzeln (Art 1 bis 4, Kommentar gekürzt, Zahlen ganzzahlig), `SeerrClient.reportIssue` in `seerr.js` sendet `POST /api/v1/issue`. Die Oberfläche kennt weder Adresse noch Zugangsdaten von Seerr.
  Szenario `tools/shots/seerr-issue.js` (Mock-Seerr, Port 8897), Einheitentests in `test/seerr.test.js`. Getestet gegen den Mock, **nicht** gegen einen echten Seerr-Server.

## Startseite anpassen

*Einstellungen > Startseite* (Datei `views/settings.js`, Regeln in `src/shared/home-rows.js`, gemeinsam für Hauptprozess und Oberfläche; Werte unter `settings.home`):

- **Banner:** *Banner anzeigen* (aus: die Reihen beginnen gleich unter der Kopfleiste, im Banner laufen keine Trailer und nichts wird dafür geladen), *Banner wechselt automatisch* und *Folien im Banner* (3 bis 10, Standard 6). Das Banner zeigt
  seit 1.2.14 nur Neues aus der Mediathek, Filme und Serien abwechselnd, nur mit Hintergrundbild (wie die Apple-App; keine Trend-Folien, kein Weiterschauen darin).
  **Neue Staffeln und Folgen (seit 1.2.122, Windows und Android):** Kommt genau eine Staffel oder Folge dazu, nennt Jellyfin in *Neueste* sie statt der Serie
  (belegt an 12.4), ohne Jahr, Freigabe, Genre, Bewertung und Beschreibung. Das Banner zeigt an ihrer Stelle die Serie (`bannerItems`), mit Angaben, *Abspielen* bzw.
  *Fortsetzen* und Herz wie bei einem Film; alle fehlenden Serien kommen mit einer Anfrage gleich nach den Neuzugängen, beim Blättern fragt niemand nach. Bis 1.2.121 stand
  eine Staffel unter Windows ohne Angaben und ohne *Abspielen* da, unter Android fehlte die Serie im Banner. Die Karte einer Staffel nennt jetzt Serie und Staffel, hat keinen
  Abspielknopf (er spielte nichts ab) und öffnet unter Android wie unter Windows die Serie mit dieser Staffel (bis 1.2.121 eine fast leere Seite).
- **Top 10:** Zeitraum und *Aktuell* (siehe *Top 10 Filme und Top 10 Serien*).
- **Reihen:** Jede Reihe (*Weiterschauen*, *Als Nächstes*, *Neu in <Bibliothek>* je Bibliothek, *Favoriten*, *Top 10 Filme*, *Top 10 Serien*, *Filme im Trend*; so ist auch die Standardreihenfolge wie in der Apple-App: **Weiterschauen und Als Nächstes stehen ganz oben**, dann die Top 10, `TOP_ROWS` in `src/shared/home-rows.js`) hat eine Nummer, einen Schalter und Pfeile nach oben und unten. Gespeichert werden nur die Wünsche (`order`, `hidden`), und zwar **je Profil** (Server und Benutzer, seit 1.2.4 wie in der Apple-App; Banner und Folien gelten für das Gerät): die Reihen bleiben beim Abmelden gespeichert, die bisherigen des Geräts gingen beim Update einmal an jedes gemerkte Profil. Eine neue Bibliothek (oder Reihe) steht hinter der Reihe, hinter der sie in der Standardreihenfolge stünde (seit 1.2.5; vorher ganz unten),
  eine gelöschte lässt die Einstellung wirkungslos stehen. Reihen ohne Inhalt (nichts angefangen, keine Favoriten) fehlen auch eingeschaltet. Ohne Seerr stehen *Filme im Trend* und die Top 10 ausgeschaltet und gesperrt da, mit dem Grund darunter; ihr Platz und ihr Schalter bleiben gemerkt.
- **Alles ausgeblendet:** Sind alle Reihen und das Banner aus, zeigt die Startseite einen Hinweis mit Weg in die Einstellungen statt einer leeren Fläche. „Noch nichts da“ steht nur, wenn weder Banner noch eine Reihe dasteht; kommt eine
  Reihe von Seerr dazu, geht der Hinweis.
- **Wirkt sofort** wie die übrigen Einstellungen (Seiten im Speicher werden verworfen). Eine von Hand veränderte `config.json` wird geprüft (`homeConfig`: Grenzen, Typen, doppelte und fremde Einträge). *Startseite zurücksetzen* stellt Reihenfolge, alles eingeschaltet und 6 Folien wieder her.
- Szenario `tools/shots/home-customize.js` (Port 8797), Einheitentests `test/home-rows.test.js`.

## Discord Rich Presence

*Einstellungen > Discord* zeigt in Discord, was du gerade schaust, wie bei einem Spiel („Schaut Paper Moons“ mit Poster, Jahr und Genres, Fortschrittsbalken). Gedacht wie [jellyfin-rpc](https://github.com/kennethsible/jellyfin-rpc), nur eingebaut: kein zweites Programm, keine Abfrage des Servers,
die App weiß selbst, was läuft. **Aus, bis du es einschaltest.**

- **Einrichten:** keine. Discord verlangt für Rich Presence eine *Anwendung* im Entwicklerportal; die Anwendung **Jellycloud Player** (Application-ID `1568667335957676082`, öffentlich, kein Geheimnis) ist eingebaut (`DEFAULT_CLIENT_ID` in `discord-presence.js`), wie bei jellyfin-rpc. Einschalten, fertig. In Discord muss das Teilen der Aktivität
  eingeschaltet sein, und die Discord-**App** muss auf demselben Rechner laufen (nicht nur im Browser). *Verbindung testen* zeigt kurz eine Testanzeige in deinem Profil.
- **Name in Discord:** frei wählbar (bis 128 Zeichen), steht in Discord bei „Schaut …“ (Feld `name` der Aktivität, braucht ein aktuelles Discord); leer = der Name der Anwendung („Jellycloud Player“). Der Knopf *Servername* setzt den Namen deines Jellyfin-Servers ein, wie `SHOW_SERVER_NAME` bei jellyfin-rpc. Die Testanzeige trägt den eingestellten Namen schon.
  Der Titel bleibt davon unberührt, auch bei *Titel verbergen* gilt der Name.
- **Eigene Anwendung (optional):** Wer ein eigenes Symbol oder einen eigenen Anwendungsnamen im Profil will, legt im Entwicklerportal (Knopf *Entwicklerportal öffnen*) selbst eine Anwendung an und trägt deren ID unter *Eigene Application-ID* ein; sie gilt dann statt der eingebauten. Eine halb getippte ID ist ein Fehler
  (Hinweis), kein stiller Rückfall auf die eingebaute.
- **Anzeige:** Art *Schaut* (`type` 3), im Status der Titel (`status_display_type` 2). Film: Titel, darunter Jahr und zwei Genres. Folge: Serienname, darunter `S1E2 · Titel der Folge`. Dazu das **Poster** und der **Fortschritt** als Beginn und Ende (Discord rechnet den Balken selbst weiter, Unix-Zeit in Sekunden), bei Tempo ≠ 1 mit dem Tempo gerechnet.
  **Pause:** kein Balken, „Pausiert · …“ im Text. **Sprung** oder Stocken: der Balken zieht nach. Normales Weiterlaufen sendet nichts. Nach dem Ende bleibt die Anzeige noch 3 s stehen (zwischen zwei Folgen kein Flackern), dann wird sie entfernt; beim Beenden der App sowieso.
- **Poster:** Discord holt das Bild selbst aus dem Internet, es muss also öffentlich erreichbar sein. *Automatisch*: das Poster von **TMDB** (Adresse über Seerr: TMDB-Nummer des Films bzw. der Serie, `details.posterPath`, Größe w500; verrät Discord nichts über deinen Server), sonst vom **eigenen Server**, aber nur wenn er per `https`
  mit öffentlichem Namen erreichbar ist (nicht `localhost`, `192.168.x.x`, `*.local`, `*.ts.net`, nur `http`; die Bildadressen von Jellyfin brauchen keine Anmeldung, in der Adresse steht nie ein Token), sonst kein Poster. Wählbar sind auch *TMDB*, *Von meinem Server* und *Kein Poster*. Folgen zeigen das Poster der Serie.
  Kommt das Poster langsamer als 1,5 s, steht die Anzeige erst ohne Bild und bekommt es nach.
- **Datenschutz:** *Titel verbergen* zeigt nur „Schaut einen Film“ bzw. „Schaut eine Serie“, ohne Titel, Poster und Knopf. *Link zur Titelseite* (aus) fügt einen Knopf „Auf IMDb ansehen“ hinzu (Filme sonst „Auf TMDB ansehen“; nur öffentliche Seiten, nie eine Adresse des eigenen Servers) und macht den Titel zum Link (`details_url`). **Discord zeigt einem den eigenen Knopf nicht an**, nur anderen (bekanntes Verhalten des Discord-Programms); den Titel-Link siehst und klickst du auch selbst (braucht ein aktuelles Discord). Zu Discord gehen sonst
  weder Benutzername, Token noch Serveradresse (außer bei der Poster-Quelle *Von meinem Server*). Das prüft das Szenario mit.
- **Verlässlichkeit:** Läuft Discord nicht, steht in den Einstellungen „Discord ist nicht erreichbar“, und bei laufender Wiedergabe wird alle 15 s neu versucht; wird Discord neu gestartet, verbindet die App neu und zeigt wieder an. Eine abgelehnte Application-ID wird nicht in Schleife wiederholt (Status „Discord kennt diese Application-ID nicht“),
  eine neue ID oder Aus- und Einschalten ist ein neuer Versuch. Aktualisierungen gehen höchstens alle 5 s hinaus (Discord drosselt), die neueste gewinnt. Lehnt ein älteres Discord Felder ab, versucht die App schlichtere Fassungen (ohne `status_display_type`, dann ohne Knopf und als „Spielt“) und merkt sich die erste, die klappt.
- **Technik:** `src/main/discord-ipc.js` spricht das Protokoll der Discord-App ohne Zusatzpaket (benannte Pipe `\\?\pipe\discord-ipc-0` bis `-9`, Pakete aus Opcode und Länge, Handshake mit der ID, `SET_ACTIVITY` mit `pid` und `nonce`), `src/main/discord-presence.js` baut die Anzeige und hält Verbindung, Drosselung und Wiederholung
  (`DiscordPresence`), der Player meldet Änderungen über das Ereignis `nowplaying` (`PlayerController.nowPlaying()`), `main.js` verdrahtet es (IPC `discord:status`, `discord:test`). Einstellungen `settings.discord` (`enabled`, `clientId`, `poster`, `hideTitle`, `button`).
  Tests: `test/discord-ipc.test.js` und `test/discord-presence.test.js` gegen eine Fake-Pipe (`test/fake-discord.js`), Szenario `tools/shots/discord.js` (Port 9097, Fake-Discord über `JC_DISCORD_PIPE`, nur mit `JC_DEV=1`).
  **Nicht gegen ein echtes Discord getestet** (auf dem Entwicklungsrechner läuft keins): Aufbau des Protokolls und die Felder folgen Discords Dokumentation und anderen Bibliotheken. Zeigt Discord etwas anders an als hier beschrieben, bitte den Status in den Einstellungen ansehen und melden.

## Startanimation

Beim Start der App läuft rund 2,7 Sekunden ein kurzer Vorspann wie bei Netflix (`src/renderer/js/splash.js`, Stile im Abschnitt *Startanimation* von `app.css`): auf dunklem Grund **zeichnet sich der Umriss der Wolke** (ein Funke läuft den Strich entlang), das **Dreieck springt auf**, ein **Lichtblitz** und ein Ring gehen vom Logo aus, der Schriftzug **JELLYCLOUD** erscheint Buchstabe für Buchstabe,
dann **fährt die Kamera durch das Logo hindurch**: es wächst über den Bildschirm, die Oberfläche blendet dahinter ein, der dunkle Grund verschwindet. Alles besteht aus Elementen, SVG und CSS-Animationen, ohne Bild- oder Tondatei (einen Ton gibt es bewusst nicht).

- **Wann:** nur beim Start der App, nicht bei jedem Neuaufbau (erneute Anmeldung, Sprachwechsel, F5). Sie beginnt, sobald die Einstellungen geladen sind; darunter baut sich die Oberfläche ganz normal auf (Anmeldung, Startseite, Banner und Trailer), unsichtbar bis zum Zoom. Ist das Fenster noch nicht zu sehen (Autostart minimiert), wartet sie, bis man es öffnet.
- **Überspringen:** ein Klick oder eine Taste, der Vorspann blendet dann in 0,26 s aus (der Klick fällt nicht auf die Seite durch).
- **Eingaben ab dem ersten Bild der Oberfläche** (seit 1.2.100, Apple-App Build 147): Sobald die Oberfläche einblendet (Zoom durch das Logo oder Überspringen), nimmt der Vorspann keine Klicks mehr an, sie treffen, was darunter erscheint (`html.splash-reveal #splash { pointer-events: none }`). Bis 1.2.99 lag er noch 0,75 s darüber und machte aus jedem Klick nur „Überspringen“. Die Android-App hält es genauso: nur solange der Vorspann die Seite verdeckt, überspringt ein Tipp (`StartAnimation.kt`, `StartAnimationInputTest`).
- **Kein Schalter, keine Vorschau** (seit 1.2.4, wie in der Apple-App). Mit der Systemeinstellung *Bewegung reduzieren* läuft eine ruhige Fassung in 45 % der Zeit (ohne Ring, Lichtblitz und Zoom, die Oberfläche blendet nur ein).
- **Hinweise warten:** Der Hinweis nach einem Update („Neu: …“ bzw. „Aktualisiert auf …“) erscheint erst nach dem Vorspann (`afterSplash()`), sonst wäre er darunter unsichtbar abgelaufen.
- **Leicht zu halten:** Nur das Logo zoomt (die Glanz-, Blitz- und Ringebene blenden vorher aus, hochskaliert wären sie riesige, teure Flächen). In der VM ohne Grafikkarte liegt der größte Bildabstand bei rund 35 ms.
- **Szenarien:** `--shots` meldet der Oberfläche `devNoSplash` (nur mit `JC_DEV=1`, `main.js`), damit die Startanimation die anderen Läufe nicht verdeckt; `tools/shots/startup-anim.js` schaltet sie mit `ctx.splash(true)` ein und prüft Ablauf, Überspringen, die ruhige Fassung (`ctx.reducedMotion`) und das Warten bis das Fenster sichtbar ist.

## Neu laden und Metadaten

**F5** oder *Profil › Neu laden* holt die Daten der sichtbaren Ansicht neu vom Server, **Strg+Umschalt+R** leert zusätzlich den Bildspeicher und baut alles neu auf (etwa wenn sich Bibliotheken ändern).
Auf der Detailseite bietet der Knopf *Mehr* außerdem *Fehlende Metadaten ergänzen* und *Metadaten und Bilder ersetzen*: Der Server holt sie neu (`POST /Items/{id}/Refresh`), danach lädt die Seite selbst neu.
Das dürfen nur Administratoren; sonst erscheint eine verständliche Meldung. Bei großen Serien arbeitet der Server länger, dann hilft ein späteres *Neu laden*.

## Einstellungen wirken sofort

Startseite und Bibliothek bleiben beim Verlassen im Speicher des Routers (schnelles Zurück) und lesen die Einstellungen beim Aufbau. Ändert man in den Einstellungen etwas, das sie betrifft (alles unter *Startseite*, *Banner wechselt automatisch*, *Postergröße*,
*Spoilerschutz*, alle *Trailer*-Einstellungen; `LIVE_VIEW_KEYS`), verwirft `settings.js` die gemerkten Ansichten (`invalidate()`), und der nächste Besuch baut sie mit den neuen Werten auf, ohne Neuladen. Reine Darstellung (Theme, Akzent) wirkt sofort per CSS und
lässt die gemerkten Seiten in Ruhe. Das Szenario `tools/shots/settings-live.js` prüft es.

## Verwaltung (Administratoren)

Ist das Jellyfin-Konto **Administrator** (`Policy.IsAdministrator` aus `GET /Users/Me`; seit 1.2.7 liest es die Verbindungsprüfung beim Start mit, neben den Bibliotheken; ein Fehler dabei heißt „kein Administrator“), erscheint im Profilmenü der Eintrag *Verwaltung* vor den Einstellungen (`#/admin`). Alle anderen sehen nichts davon, und die Adresse zeigt nur „Nur für Administratoren“. Der Server prüft die Rechte ohnehin: Ohne sie antwortet er auf jede dieser Anfragen mit 403,
die Oberfläche meldet es verständlich. Bereiche (Seitenleiste wie in den Einstellungen):

- **Server:** Name, Version, Betriebssystem, Adresse, „Neustart nötig“; **Bibliotheken durchsuchen** (`POST /Library/Refresh`); **Server neu starten** und **herunterfahren** (`POST /System/Restart`, `/System/Shutdown`), jeweils mit
  **doppelter Rückfrage** (erst die Frage, dann „Letzte Rückfrage“ mit dem Servernamen).
- **Aufgaben:** die geplanten Aufgaben nach Kategorie mit Zustand („Läuft (43 %)“ mit Balken, „Zuletzt vor 3 Stunden: abgeschlossen/fehlgeschlagen“), **Starten** und **Stoppen**. Die Ansicht aktualisiert sich alle 5 s von selbst
  (nicht bei verstecktem Fenster, laufendem Video oder offenem Dialog).
- **Aktivität:** aktive Sitzungen (wer schaut was, auf welchem Gerät, Position, pausiert) und das Aktivitätsprotokoll (Fehler rot, Warnungen gelb), ebenfalls mit Selbstaktualisierung.
- **Benutzer:** Liste mit Kennzeichen (Administrator, Du, Gesperrt, Ohne Passwort) und letzter Aktivität; **anlegen**, **sperren/entsperren** (die Richtlinie wird gelesen und komplett mit geändertem `IsDisabled` zurückgeschrieben, wie der
  Server es verlangt), **Passwort zurücksetzen** oder **neu setzen**, **löschen** (rote Rückfrage). Das eigene Konto hat kein Menü, andere Administratoren lassen sich nicht sperren; beides prüft auch der Hauptprozess.
- **Einträge verwalten:** Auf der Detailseite hat *Mehr* für Administratoren den Abschnitt *Verwalten*: **Metadaten bearbeiten** (Titel, Originaltitel, Slogan, Beschreibung, Jahr, Altersfreigabe, Genres, Tags; gespeichert wird nur,
  was sich geändert hat; der Eintrag wird frisch gelesen und ganz zurückgeschickt, damit nichts verloren geht), **Identifizieren** (Online-Suche mit Name und Jahr, Klick auf einen Treffer und Bestätigung ersetzen Metadaten und Bilder; nur
  Filme und Serien) und **Vom Server löschen** (rote Rückfrage mit dem Titel; danach zur Startseite).

Sicherheit: Alle Kennungen werden im Hauptprozess geprüft, bevor sie in einen Pfad gelangen (nur Hex-Ziffern und Bindestriche), Texte sind in Länge und Zeichen begrenzt (`checkId`, `checkText`, `checkList` in `jellyfin.js`), Passwörter
laufen nur im Hauptprozess und stehen in keinem Protokoll. Die Dialoge (`openModal`, `confirmDialog` in `ui.js`) halten den Fokus im Fenster, Escape bricht ab, bei gefährlichen Aktionen liegt der Fokus auf *Abbrechen*.
Getestet wird gegen den Mock-Server (`setAdmin(true)` schaltet seine Verwaltungsfunktionen frei, sonst antwortet er 403): `test/admin.test.js` (Client, Prüfungen, Schutzregeln) und `tools/shots/admin.js` (Oberfläche). Gegen einen echten
Server ist es **nicht** geprüft.

## Autostart

*Einstellungen > Allgemein*: **Mit Windows starten** trägt die App in den Windows-Autostart ein (nur in der installierten App, in der Entwicklung bleibt die Registry unberührt), **Minimiert starten**
lässt das Fenster beim automatischen Start in der Taskleiste. Der Eintrag wird bei jedem Start mit der Einstellung abgeglichen (etwa nach einem Umzug der App).

## Updates

Die App aktualisiert sich selbst (`src/main/updater.js`, ohne Fremdpakete). Die **Update-Quelle ist fest eingebaut**: die Release-Dateien eines öffentlichen GitHub-Repos,
`https://github.com/KaterBeratung/Jellycloud-Player/releases/latest/download/` (`DEFAULT_UPDATE_SOURCE` in `src/main/config.js`). Diese Adresse liefert ohne Anmeldung immer die Dateien des neuesten Releases
(GitHub leitet sie auf eine signierte Adresse eines anderen Servers weiter, das folgt der Updater).

**Die Quelle ist weder zu sehen noch zu ändern**: In den Einstellungen gibt es dafür weder ein Feld noch einen Schalter (unter *Allgemein > Updates* nur *Automatisch nach Updates suchen*), sie steht nicht in der Konfigurationsdatei,
und ein Versuch, sie über die Oberfläche zu setzen (`settings:set` mit `updateSource` oder `updateCustom`), wird im Hauptprozess verworfen. Konfigurationsversion 9: Werte der Versionen 7 und 8 (`updateSource`, `updateCustom`) werden beim Start
entfernt, auch aus der Datei; hieß eine alte Einstellung „keine Updates“ (in Version 7 geleert, in Version 8 eigene Quelle ohne Eintrag), bleibt das als ausgeschaltete automatische Prüfung. Die Quelle zu wechseln heißt, `DEFAULT_UPDATE_SOURCE`
zu ändern und neu zu bauen. Tests und Entwicklung setzen eine Quelle über `updater.getSource` (so macht es `tools/shots/update.js`).

Der Updater selbst kann mehr als die App nutzt (für Tests und eigene Zwecke): Er versteht eine https-Adresse oder einen Ordner und rückt GitHub-Seitenadressen zurecht (`github.com/NAME/REPO`, `…/releases`, `…/releases/latest`,
`…/releases/tag/vX`, `github:NAME/REPO`). Liefert eine Adresse eine Webseite statt der Datei (HTML), meldet er das klar („liefert eine Webseite statt der Datei latest.json …“) statt „zu groß“;
Anlass war `…/releases/latest.json` auf GitHub, das eine 157 KB große HTML-Seite zurückgibt.

**Quelle (Aufbau)**: eine Adresse (`https://…/jellycloud/`) oder ein Ordner. Darin liegen zwei Dateien:

| Datei | Inhalt |
| --- | --- |
| `latest.json` | `{ "version", "file", "size", "sha512", "date", "notes" }` (`notes` erscheint unter *Neu in dieser Version*) |
| `Jellycloud-Player-Setup-<Version>.exe` | der Installer |

**Direkter Download-Link, immer die neueste Version:** `https://github.com/KaterBeratung/Jellycloud-Player/releases/latest/download/Jellycloud-Player-Setup.exe`. Dafür hat jedes Release neben dem Installer mit Versionsnummer eine **Kopie mit festem Namen** (`Jellycloud-Player-Setup.exe`, dieselbe Datei):
GitHub löst `latest/download/<Name>` nur für einen festen Namen auf, mit Versionsnummer im Namen änderte sich der Link bei jedem Update. Die App selbst nutzt weiter den Namen mit Versionsnummer aus `latest.json`.

**Veröffentlichen auf GitHub**: Nach dem Bau und `tools\publish-update.ps1` lädt `tools\publish-github.ps1` den Installer, die Kopie mit festem Namen und `latest.json` als Release `v<Version>` in das Repo hoch (`-DryRun` zeigt nur an, `-Repo NAME/REPO`
wählt ein anderes, `-StableOnly` lädt nur die Kopie mit festem Namen zu einem schon veröffentlichten Release nach). Das Release wird zuerst als **Entwurf** mit beiden Dateien angelegt und erst dann veröffentlicht, damit `latest` nie auf ein Release ohne Dateien zeigt; danach folgt eine Gegenprobe ohne Anmeldung (Version in
`latest.json`, Größe des Installers über die öffentliche Adresse). Das Skript nutzt die GitHub CLI (`gh`, angemeldet mit `gh auth login`; gesucht im PATH und unter `%LOCALAPPDATA%\gh-cli\bin`). Das Repo ist öffentlich und enthält
nur Releases: **jeder kann den Installer laden**. Darin steckt `mpv` (GPL), der Lizenzhinweis dazu steht in `THIRD-PARTY.txt` (im Installer unter `resources`, in der App unter *Info > Lizenzen anzeigen*).

`tools\publish-update.ps1` schreibt `latest.json` für den Installer der Version aus `package.json` (Größe, SHA-512, Datum). Ohne Angaben landet sie neben dem Installer in `dist` (das ist dann schon eine gültige Quelle),
mit `-Out <Ordner>` werden Installer und `latest.json` dorthin kopiert (ältere Installer dort werden entfernt, `latest.json` kommt zuletzt). `-Notes "…"` oder `-NotesFile datei.txt` setzt den Text zu den Neuigkeiten.

**Ablauf**: Die App sucht vier Sekunden nach dem Start (im Hintergrund, der Start wartet nicht darauf) und danach alle sechs Stunden (abschaltbar: *Automatisch nach Updates suchen*), außerdem auf Knopfdruck unter *Einstellungen > Info*.
Ist die Version in `latest.json` höher als die laufende, steht auf jeder Seite in der rechten Ecke der Kopfleiste eine Glaskapsel: „Update verfügbar“, darunter die Version. Ein Klick führt zu *Einstellungen > Info*. Sie bleibt über erneute und gescheiterte Suchen hinweg stehen, bis eine kein Update mehr findet, und
nennt den Stand: „Update wird geladen“, danach „Update bereit“. Sonst meldet nichts das Update: ein Ereignis, eine Meldung (Wunsch des Nutzers; bis 1.2.128 gab es dafür einen grünen Punkt am Profil, eine Zeile im Profilmenü und einmal je Version einen Hinweis unten).
Fehler der automatischen Prüfung bleiben stumm. *Herunterladen* zeigt den Fortschritt und lässt sich abbrechen; danach ist die Datei geprüft und *Installieren und neu starten*
startet den Installer still (`--updated /S --force-run`), die App beendet sich, der Installer ersetzt sie und startet die neue Version. Nach dem Start meldet ein Hinweis die Neuerung („Neu: …“) oder, wenn es keine gibt, „Aktualisiert auf Version …“.
Nichts wird ohne Klick geladen oder installiert; während einer Wiedergabe lehnt die App das Installieren ab.

**Schutz**: Es zählt nur https (`http` nur für `localhost`/`127.0.0.1`), keine Zugangsdaten in der Adresse, und `latest.json` wird streng geprüft (Version, Dateiname nur nach dem Muster `Jellycloud-Player-Setup-<Version>.exe`
und passend zur Version, Größe, SHA-512). Der Download wird nach Größe und Prüfsumme kontrolliert und vor dem Start des Installers noch einmal (die Datei könnte inzwischen ausgetauscht worden sein). Es wird nie eine gleiche oder ältere Version
angeboten. Der Installer ist **nicht signiert**: Vertrauen heißt, wer in die Quelle schreiben darf, bestimmt, was installiert wird. Halte die Quelle deshalb so privat wie den Rechner, auf dem sie liegt.
Heruntergeladene Installer liegen in `%APPDATA%\Jellycloud Player\updates` und werden beim nächsten Start aufgeräumt.

Gegen das **echte GitHub** geprüft (Release `v0.0.30` im Repo, 2026-11-04): Die Standard-Quelle liefert `latest.json`, die App mit Version 0.0.29 meldet 0.0.30 samt Neuigkeiten, mit 0.0.30 „aktuell“, und der Installer-Abruf wird auf die
signierte Adresse weitergeleitet (HTTP 200, richtige Länge, `MZ`-Kopf). Ein vollständiger Download und ein echtes stilles Installieren über GitHub wurden dabei noch **nicht** ausgeführt.

Geprüft: `test/updater.test.js` (gegen einen lokalen Webserver: Quelle, `latest.json`, Prüfen, Laden mit Fortschritt, Abbruch, Verbindungsabbruch, falsche Prüfsumme, zu kleine und große Dateien, Installieren mit allen Sperren,
Ordnerquelle, Aufräumen, Zeitplan) und `tools/shots/update.js` (Oberfläche durch Electron mit echtem `net.fetch`). Der echte Installer wurde dabei **nicht** gestartet (Start und Beenden sind im Szenario ersetzt);
dass `--updated`, `--force-run` und `/S` die richtigen Schalter sind, steht in den NSIS-Vorlagen von electron-builder (`installSection.nsh`: nach einem stillen Lauf startet die App nur mit `--force-run`).

## Leistung großer Bibliotheken

Die Bibliothek teilt jede nachgeladene Seite in einen eigenen Block (`content-visibility`), statt ein einziges wachsendes Raster neu zu berechnen. Gemessen mit `tools/shots/perf-library.js`
(3000 Filme, VM ohne GPU): Laden bis zum Ende 94,9 s auf 38,2 s, lange Aufgaben beim Laden 25,4 s auf 0, Bildzeit beim Zurückscrollen 156 ms auf 31 ms. Tags auf Karten haben keinen Weichzeichner.

## Arbeitsspeicher der Startseite

Gemessen mit Mock-Server in der VM (Summe der privaten Bytes aller Prozesse, `getAppMetrics`): Startseite ohne Trailer rund 200 bis 280 MB, mit laufendem Full-HD-Trailer im Banner rund 450 bis 500 MB. Der Trailer ist ein eigener
YouTube-Prozess und der größte Posten (angehalten kostet er genauso viel). Deshalb baut `trailer.js` den Player ab, wenn das Fenster oder der Trailer länger als eine Minute verdeckt oder aus dem Blick ist (`REST_RELEASE_MS`): auf der
Startseite danach wieder rund 230 MB (Arbeitssatz 1051 auf 658 MB). Das Bildspeicher-Limit im Hauptprozess liegt bei 64 MB (vorher 128 MB). Wer weniger will, schaltet *Trailer > Auch auf der Startseite* aus oder stellt die Trailer-Qualität
auf 720p (Banner-Trailer 720p statt 1080p: rund 85 MB weniger). Die Neuzugänge je Bibliothek werden gleichzeitig mit Weiterschauen, Als Nächstes und Favoriten geladen (früher danach), die Startseite steht eine Wartezeit früher.
Szenario: `tools/shots/trailer-release.js`.

## Ambient Glow

Wie in der Apple-App liegt hinter dem Inhalt ein **weicher Lichtschein vom oberen und unteren Rand** (Regeln: `src/shared/glow.js`, Ebene: `src/renderer/js/glow.js`,
Einstellungen: `src/renderer/js/views/glow-settings.js`). Er ersetzt die laufende, unscharfe Aurora der Anmeldung und auf der Startseite den Hintergrundton aus
dem Bild (der bleibt nur auf Detailseiten, Einstellung *Hintergrund der Detailseite aus dem Bild*; beide liegen nie übereinander).
- **Bereiche:** Startseite, Filme (Bibliotheken mit Filmen), Serien, Suche, Anfragen, Mediatheken (von der Startseite geöffnete Bibliotheken), Anmeldung,
  Einstellungen (auch Verwaltung). Kein Ambient Glow auf Detailseiten, im Player, in Menüs und Dialogen. Jede Seite nennt ihren Bereich (`data-glow`).
- **Form:** je Rand ein elliptischer Verlauf, Mittelpunkt 8 % der Höhe außerhalb des Randes, Deckkraft in der Mitte Intensität × 0,85, Glockenabfall in 15 Stufen;
  jeder Schein reicht 58 % der Fensterhöhe, höchstens 760 px (Handy-Ansicht 600). Zwei Farben laufen quer über den Lichtfleck (als Maske). Keine Unschärfe,
  keine laufende Bewegung, fest hinter dem Inhalt; Wechsel blenden in 0,3 s.
- **Startseite:** von unten bis unter die Unterkante des Banners (mindestens 160 px), von oben erst ohne Banner oder wenn es ganz hinausgescrollt ist.
  Beim Scrollen wächst der untere Schein mit der Unterkante, bis er so hoch steht wie auf den anderen Seiten (seit 1.2.141, Windows und Android; bis 1.2.140
  und in der Apple-App bleibt er auch gescrollt so niedrig wie in Ruhe). Er beginnt nie unter dem Banner, sonst stünde an dessen deckender Unterkante eine harte
  Kante: reicht der Platz für die Mindesthöhe nicht (kleine Fenster), rutscht er nach unten (`glow.js` `placeBottom`, `AmbientGlow` in Kotlin; per Transformation).
- **Einstellungen** (*Erscheinungsbild*, direkt nach Design und Akzentfarbe): Vorschau, Ein/Aus, Intensität, Farbverlauf; 14 vorgegebene Verläufe und zwei eigene
  Farben oder sechs feste Einzelfarben und eine eigene (beide Wahlen getrennt gemerkt); je Bereich *Allgemein*, *Eigene* (dieselben Zeilen, *Bereich zurücksetzen*)
  oder *Aus*; *Ambient Glow zurücksetzen* mit Rückfrage. Standard: an, Verlauf Lila zu Blau, 100 %. Eigene Farben werden für die Fläche so weit abgedunkelt,
  dass weiße Schrift auf der stärksten Stelle 4,5:1 hat. Gespeichert in `settings.glow` (nur was vom Standard abweicht, tolerant gelesen).
- **Tests:** `test/glow.test.js` (Fälle aus `GlowStyleTests` der Apple-App), Szenario `tools/shots/glow-look.js` (Bereiche, Startseite, Einstellungen, Speichern; Aufnahmen `GL-*.png`).
## Tags

Die Formate eines Titels stehen als **Tags wie in der Apple-App** (Regeln und Farben: `src/shared/media-tags.js`, Baustein: `src/renderer/js/tags.js`, Gestaltung:
Abschnitt „Tags“ in `app.css`). Es gibt **keinen Schalter** dafür (früher *Qualitäts-Badges*; ein gespeicherter Wert fällt beim Laden weg).
- **Welche:** Premium-Bild (4K, genau ein HDR-Format: Dolby Vision vor HDR10+ vor HDR10 vor HLG, „HDR“ nur ohne bestimmtes), Premium-Ton (höchstens einer:
  Dolby Atmos, DTS:X, Dolby TrueHD, DTS-HD MA, FLAC/ALAC, LPCM; nur mit Nachweis, nie nach dem Namen der Spur), wie der Server liefert (Direct Play, Direct
  Stream, Transcoding) und gewöhnliche Angaben (HD, 1440p, 720p, SD, Bildcodec, Tonformat, Kanäle). Nichts doppelt: neben einem Premium-Ton steht sein Codec nicht.
- **Wo:** Karten und Top 10 unten links nur die Auflösung, „4K“ oder „HD“ (seit 1.2.90 wie Apple 119.22; 1440p, 720p und SD ohne Tag); Plakate von Seerr an derselben Stelle den Stand (seit 1.2.126 setzt `posterTags` in `tags.js` beide, 8 px von links und unten); Detailseite nur die hervorgehobenen (seit 1.2.47): Wiedergabe, Premium-Auflösung, HDR,
  Premium-Ton der **gewählten** Tonspur, einzeilig (reicht der Platz nicht, fallen die hinteren weg). Jahr, Laufzeit und Bewertung bleiben Text.
- **Ecke der Karten** (`src/shared/card-corner.js`, wie `CardCorner` der Apple-App, 119.22): gesehen der Haken, Serien, Staffeln und Sammlungen die Zahl
  der ungesehenen (ganz gesehen der Haken), ein angefangener Film auf Plakaten und in den Top 10 ein Ring mit dem Fortschritt an der Stelle des Hakens (dunkle
  Scheibe, weißer Bogen ab oben); nie Haken und Ring zugleich, Folgen und Serien nie ein Ring. Den Balken am unteren Rand hat nur die breite Karte
  (*Weiterschauen*). Ring und Balken nennen „45 Prozent gesehen“. Szenario `card-corner.js`.
- **Aussehen:** feste Farbpaare je Art (4K Gold, Dolby Vision Violett zu Indigo, Atmos Eisblau zu Indigo, Direct Play Grün …), unabhängig von Design und
  Akzentfarbe. Fläche aus den zwei Farben auf feste Helligkeit gebracht, Tiefe oben hell, unten dunkel, Kontur 1 px, Schrift mindestens 7:1 zur Fläche
  (`test/media-tags.test.js`), dazu ein Schein: einmal je Art, Größe und Stärke mit einem Canvas gerechnet und als `border-image` gedehnt, ohne Weichzeichner
  zur Laufzeit. Klein 17 px (Karten, Banner), normal 22 px (Detailseite). Gewöhnliche Angaben neutral: über Bildern Schwarz 55 %, auf der Seite Schriftfarbe 12 %.
- **Wiedergabe-Tag der Detailseite:** `window.jc.playbackOutlook` fragt den Server wie beim Start (Hauptprozess `player.outlook`, Android `JCHost.outlook`),
  ohne abzuspielen, für Version, Ton- und Untertitelspur; bis zur Antwort hält ein unsichtbarer Platzhalter den Platz. Es leuchtet ruhiger (Kontur 70 %,
  Schein 45 %) als die Formate der Datei. Im Browser ohne Hülle gibt es keins. Zu den Tags im Player siehe *Überspringen, nächste Folge, Tags und Bildformat*.
## Versionen

Jede Änderung erhöht die Version in `package.json` (und den Wurzeleintrag in `package-lock.json`): 0.0.1 bis 0.0.50, danach 1.1.x. Die Version erscheint unter *Info* und im Namen des Installers.

## Bitratensteuerung

Seit 1.2.20 (Plan P21) wie in der Apple-App (`Notizen/bitratensteuerung.md` dort): **im Heimnetz keine eigene Grenze der App, über das Internet hat die
Grenze des Servers immer Vorrang**, gleich was in der App gewählt ist. Die Regeln stehen für Windows und Android gemeinsam in `src/shared/bitrate.js`.

**Obergrenze einer Anfrage** (`planBitrate`, `bitrateCeiling`), von oben nach unten:

1. Die Grenze des Servers für Streaming über das Internet (nur extern): nie mehr. Jellyfin nimmt die des Kontos (`/Users/Me`, `Policy.RemoteClientBitrateLimit`),
   ohne sie die des Servers (`/System/Configuration`, nicht für jedes Konto lesbar), wie `MediaInfoHelper.GetMaxBitrate` im Quelltext von Jellyfin (bis 1.2.19 nahm die App
   die kleinere der beiden).
2. Die Wahl in der App (*Einstellungen > Netzwerk > Bitratengrenze*: *Automatisch*, 40, 20, 8, 4, 2 Mbit/s, seit 1.2.125
   dieselbe Liste `STEPS` und dieselben Namen wie im Player; ein gespeicherter anderer Wert, etwa 10 oder 5 aus früheren Versionen, gilt weiter und steht dabei, solange er
   gewählt ist; im Player für die laufende Wiedergabe). *Automatisch* setzt keine eigene Grenze: über das Internet gilt damit genau die Grenze des Servers, ohne sie
   keine. Seit 1.2.95 (Apple Build 122.1) misst die App die Leitung nicht mehr selbst (bis 1.2.94: 75 % der mit `GET /Playback/BitrateTest` gemessenen
   Bandbreite); eine Stufe über der Grenze des Servers gilt als *Automatisch* (`effectiveQuality`).
3. Sonst keine Grenze, als **Zahl**: mindestens 400 Mbit/s, bei schnelleren Dateien das Doppelte ihrer Datenrate, höchstens 1,07 Gbit/s. Ohne Zahl nähme Jellyfin
   die Grenze seines Standardprofils (8 Mbit/s, `DeviceProfile.MaxStreamingBitrate`). Die Zahl steht im Rumpf von `PlaybackInfo` und im Geräteprofil.

Die App hält sich auch dann an die Grenze des Servers, wenn er sie nicht durchsetzt: Hinter einem Reverse Proxy sieht Jellyfin dessen Adresse im eigenen Netz und hält
jede Verbindung für lokal. Ist *Transcoding erlauben* aus, setzt die App keine eigene Grenze; die des Servers gilt trotzdem.

**Muss der Server umwandeln (Windows seit 1.2.111, wie Apple und Android; `src/shared/transcode-rules.js`):** Kodierte er das Bild wegen der Datenrate neu, fragt
die App nach einer Auflösung, die zu dieser Datenrate passt (`fittingLimits`: unter 4,5 Mbit/s 720p, unter 10 Mbit/s 1080p mit höchstens 30 Bildern je
Sekunde, unter 20 Mbit/s 1440p; als Pflichtbedingung im Geräteprofil). 4K mit 60 Bildern bei 8 Mbit/s schafft kaum ein Server in Echtzeit. Liegt nur die Datei als
Ganzes über der Grenze (schwerer Ton) und passt das Bild unter das Ziel, kopiert der Server es (`copiesVideo`): dann wird nichts Kleineres angefragt, 4K und HDR
bleiben.

**Sprengt nur der Ton die Grenze (Windows seit 1.2.116, Android seit 1.2.118, `fittingAudio`):** Jellyfin teilt die Grenze auf, zuerst der Ton (Mehrkanal nach AAC 640 kbit/s), das Bild bekommt
den Rest. Liegt die Bildspur nur wenig über diesem Rest, kodierte der Server sie neu, und 4K und Dolby Vision gingen für ein paar hundert kbit/s Ton verloren (Bild 10 500,
Grenze 11 000: Ziel des Bildes 10 360). Bleibt neben der unveränderten Bildspur Platz für guten Ton (7.1 mindestens 512 kbit/s, 5.1 384, Stereo-Ausgabe oder höchstens
zwei Kanäle 192), fragt die App mit einer Grenze für den Ton statt für das Bild (Bedingung `VideoAudio`/`AudioBitrate`, in Stufen von 64 kbit/s; im Beispiel 448,
Ziel des Bildes 10 552). Reicht der Platz nicht für alle Kanäle, fragt sie weniger an (`MaxAudioChannels`): aus 7.1 wird 5.1 (seit 1.2.120), darunter Stereo (seit 1.2.117).
Das Bild geht vor, auch bei fest gewählten Kanälen (5.1/7.1); der Player nennt den Ton, der ankommt. Bild und Ton zusammen bleiben immer in der Grenze des Servers. Reicht der Platz auch dafür
nicht, ist die Datenrate des Bildes unbekannt, spricht etwas gegen das Bild selbst (auch ein Bilduntertitel, den der Server einbrennt) oder kommt das Bild danach
trotzdem nicht als Kopie, gilt die passende Auflösung wie zuvor. Kopiert der Server das Bild, zeigen Detailseite und Player *Direct Stream* mit 4K und HDR; bis 1.2.115
stand dort *Transcoding* (Jellyfin nennt auch das so, `shownMethod`).

Gemessen am 23.12.2026 an einem echten Jellyfin 12.4 (lokal, ohne Grafikkarte, selbst erzeugte 4K-Dateien ohne HDR mit 10,56 Mbit/s Bild und TrueHD 5.1, E-AC3 5.1 oder PCM 7.1):
bei Grenzen von 11,0 und 10,9 Mbit/s kopierte ffmpeg das Bild (HEVC 3840 × 1608, Ton AAC 5.1 mit 384 kbit/s bzw. Stereo), das erste Stück kam nach 0,3 bis 0,6 s. Ohne die Regel
kodierte derselbe Server H.264 mit 1920 × 804, das erste Stück kam nach 1,0 bis 1,3 s. Bei 10,7 Mbit/s reicht der Platz nicht, es gilt die passende Auflösung. FLAC steht
zwar in der Liste der Tonformate, der Server übernimmt es in den TS-Stücken aber nicht und macht AAC daraus (auch mit begrenztem Ton gemessen).

**Eine Anfrage statt zwei (seit 1.2.120, Windows und Android; Apple 147.31):** Bis 1.2.119 fragte die App erst ohne Grenzen und nach der Antwort noch einmal. Meist steht vorher
fest, was herauskommt: Liegt die Datei über der Obergrenze, rechnet `foreseen` aus ihren Angaben (Datenrate der Datei, des Bildes und der gewählten Tonspur) und schickt die
Grenze gleich mit: für den Ton, wenn das Bild nur so bleibt, für die Auflösung nur, wenn die Bildspur allein schon über der Obergrenze liegt. Keine Grenze, wenn das Bild
neben den Ton passt, den der Server von sich aus wählt, oder eine Angabe fehlt. Die Antwort entscheidet weiter: `followUps` nennt, was danach noch offen ist (niedrigere Grenze
am Server, Untertitel im Bild, Decoder), und fragt zuletzt ohne Grenzen, wenn der Ton umsonst begrenzt war. Gespart wird eine Netzlaufzeit und rund 15 ms am Server, beim Start
und auf der Detailseite. Am echten Jellyfin 12.4 verglichen (17 Fälle, 3 bis 20 Mbit/s): jedes Mal derselbe Strom wie auf dem alten Weg, in 12 Fällen mit einer Anfrage
weniger; zwei bleiben, wenn neben dem Bild weniger als 192 kbit/s übrig sind.

**Bedingungen der Decoder (Android, seit 1.2.118):** Das Geräteprofil nennt, was die Decoder des Geräts können (Größe, 10 Bit, Dolby Vision ohne Basis). Hält das Bild
etwas davon nicht ein und liegt die Datei zugleich über der Datenrate, nennt Jellyfin nur die Datenrate als Grund; die Bedingung steht dann allein in der Adresse
(`hevc-videobitdepth=8`, `MaxWidth=1920`, `hevc-rangetype=…`), und er kodiert trotzdem neu. Bis 1.2.117 hielt die App das für eine Kopie: sie zeigte *Direct Stream* mit 4K und
fragte keine kleinere Auflösung an, der Server kodierte 4K. Jetzt liest sie die Bedingungen aus der Adresse mit (`Conversion.breaksCondition`). mpv unter Windows braucht
keine, dort steht nichts davon im Profil.

**Stücklänge des Stroms (`pieceLength`, seit 1.2.121 auch bei kopiertem Bild):** Der Server liefert den umgewandelten Film in Stücken; die App hängt ihre Länge als
`SegmentLength` an die Adresse, wenn die des Servers nicht passt (3 s beim Neukodieren, 6 s bei kopiertem Bild).

- *Neu kodiert:* die Länge des Servers. Bliebe am Ende der Laufzeit ein Rest, der kürzer ist als ein Bild, erzeugt ffmpeg das letzte Stück nie; dann 4, 5 oder 2 s.
- *Bild kopiert, MKV:* 3 s. Der Server liest die Schlüsselbilder vorab aus der Datei, seine Liste stimmt mit den Stücken überein. Gemessen an einem lokalen Jellyfin 12.4
  (1080p mit 10 Mbit/s, Leitungen mit 20 und 40 Mbit/s, 30 ms, je vier Stellen; Mittelwerte): mit mpv ein genauer Start 5,3 → 3,3 s und ein Sprung 3,3 → 2,4 s bei einem
  Schlüsselbild je Sekunde, 4,7 → 4,1 s und 3,1 → 2,7 s bei Schnitten wie im Spielfilm, kein Unterschied bei Schlüsselbildern alle 10 s. Mit Media3 (ohne Decoder gemessen)
  ein Start mitten im Film 4,5 → 2,5 s bzw. 2,8 → 2,4 s. Langsamer wurde nichts.
- *Bild kopiert, MP4 und andere Behälter:* mindestens 12 s, und am Ende bleibt ein Rest von mindestens 10,5 s (bis 24 s wird gesucht). Hier kennt der Server die
  Schlüsselbilder nicht: Er nennt gleich lange Stücke und schneidet am nächsten Schlüsselbild danach. Liegen sie weiter auseinander als ein Stück lang ist (x264 und x265
  erlauben 250 Bilder, 10,4 s), laufen Liste und Inhalt auseinander. Mit den 6 s des Servers landete ein Sprung auf 5:00 bei 8:40, und weil es die letzten Stücke der Liste
  nicht gab, wiederholte mpv nach dem Ende den Schluss des Films (Schnitte wie im Spielfilm: rund 4 s, Schlüsselbilder alle 10,4 s: ab 8:40 noch einmal). Jetzt endet er
  sauber. Von mehreren passenden Längen nimmt die App die, bei der die Startstelle nah am Anfang eines Stücks liegt.

**Genaue Stelle trotz ungefährer Liste (`loosePieces`, seit 1.2.124):** Bei einem kopierten Bild aus MP4 beginnt ein Stück bis zu einen Abstand der Schlüsselbilder vor oder
hinter der Stelle, die die Liste nennt. Sprünge landeten deshalb bis zu 12 s, das Fortsetzen bis zu 20 s neben dem Ziel, und unter Android lag die Anzeige bis zu 10 s neben
dem Bild. Jetzt stimmen Ziel, Anzeige und Bild überein, das Bild bleibt dabei kopiert (4K, Dolby Vision). MKV, neu kodierte Filme und Direct Play sind unberührt.

- *Windows* (`mpv.js`, `seek`): mpv nennt die Zeiten des Stroms, liest das erste Bild des geladenen Stücks also richtig. Beginnt es hinter der Stelle, springt die App noch
  einmal und lässt mpv ein Stück früher laden (`hr-seek-demuxer-offset`), höchstens zweimal und bevor ein Bild steht.
- *Android* (`FilmTimeHls.java`): Media3 setzt nach einem Sprung das erste Bild auf die Zeit aus der Liste. Die eigene Quelle nimmt die Zeit, die im Strom steht. Er nennt auch
  ihren Vorlauf selbst (ffmpeg stellt die Uhr PCR um die Hälfte davon vor die Dekodierzeit). Beginnt das Stück hinter der Stelle, kommt das vorige davor. Aufnahmen mit
  eigener Uhr (TS, M2TS, VOB) bleiben bei der Liste.
- *Gemessen* an einem lokalen Jellyfin 12.4 mit zwei Filmen (Schlüsselbilder alle 10,4 s und unregelmäßig wie bei Schnitten), Bild gegen Anzeige: Windows höchstens 0,5 s vom
  Ziel, Android auf das Bild genau (mit Media3 ohne Decoder), das Ende eingeschlossen.
- *Preis:* Bis zur Stelle ist mehr zu laden. Bei Schlüsselbildern alle 10,4 s und nur doppelt so schneller Leitung (20 Mbit/s für 10) dauert ein Sprung in ein spätes Stück
  rund 13 statt 5 s, das Fortsetzen unter Windows 17 statt 6 s, unter Android 14 statt 8 s. Andere Sprünge sind gleich schnell oder schneller.
- *Schneller geht es nur am Server:* in `encoding.xml` bei `AllowOnDemandMetadataBasedKeyframeExtractionForExtensions` zusätzlich `mp4` und einmal die geplante Aufgabe
  *Keyframe Extractor* (Angabe des Apple-Projekts, hier nicht geprüft).
- *Tests:* `transcode-rules.test.js` und `PlaybackRulesTest.kt` (Regel), `mpv-real.test.js` mit dem echten mpv, `FilmTimeHlsTest.kt` mit dem echten Media3-Player und einem
  kleinen Film (`android/app/src/test/resources/filmzeit`).

Die Vorschau der Detailseite plant auf demselben Weg.

**Heimnetz oder Internet** (`isHome`, `JellyfinClient.getStreamingLimits`):

1. Sagt der Server „nicht im Heimnetz“ (`GET /System/Endpoint`, `IsInNetwork: false`), ist die Verbindung extern, auch unter einer privaten Adresse. `IsLocal` zählt nicht mehr.
2. Private Adresse (10.x, 192.168.x, 172.16–31.x, `.local`, `.lan`, Rechnername …): Heimnetz, außer über Mobilfunk (Android: Verbindungsart der WebView). Antwortet der
   Server nicht auf die Frage, bleibt es beim Heimnetz (er setzt seine Grenze für Verbindungen, die er als entfernt sieht, selbst durch).
   **Seit 1.2.31 zählt auch das DNS** (`Bitrate.hostResolvesLocal`, Windows: `dns.lookup` im Hauptprozess, Android: `JellycloudPlayerPlugin.resolveHost`,
   Frist 2 s): Ein Name, der nicht schon dem Namen nach lokal ist, gilt als private Adresse, wenn er auf eine private Adresse auflöst. Das sind eigene
   Endungen fürs Heimnetz (`.int`, `.home`, `.fritz.box`) und eigene Domains, die der Router oder ein DNS im Heimnetz auf den Server zeigen lässt
   (Split-DNS). Unterwegs löst derselbe Name öffentlich oder gar nicht auf. Vorher galt so ein Name als öffentlich; nannte der Server keine eigene
   Heimadresse, war die App auch zu Hause „im Internet“ mit der Grenze des Servers. Szenario `home-dns.js` (mit `localtest.me`, ohne DNS übersprungen).
3. Öffentliche Adresse: Heimnetz nur, wenn unter der Heimadresse, die der Server nennt (`/System/Info/Public`, `LocalAddress`), derselbe Server antwortet
   (gleiche Id, Frist 3 s, ohne Token). Die Einstufung des Servers allein reicht hier nicht (Reverse Proxy).

Das Ergebnis gilt zehn Minuten oder bis sich das Netz des Geräts ändert (Windows: Adapter und Adressen; Android: Art der Verbindung), auch für den Start der
Wiedergabe (seit 1.2.111, wie Apple und Android; vorher fragte jeder Start neu und wartete auf die Antworten). Mit *Prüfen* wird neu gefragt, ebenso, solange das
Ergebnis nicht feststeht (eine Antwort blieb aus); die Probe der Heimadresse bleibt je Netz gemerkt. Eine am Server geänderte Grenze kennt die App damit
spätestens nach zehn Minuten oder mit *Prüfen*. Scheitert das Lesen der Grenze, gilt die zuletzt gelesene weiter („nicht lesbar“ heißt nicht
„keine Grenze“). Über welche Schnittstelle eine Verbindung läuft (die Apple-App erkennt so ein VPN), lässt sich unter Windows nicht ohne Weiteres bestimmen:
**ein VPN ins Heimnetz zählt hier als Heimnetz**, wie bis 1.2.19.

**Sichtbar** nur auf Abruf, beim Abspielen blendet die App nichts ein: *Einstellungen > Netzwerk > Grenze des Servers* (mit *Prüfen*; „Heimnetz: keine Begrenzung“, die Grenze
mit Konto und Server, „zuletzt bekannte Grenze“), die Technik-Info (Zeile *Grenze des Servers*) und das Qualitätsmenü (endet an der Grenze; eine höhere Einstellung gilt
für die Wiedergabe als die Grenze selbst).

**Token nicht in der Adresse (Plan Q5):** Jellyfin hängt das Anmeldetoken als `ApiKey` an die Adresse des HLS-Stroms und der Untertitel (`StreamInfo.ToUrl` im Quelltext).
Die App nimmt es dort heraus (`withoutAccessToken`); mpv und Media3 senden es im Kopf `Authorization`, den Jellyfin für jede Anfrage annimmt. So steht es in keiner
Adresse, die ein Player öffnet, anzeigt oder protokolliert.

**Fristen auf Android:** Die native HTTP-Schicht der Hülle kennt das Abbruchsignal nicht. Bis 1.2.19 wartete eine Anfrage dort darum bis zu ihrer eigenen Frist
(10 s Aufbau, 20 s Antwort); jetzt endet das Warten nach der Frist der Anfrage (`fetchText` in `src/shared/http.js`), wie unter Windows.

**Geprüft:** Unit-Tests `bitrate.test.js` (die Fälle aus `BitrateRulesTests` der Apple-App, ohne die zum verlustfreien Ton, den es hier nicht
gibt), `transcode-rules.test.js` (dieselben Fälle wie `PlaybackRulesTest.kt`) und `limits.test.js` gegen den Testserver; Szenarien `limits.js`,
`playback-remote.js`, `transcode-audio.js`, `android-host.js`. **Nicht geprüft:** ein echter Jellyfin mit Grenze,
ein echter Reverse Proxy, ein echtes VPN, echtes Mobilfunknetz, Android am Gerät.

**Geräteprofil auf Android (seit 1.2.26):** Bis 1.2.25 erlaubte das Profil beim Umwandeln nur H.264 und AAC. Schon AC3-Ton (den viele Handys
nicht decodieren) ließ den Server darum eine HEVC-Datei komplett nach H.264 umrechnen, auch im Heimnetz. Jetzt fragt die App das Gerät, was es abspielt
(`DeviceCodecs.java`: Decoder des Systems, Ton-Durchleitung an die Ausgabe), und `src/shared/android-profile.js` baut daraus das Profil: Direct Play für
alles mit Decoder, beim Umwandeln HEVC zuerst und HEVC-Bild bzw. AC3/E-AC3-Ton unverändert; Grenzen nur für Bildgröße, 10 Bit und Dolby Vision Profil 5.
Geprüft: `android-profile.test.js`, Szenario `android-host.js`. **Nicht geprüft:** ein echter Jellyfin (wie er das Profil auslegt) und ein Android-Gerät.

## Wiedergabe im selben Fenster

Beim Abspielen öffnet sich **kein zusätzliches Fenster**. mpv füllt die Fläche des Hauptfensters, die Steuerung liegt als randloses,
durchsichtiges Fenster darüber (keine zweite Taskleisten-Schaltfläche). Weil die Windows-Fensterknöpfe dann unter dem Video liegen,
bringt die Steuerung eigene Knöpfe mit, das Fenster lässt sich am Titelbereich ziehen, ein Doppelklick maximiert es. Wie an der Titelleiste von Windows
nimmt ein Klick dort dem Gewählten nicht den Fokus. Beides gilt auch auf dem Bildschirm *Nächste Folge* (seit 1.2.143), nur im Vollbild gibt es die Knöpfe nicht.
Technischer Hintergrund: Chromium legt über jedes Electron-Fenster ein Hilfs-Kindfenster; `src/main/zorder.js` hält das mpv-Fenster deshalb
per Win32 ganz oben, sonst bliebe das Video schwarz. Weil das Video damit in einem anderen Fenster liegt als die Steuerung, kann kein Weichzeichner es erreichen:
Menüs, Technik-Info, Fehlerbild und Meldungen sind deshalb ganz dicht, Knöpfe dichter als das Glas der Oberfläche, Zeiten und zweite Kopfzeile haben einen Schatten,
und die Abdunkelung oben und unten reicht über Kopf und Leiste hinaus (seit 1.2.128, Knöpfe und Menüs in den Farben des Android-Players; vorher war vor hellen Szenen kaum etwas zu lesen;
`player-controls.js` rechnet den Kontrast jeder Fläche vor einem weißen Bild nach). Der kleine PowerShell-Helfer dafür und die Abfrage der Tonausgabe starten seit 1.2.96 in
einem eigenen Faden (`src/main/powershell.js`): Node erzeugt Prozesse synchron, und der erste Start von `powershell.exe` hielt den Hauptprozess
0,4 bis 0,7 s auf (1,2 s nach dem App-Start und mitten im Start der ersten Wiedergabe, die dadurch rund 0,3 s später begann). Alternativ gibt es in den Einstellungen den Modus „mpv-Fenster“ (mpvs eigene Oberfläche).

**Dünner Streifen unten im Vollbild** (1.1.2): Das Steuerungs-Fenster ist ein eigenes, durchsichtiges Fenster und meist das Vordergrundfenster. Windows blendet die Taskleiste (auch mit *automatisch ausblenden*) nur ganz aus, wenn das Vordergrundfenster
den **ganzen Bildschirm** bedeckt; sonst bleibt ein 1 bis 2 Bildpunkte hoher, neutral grauer Streifen (rund RGB 30) am unteren Rand stehen. Im Video fällt er erst auf, wenn die Leiste nach ~3 s ausblendet (ihr dunkler Verlauf deckte ihn vorher zu).
Electron rechnet Fenstergrößen in Einheiten (DIP) und rundet auf ganze Werte; bei gebrochener Skalierung (125 %, 150 %, 175 % …) kann das Overlay dadurch einen Bildpunkt kürzer sein als der Bildschirm. Darum ragt das Overlay **im Vollbild ringsum 2 Einheiten über den Bildschirm**
(`coverBounds` in `src/main/fullscreen-bounds.js`, benutzt in `sync()` von `player.js`; es ist durchsichtig, man sieht nichts davon); im Fenster bleibt es genau auf der Fläche des Hosts. Auf dem Entwicklungsrechner (2560×1440 bei 125 %, rundet exakt) ließ sich der Streifen selbst nicht nachstellen:
`tools/shots/player-fullscreen.js` misst nativ (GetWindowRect von Host, Overlay und Bildschirm in Bildpunkten) die Reserve und `test/fullscreen-bounds.test.js` rechnet die Rundung für zehn Skalierungen und Bildschirmgrößen nach (ohne Rand bleibt in einigen Fällen eine Zeile frei, mit Rand nie).

**Kein Blick auf die Oberfläche beim Start**: Das mpv-Fenster zeigt erst nach seinem ersten gezeichneten Bild etwas an (mit echter Grafikkarte dauert das spürbar), bis dahin scheint die Seite durch.
Dabei fiel auf, dass die Seite sich beim Klick selbst veränderte: Lief ein Trailer, baute `trailer.js` ihn bei der Klasse `playing` sofort ab, und Hintergrundbild sowie der Normalzustand der Seite (Poster und Titel nach
dem „Absinken“) kamen etwa 50 ms nach dem Klick zum Vorschein, der Vorhang war erst nach rund 170 ms zu. Jetzt ist der Ton sofort aus, das Bild bleibt stehen und der Abbau folgt erst 320 ms später (`PLAY_HANDOVER_MS`), hinter dem
geschlossenen Vorhang; `tools/shots/play-handover.js` misst das Bild für Bild auf Detailseite und Banner. Der Vorhang selbst: In der Seite liegt ein schwarzer Vorhang (`#play-curtain`, `app.css`): Er blendet beim Klick auf *Abspielen* in 90 ms ein (Klasse `is-starting`, gesetzt in `playItem`), bleibt während der Wiedergabe (Klasse `playing`)
und blendet nach dem Schließen in 180 ms wieder aus. Er liegt unter dem mpv-Fenster und stört das Video nicht; bei einem Fehler beim Start verschwindet er mit der Fehlermeldung. `tools/shots/play-curtain.js` misst es mit dem echten mpv
(Seitenaufnahme alle ~30 ms und Windows-Fensterliste für das mpv-Fenster; vorher blieb die Seite nie dunkel, jetzt ist sie nach höchstens 170 ms schwarz, vor dem mpv-Fenster).

## Pausenbildschirm

Dauert eine Pause ein paar Sekunden ohne Bedienung (Standard 6 s, *Einstellungen > Wiedergabe > Pausenbildschirm*: an/aus und 3, 6, 10 oder 20 s), blendet der Player einen Pausenbildschirm ein, ähnlich wie bei Netflix, nur ruhiger:
ein dunkler Verlauf von links (der Text liegt immer auf Dunkel, egal wie hell das angehaltene Bild ist), rechts bleibt das Bild stehen. Darauf stehen, gestaffelt eingeblendet:

- die Beschriftung **Pausiert**, das **Logo** (bei Folgen das der Serie; fehlt es oder lässt es sich nicht laden, der Titel als große Schrift),
- bei Folgen **Staffel · Folge** und der Folgentitel,
- Angaben: Jahr, Altersfreigabe, Bewertung, Laufzeit und die Technik-Marken (4K, Dolby Vision, Atmos …),
- die **Beschreibung** (bis zu fünf Zeilen; ohne Beschreibung der Werbespruch), die Genres; hat nicht alles Platz, wird der Bildschirm stufenweise enger (drei Zeilen, dann zwei und ein
  kleinerer Titel, zuletzt ohne Beschreibung), statt eine Zeile anzuschneiden,
- das aktuelle Kapitel, ein Fortschrittsbalken mit „0:04 von 1:30:00“ und rechts **„Endet um 23:03“ · „noch 1 Std. 30 Min.“** (Rest geteilt durch die Geschwindigkeit; die Uhrzeit läuft während der Pause mit),
- der Knopf **Weiter** und der Hinweis auf die Leertaste.

Jede Regung (Maus bewegen, Taste, Mausrad) blendet ihn aus und holt Leiste und Kopf zurück; nach derselben Wartezeit ohne Regung kommt er wieder. Eine Mausmeldung ohne Bewegung zählt nicht. Er erscheint nicht, solange ein Menü
(Ton und Untertitel, Kapitel …) oder die Technik-Info offen ist, beim Puffern, Laden und Schließen. Der **Spoilerschutz** gilt auch hier: die Beschreibung einer ungesehenen Folge bleibt weg.

Technik: Der Hauptprozess schickt mit dem Eintrag ein kleines Objekt `pauseInfo` (`src/main/pause-info.js`, Beschreibung als reiner Text, höchstens 1200 Zeichen). Das Overlay (`src/player/player.js`, `pause.js`) prüft alle 400 ms den Zustand
(pausiert, nichts offen, lange genug ohne Regung), statt auf einzelne Ereignisse zu hören: so greifen alle Sonderfälle ohne eigene Regeln. Nur Verläufe, kein `backdrop-filter` (er könnte das Video dahinter nicht verwischen).
Geprüft: `test/pause.test.js` (Angaben, Spoilerschutz, Fehlendes, Dauer, Ende, Kapitel) und `tools/shots/pause-screen.js` (Wartezeit, Inhalt, Uhrzeit, Regungen, Menüs, drei Fenstergrößen, Folge, Rückfall ohne Logo, abgeschaltet).

## Überspringen, nächste Folge, Tags und Bildformat (wie die Apple-App)

**Seit 1.2.21 (Plan P22, Entscheidung E10 „Wie Apple, überall“; nach `PlayerModel+Monitoring`, `PlayerModel+Controls`, `MediaTags.swift` und den
Einstellungen *Überspringen* und *Standardbild* der Apple-App), unter Windows und Android gleich.** Die Regeln stehen ohne Oberfläche in
`src/shared/player-rules.js` (Windows nutzt sie direkt, Android bildet sie in `SkipRules.java` nach; die Werte kommen von dort über die Hülle).

- **Über dem Bild nur „Intro überspringen“.** Bei *Automatisch* füllt sich der Knopf über die Wartezeit (Spielzeit: Pause hält an), dann springt der
  Player; einmal je Abschnitt (wer zurückspult, bekommt nur den Knopf). **Rückblick und Vorschau** nur *Automatisch* oder *Aus*, übersprungen mit der kurzen
  Meldung „Rückblick übersprungen“ (3 s). *Automatisch springen*: sofort oder nach 3/5/8/10 s (Standard 5), ausgegraut mit Grund, solange nichts auf
  *Automatisch* steht. Der frühere Countdown (0/3/6/10/15 s) wird beim Laden zur nächsten Wartezeit, der Rückblick folgt dabei „Intro automatisch“.
- **Nächste Folge:** reicht der Abspann bis ans Ende (höchstens 5 s davor) und gibt es eine nächste Folge, beginnt der Bildschirm *Nächste Folge* schon im
  Abspann (*Knopf zeigen* 10 s, *Automatisch* so lange wie die Wartezeit, mindestens 5 s, nie länger als der Abspann): links läuft das Bild klein weiter,
  rechts Folge, Titel, Beschreibung, *Abspielen* (füllt sich) und *Ausblenden*. Wer anhält oder ausblendet, sieht ihn erst am Ende wieder; zurückspulen
  nimmt ihn zurück. Sonst am Ende der Folge 5 s mit dem Bild der nächsten Folge und *Schließen*. Spoilerschutz: ohne Bild und Beschreibung. Ohne nächste
  Folge oder ohne *Nächste Folge automatisch* schließt der Player am Ende. Die Karte *Als Nächstes* und die anderen Überspringen-Knöpfe gibt es nicht mehr.
- **Pause hält die nächste Folge auf** (seit 1.2.130, Apple 150.27): wer am Ende im Countdown anhält (Leertaste, Medientaste, Fernbedienung, Kopfhörer,
  Mediensteuerung des Systems, ein anderes Gerät), dem bleibt der Bildschirm stehen, nur Frist und Füllung verschwinden. *Weiter* beginnt die nächste Folge
  dann sofort; *Abspielen* und *Schließen* wirken wie sonst. Ein Sprung mehr als 1 s vor das Ende nimmt Countdown und Halt zurück, ebenso ein anderer Titel
  oder derselbe neu geladen. Ist der Player weggelegt (Android: App im Hintergrund, Windows: minimiert mit *Beim Minimieren pausieren*) oder hat unter Android ein
  Anruf den Ton, wartet der Countdown und zählt danach von vorn; wer ihn selbst angehalten hat, findet ihn so wieder. Bis 1.2.129 begann die nächste Folge trotz
  Pause, unter Android auch mitten im Anruf. Unter Windows wartet er beim Minimieren seit 1.2.143 auch im Abspann (vorher war die Seite danach weg und kam erst
  am Ende wieder). Aus dem Vollbild minimiert (Win+D), läuft der Film danach von selbst weiter; bis 1.2.142 blieb er stehen.
- **Der Bildschirm steht bis zum ersten Bild** (Windows und Android seit 1.2.140, Apple 151.120): ist der Countdown abgelaufen oder *Abspielen* gedrückt, bleibt
  er stehen, bis die neue Folge ihr erstes Bild zeigt, nie nach einer geschätzten Zeit. Er nennt die Folge, die lädt, und zeigt links ihr Bild; der Knopf wird zu
  *Lädt* und lässt sich nicht noch einmal drücken, *Schließen* (Escape, Zurück) schließt den Player. Scheitert das Laden, steht der Fehler da (Android: der Player
  schließt mit der Meldung). Ein Druck gilt dem Wort, auf dem er begann: wird aus *Ausblenden* gerade *Schließen*, schließt er nichts. Bis 1.2.139 ging der
  Bildschirm mit dem Ende des Countdowns, und dazwischen stand das letzte Bild der alten Folge oder Schwarz mit Ladekreis.
- **Fensterknöpfe auf der Seite** (Windows, seit 1.2.143): Minimieren, Maximieren und Schließen stehen auch auf *Nächste Folge* oben rechts, im Abspann, am Ende
  und beim Laden; vorher verdeckte die Seite sie. Vom Kopf des Players blendet dort sonst nichts mit ein (*Zurück* und Titel liegen darunter und nehmen
  weder Klicks noch Fokus an). Eine kurze Meldung steht in der Mitte derselben Zeile. Android spielt immer im Vollbild und hat keine Fensterknöpfe.
- **Tags** neben dem Titel in der Reihenfolge der Apple-App (`src/shared/media-tags.js player`): wie der Server liefert, die Auflösung, die wirklich ankommt,
  HDR nur bei HDR-Ausgabe, das Tonformat mit den Kanälen nach dem Umwandeln, der Bildcodec; was nicht passt, fällt hinten weg.
- **Bildformat** (*Qualität & Bildformat* im Player, *Standardbild* in den Einstellungen): Automatisch, Einpassen, Füllen, Dehnen. *Automatisch* füllt bei
  fast gleichem Seitenverhältnis von Bild und Fläche (bis 12 % Unterschied, eigene Wahl: die Apple-App nennt ihren Wert nicht), sonst passt es ein.
- Technik Windows (`src/main/player.js`): `createSkipEngine` bei jeder Zeitmeldung, das kleine Bild über die Ränder von mpv (`video-margin-ratio-*`,
  `miniPicture`) mit einem Loch im Overlay; Countdown nach der Wanduhr, nie als CSS-Ablauf (zählt auch bei *Bewegung reduzieren*); danach wartet der
  Bildschirm auf `playback-restart` von mpv (`_awaited`). Android siehe `mobile/README.md`.
- Geprüft: `test/player-rules.test.js`, `test/player-upnext.test.js` (Pause und „Weiter“ am Ende, Warten auf das erste Bild), `test/player-tags.test.js` (Fälle aus `MediaTagTests`),
  JUnit `SkipRulesTest` (dieselben Fälle für Android) und `FilmTimeHlsTest` (Pause und „Weiter“ am Ende und Warten auf das erste Bild im Player von Android), Szenarien
  `player-countdown.js`, `player.js`, `transcode-audio.js`, `limits.js`, `android-host.js` (Spoilerschutz der nächsten Folge nur dort); 15 + 5 + 9 + 23
  Gegenproben. Das Zurückspulen aus dem Abspann prüfen nur die Unit-Tests. Nicht auf einem Android-Gerät geprüft.

## Folgen und Staffeln im Player

Bei Serien gibt es in der Steuerleiste einen Knopf **Folgen** (Symbol mit gestapelten Ebenen, Taste **E**). Er öffnet eine Glasliste wie die anderen Fenster: oben die **Staffel-Reiter** (bei mehr als einer Staffel; „Specials“ zuletzt), darunter die Folgen
mit Nummer, Vorschaubild, Titel und Laufzeit. Die **laufende Folge** ist in Akzentfarbe hervorgehoben („Läuft“), gesehene tragen einen Haken, angefangene einen Fortschrittsbalken. Die Liste beginnt bei der Staffel der laufenden Folge und scrollt zu ihr
(auch ihr Reiter steht dann im Bild; mit mehr Staffeln, als in das Fenster passen, haben die Reiter Pfeile, seit 1.2.110);
das Mausrad über der Liste scrollt sie (es ändert nicht die Lautstärke). Ein Klick auf eine andere Folge wechselt **im laufenden Player** (ab der gemerkten Position, mit den üblichen Berichten an den Server: alte Folge gestoppt, neue gestartet); ein Klick auf die laufende schließt nur die Liste.
Escape schließt sie. Der **Spoilerschutz** gilt auch hier: Vorschaubilder ungesehener Folgen sind verwischt (die laufende nicht). Bei Filmen und Serien mit nur einer Folge fehlt der Knopf.

Technik: `src/main/episode-list.js` (`buildEpisodeList`) macht aus den Folgen des Servers eine kleine Liste (`id, season, seasonName, index, name, runSec, posSec, played, tag, spoiler`, höchstens 600) und `nextEpisode` die Folge danach; beides holt `_loadEpisodes` in `player.js` bei jedem Start **frisch** vom Server (damit Haken
und Fortschritt stimmen) und schickt es als `episodes` an die Steuerung. Der Befehl `play-episode` wird nur für Folgen angenommen, die in genau dieser Liste standen, und nicht während eines Wechsels. Geprüft: `tools/shots/player-episodes.js` (Film ohne Knopf, Liste, Reiter samt Pfeilen bei vielen Staffeln, laufende Folge, Wechsel mit Server-Log,
Taste E und Escape, Mausrad, Spoilerschutz, schmales Fenster 760 px) und `test/episode-list.test.js`.

## Sprache und Untertitel in der nächsten Folge

**Seit 1.2.129 (Wunsch des Nutzers, wie die Apple-App seit Build 149), unter Windows und Android gleich.** Was du an Ton und Untertiteln wählst, gilt auch in der nächsten Folge, im nächsten Teil eines Films und in einer anderen
Fassung desselben Titels. Es gibt dafür keine Einstellung, keinen Hinweis und kein eigenes Bedienelement. Die Regeln stehen ohne Oberfläche in `src/shared/track-wish.js` und, mit denselben Testfällen, in `core/TrackWish.kt`.

- **Reihenfolge:** was in diesem Titel gewählt ist (Detailseite oder Player), sonst was im Titel davor lief, sonst die Einstellungen.
- **Gesucht wird nach Sprache und Art** (erzwungen, Kommentar, Audiodeskription), nie nach der Nummer: dieselbe Spur hat in jeder Datei eine andere. Eine Spur ohne Sprachangabe erkennt die App am Namen. Passen mehrere, zählt der
  erste Unterschied: für Hörgeschädigte oder nicht, Name, Kanäle, Format, Stelle, zuletzt die Vorgabe der Datei.
- **Fehlt die Sprache in einer Folge,** gelten dort die Einstellungen, danach wieder die Wahl. **„Aus“ bei den Untertiteln** ist auch eine Wahl. Fehlen die vollen Untertitel, kommen wenigstens die erzwungenen derselben Sprache; fehlen
  erzwungene, kommen keine.
- **Was niemand gewählt hat,** setzt sich nie gegen eine feste Einstellung durch: eine Sprache, *Immer* und *Intelligent* entscheiden in jeder Folge neu. Bei *Vorgabe des Servers* geht auch weiter, was nur so lief (beim Fortsetzen nennt der
  Server, was er sich gemerkt hat), aber nur, wenn der Titel davor auch das geboten hätte, was jetzt an der Reihe wäre. Untertitel, die niemand gewählt hat, gehören zu ihrem Ton: fehlt er in einer Folge, warten sie mit ihm.
- **Stereo-Ausgabe:** die Stereospur derselben Sprache, außer jemand hat ihr die Mehrkanalspur ausdrücklich vorgezogen (siehe *Ton-Ausgabe und Kanalerkennung*).
- **Reichweite:** dieselbe Serie (von selbst, mit dem Knopf, über die Folgenliste), die Teile eines Films und die Fassungen eines Titels. Mit dem Schließen des Players ist es vorbei. Startet man von der Filmseite einen späteren Teil, der
  schon einmal lief, zählt nur, was auf der Seite gewählt ist.
- **Fassung:** läuft eine Folge in einer von mehreren Fassungen („4K“), nimmt die nächste die mit demselben Namen, sonst die erste. Hat eine Folge dazwischen nur eine, bleibt der Name gemerkt.
- **Schon beim Planen:** die Nummern stehen in der einen PlaybackInfo der neuen Folge, zusammen mit der Fassung, für die sie gelten (ein Server übergeht sie sonst). Nichts wird danach umgeschaltet. Unter Windows bleiben die Menüs bedienbar,
  solange die nächste Folge lädt (außer hinter dem Bildschirm *Nächste Folge*): was man dort wählt, gilt für sie.
- **Verlangt und gelaufen sind zweierlei:** ein neuer Plan für denselben Titel (andere Qualität, Rückfall auf Umwandlung) behält, was läuft, ohne dass es dadurch als gewählt gilt.
- **Jellyfin 12** führt jede Fassung als eigenen Eintrag mit eigener Stelle und eigenen Spuren: die App rechnet mit dem Eintrag der Fassung, die zuletzt lief. Ältere Server merken sich je Titel nur eine Nummer; startet man dort eine andere Fassung
  als gestern, lässt sich nicht erkennen, zu welcher sie gehört.

## Gemeinsamer Kern, Web-Fassung, kompakte Ansicht und Android-App

Das Windows-Programm bleibt die Hauptsache. **iOS wird nativ in Swift gebaut** (Entscheidung vom 8.11.2026, damit es sich wie eine echte iOS-App anfühlt) und nicht aus dieser Oberfläche; die Module in `src/shared` und die Szenarien dienen dort als Vorlage für Verhalten und Schnittstellen.
Was hier entstand, nützt dem Windows-Programm (schlankes `main.js`, Tests), trug bis 1.2.37 die **frühere Android-App** (`mobile/`) und trägt eine Handy-Fassung im Browser. Seit 1.2.38 ist die Android-App nativ
(`android/`, Kotlin und Jetpack Compose, siehe `android/README.md`); was dieser Abschnitt über Hülle, Handy und Fernseher sagt, gilt der früheren Fassung.

- `src/shared/jellyfin.js`, `seerr.js` (Clients, vorher in `src/main/`, dort bleibt eine Weiterleitung), `config-core.js` (Standardwerte und Ablage-Regeln ohne eigene Ein-/Ausgabe; `src/main/config.js` setzt Datei und Windows-DPAPI darauf)
  und `backend.js` (`createBackend`: Anmeldung, Quick Connect, Jellyfin-Aufrufe, Seerr, Bitratengrenze, Einstellungen, Zustand für die Oberfläche). `main.js` ruft nur noch dieses Modul auf (rund 150 Zeilen weniger, jede IPC-Antwort ist ein Einzeiler).
- `src/web/` (`index.html`, `jc-web.js`): dieselbe Oberfläche **ohne Electron**. `window.jc` läuft hier mit derselben Rückseite direkt in der Seite, Konfiguration in `localStorage` (Token nur kodiert), Bilder über die Adresse des Servers (Jellyfin liefert Bilder ohne Anmeldung; `window.jc.mapImage` macht aus
  `jellycloud://`-Adressen echte), die Hülle meldet sich über `window.JCHost` (Abruffunktion, Speicher, Player, Links). `node tools/build-web.js` baut daraus den Ordner `www/` (rund 570 KB, ohne Main-Prozess, Preload und Player).
- `mobile/` ist die **frühere Android-App** (1.1.5 bis 1.2.37): Capacitor 8 mit eigenem Media3-Player (`PlayerActivity`), Hülle `host-capacitor.js` (native HTTP-Schicht, Wiedergabe-Plan mit Geräteprofil, Rückfall auf Transcode, Meldungen an Jellyfin), APK rund 6 MB. Bauen, Aufbau und Grenzen: `mobile/README.md`. Nicht Teil des Windows-Programms; der Player-Teil lebt im Modul `android/player` weiter.
- **Kompakte Ansicht (Handy, seit 1.1.4):** `src/renderer/js/compact.js` setzt `<html data-compact="on">`, wenn die Plattform nicht `desktop` ist und das Fenster höchstens 820 px breit (oder liegend, niedrig und Touch) ist. Dann gilt der Abschnitt „Kompakte Ansicht“ am Ende von `app.css`:
  Tab-Leiste unten (`buildTabbar` in `app.js`: die fünf Reiter Start, Filme, Serien, Anfragen, Suche; die Einstellungen im Profilmenü) statt Navigationskapsel, oben nur Wolke und Werkzeuge, Banner und Reihen in Handygröße, Bibliothek und Suche in drei Spalten, Detailseite gestapelt (Poster, Titel, Knöpfe in voller Breite), Folgen mit schmalen Vorschaubildern,
  Einstellungen als Liste nach Themen (Konto; Wiedergabe; Darstellung; Anfragen & App; ein Tipp öffnet den Bereich, oben „‹ Einstellungen“ führt zurück, keine Chip-Zeile), Knöpfe mindestens 44 px, keine hängenden Hover-Hebungen, Abstände für Kerbe und Home-Balken (`env(safe-area-inset-*)`). Im Windows-Programm (`data-platform="desktop"`) tut das alles nichts, dort wird nicht einmal die Tab-Leiste gebaut.
  Außerhalb des Desktop-Programms entfallen in den Einstellungen die Bereiche Video (mpv-Bild), Audio (Ausgabe des Rechners) und Discord, in „Allgemein“ Engine, Autostart, Fensterwahl und Selbst-Aktualisierung, in „Info“ die Update-Verwaltung (auf iOS/Android auch die Tastenkürzel).
- **TV-Ansicht (Android TV, Google TV; seit 1.2.28):** Meldet das Gerät einen Fernseher (`JellycloudPlayerPlugin.device`: Betriebsart Fernsehen oder Leanback), setzt die Hülle vor dem Start
  `<html data-form="tv">`; `src/renderer/js/tv.js` macht die Oberfläche dann mit der Fernbedienung bedienbar wie Apple TV: Pfeiltasten bewegen den Fokus räumlich (seitwärts nur in derselben Zeile, am Ende einer Reihe
  bleibt er stehen; runter in die nächste Reihe zur Karte, die darunter liegt; die Titel der Reihen nur von ihren eigenen Karten nach oben), offene Menüs, Fenster und Masken halten den Fokus, in Textfeldern
  links/rechts im Text bis an den Rand. OK öffnet, **langes OK** (oder die Menü-Taste) das Kontextmenü einer Karte oder Folge. **Zurück** schließt erst Menüs und Fenster, auf der Startseite eines Reiters
  springt der Fokus in die Reiterleiste, danach geht die App in den Hintergrund. Nach einem Seitenwechsel bekommt der Hauptknopf der Seite (Banner, Detailseite) bzw. die erste Karte den Fokus, auf einer
  gemerkten Seite steht er wieder, wo er war; die Seite scrollt so, dass die Reihe mit ihrem Titel oben steht, Reihen scrollen seitlich mit. Aussehen (Abschnitt „TV-Ansicht“ am Ende von `app.css`): Karten im
  Fokus größer mit hellem Rand, Knöpfe wie tvOS (ohne Fokus Glas, im Fokus weiß mit dunkler Schrift), die Kopfleiste gleitet weg, sobald der Fokus im Inhalt liegt; Ränder für den Bildrand des Fernsehers,
  Karten im Verhältnis kleiner (960 × 540 CSS-Pixel bei 1080p), keine Handy-Ansicht, nichts, was nur mit der Maus geht. Im TV-Startbildschirm steht die App mit Banner (`LEANBACK_LAUNCHER`, `tv_banner.png`
  aus `npm run icon`); Touchscreen und Leanback sind keine Pflicht. Im Player: Fokus gleich auf Abspielen/Pause, Knöpfe im Fokus größer, auf der Zeitleiste springen links/rechts 10 s, Zurück blendet erst die
  Steuerung aus. Geprüft mit `tools/shots/tv-ui.js` (Fernseher nachgebildet: 960 × 540, Tasten über das Debug-Protokoll, Aufnahmen); **nicht** auf einem echten Fernseher.
- Geprüft: `test/backend.test.js` (mit Server-Ersatz), `tools/shots/web-mode.js` (Oberfläche ohne Electron gegen den Mock-Server, Anmeldung, Neustart bleibt angemeldet, Seiten, Bilder, Wiedergabe-Haken, gebauter Ordner, kompakte Ansicht bei 390 px mit Aufnahmen W-02 bis W-08) und die bestehenden Szenarien unverändert.
  Der Mock-Server antwortet dafür jetzt mit CORS wie ein echter Jellyfin-Server.

## Installer bauen

```bash
npm run dist
```

Erzeugt `dist\Jellycloud-Player-Setup-<Version>.exe` (NSIS, pro Benutzer, Zielordner wählbar, Verknüpfungen).
Liegt `vendor\mpv\mpv.exe` vor, wird mpv mit eingepackt (`resources\mpv`). Der Installer ist nicht signiert,
Windows SmartScreen zeigt daher beim ersten Start eine Warnung.

Danach `tools\publish-update.ps1` ausführen: Es schreibt `dist\latest.json` für diesen Installer, damit die App das Update findet (siehe *Updates*).

## Tests

```bash
npm test                 # Einheiten- und Integrationstests (Konfiguration, Direct-Play-Profil, mpv, Jellyfin-API, Ton-Ausgabe)
npm run mock             # lokaler Mock-Jellyfin-Server auf http://127.0.0.1:8097 (Benutzer demo / Passwort demo)
```

Ohne `node`/`npm` im PATH (Windows-VM) laufen beide über das mitgelieferte Electron: `tools\test-unit.ps1` (alle oder einzelne `test\*.test.js`,
Zusammenfassung und fehlgeschlagene Fälle) und `tools\test-shots.ps1 -Names a,b` bzw. `-All` (Szenarien nacheinander, je mit eigenem Benutzerordner und Zeitlimit;
Ergebnis ok, FEHLER oder ZEITLIMIT aus Exit-Code, `FAIL`-Zeilen und „Szenario fehlgeschlagen“). Die Zeile jedes Szenarios nennt, wie viel es geprüft hat („pass 33“). Mit `-Root` prüfen beide einen anderen Stand, etwa eine Kopie.
Die Szenarien laufen mit verstecktem Fenster (mit `-Visible` sichtbar); `real` und `play-curtain` messen, was auf dem Bildschirm steht, und laufen
deshalb immer sichtbar und mit dem echten mpv. Was ein Szenario hier nicht messen kann, meldet es als `SKIP` (etwa die Pixelmessungen von `real`
ohne Zugriff auf den Bildschirm); die Zeile des Szenarios nennt die Zahl („skip 4“), als Fehler zählt es nicht.

### Testserver (`tools/mock-server.js`)

Jellyfin und ein Mock-Seerr (`/api/v1`) laufen auf **einem** Port. Die Szenarien steuern ihn im Prozess (`state`, `SEERR`, `setAdmin`, `resetSeerr`).
Dazu gibt es dieselben HTTP-Schalter wie beim Testserver der Apple-App (`Tools/mock_server.py`), alle ohne Anmeldung, GET oder POST, Zeiten in Sekunden:

| Schalter | Wirkung |
|---|---|
| `/__debug/state` | Protokoll (letzte 60 Einträge), Gesehen, Positionen, Störungen, Quick Connect, gestellte Sitzungen, Seerr-Zähler (`apiRequests`, `listRequests`, `sessionRequests`, `logouts`, `tmdbRequests`: muss 0 bleiben) |
| `/__debug/reset` (`?all=1`, `?seerr=1`) | Protokoll leeren, Sitzung gültig, Quick-Connect-Schalter aus; `all`: Gesehen, Favoriten, Positionen wie beim Start; `seerr`: Anfragen, Stände, Rechte, Sitzung, Kontingent, Zähler von Seerr wie beim Start |
| `/__debug/delay?lists=<s>\|hold&images=<s>\|hold&subtitles=<s>\|hold&plan=<s>&reports=<s>&auth=<s>&requests=<s>\|hold&collections=<s>\|hold&details=<s>` | Listen (Start, Bibliothek; `hold` hält sie fest, bis der Test sie freigibt, höchstens 120 s), Bilder, Dateien mit Untertiteln, Wiedergabe-Planung, Ende der Wiedergabe, Anmeldung, Liste der Seerr-Anfragen, Kollektionen eines Titels, Angaben eines Seerr-Titels verzögern |
| `/__debug/delay?episodes=hold\|0&favorites=hold\|0&writes=hold\|0&quickconnect=hold\|0&seerr=hold\|<Pfad>\|0` | Festhalten und freigeben: die Folgen einer Staffel, Favorit setzen, alles, was etwas ändert (im Protokoll `held POST <Pfad>`), die Frage, ob der Code schon bestätigt ist, was die Seiten bei Seerr lesen (mit Pfad nur, was so anfängt; `/auth/logout`: das Abmelden) |
| `/__debug/fault?<Art>=<400-599\|invalid\|empty\|none\|drop\|html\|off>&count=<n>`, `?clear=1` | Die nächsten n Antworten (ohne `count` alle) scheitern mit Status, unlesbarem JSON, leerer Antwort, abgebrochener Verbindung oder einer Webseite statt JSON; `none` ist eine gültige leere Liste. Arten: `lists`, `images`, `latest`, `items` (Einträge nach Kennung), `seasons`, `episodes`, `played`, `favorites`, `plan`, `segments`, `parts`, `collections`, `subtitles`, `reports` (Ende der Wiedergabe: gemeldet, aber nicht gemerkt), `requests` (Liste der Seerr-Anfragen). `clear` schaltet Störungen und Verzögerungen ab |
| `/__debug/expire` | Alle Anmeldungen abgelaufen (401), auch die anderer Profile; die nächste bekommt ein neues Token, das alte bleibt ungültig (bis `reset`) |
| `/__debug/down?host=<Name:Port>&on=1\|0`, `/__debug/redirect?host=<Name:Port>&to=<Adresse>[&status=302]`, `/__debug/server?host=<Name:Port>&id=<Kennung>`, je `?clear=1` | Eine Adresse ist ausgefallen, leitet alles um (Vorgabe 301) oder gehört einem anderen Jellyfin, der nur eigene Anmeldungen kennt; die übrigen Adressen bleiben, wie sie sind |
| `/__debug/movies?count=<n>`, `/__debug/seasons?extras=1&missing=1`, `/__debug/latest?parts=1\|0`, `/__debug/thumbs?on=1\|0`, `/__debug/images?rev=<n>`, `/__debug/logo?png=1\|0`, `/__debug/provider?title=&tmdb=` | Inhalt der Mediathek: weitere Filme, Staffel „Extras“ und fehlende Folgen, neue Staffel und neue Folge in *Neueste*, Miniaturbilder, getauschte Bilder, Logo als PNG, TMDB-Nummer eines Titels |
| `/__debug/variants?on=1\|0[&jellyfin=12]` | „Paper Moons“ aus zwei Teilen, „Iron Meridian“ und die ersten beiden Folgen von „Harbor Lights“ in zwei Fassungen, und dieselbe Spur hat in jeder Datei eine andere Nummer, wie in echten Mediatheken. „Neon Harbor“ hat Untertitel und Ton als Dateien daneben, bei „The Last Lighthouse“ blendet die Bibliothek Bilduntertitel aus. Der Server merkt sich dann auch, welche Spuren liefen (`tracks` in `state`); mit `jellyfin=12` Stelle und Spuren je Fassung, jede ein eigener Eintrag |
| `/__debug/collections?on=1\|0[&view=0]` | Fünf Kollektionen (ohne den Schalter keine): „Iron Meridian“ liegt in vier, „Harbor Lights“ in zwei, „Brightwater“ allein in einer, „Northlight-Klassiker“ hat 25 Titel; `view=0`: das Konto sieht ihre Ansicht nicht |
| `/__debug/admin?on=1\|0`, `/__debug/limits?local=1\|0&user=<bit/s>&server=<bit/s>`, `/__debug/socket?send=&command=&drop=1&refuse=1\|0`, `/__debug/push?type=library\|updated\|empty\|userdata` | Verwaltungsrechte, Grenzen fürs Streamen unterwegs, Steuerkanal der App, Meldungen des Servers an sie |
| `/__debug/quickconnect?hold=1\|0&gone=1\|0&disabled=1\|0` | Bestätigung zurückhalten, Code abgelaufen (404), Quick Connect am Server aus; `POST /QuickConnect/Authorize?code=&userId=` bestätigt den Code von einem anderen Gerät (wie Jellyfin: 401 aus, 404 unbekannt oder älter als zehn Minuten, 500 schon bestätigt) |
| `/__debug/session?device=&item=&at=<s>&user=other&control=0&idle=<s>&client=`, `?clear=1` | Wiedergabe auf einem anderen Gerät desselben Kontos; `GET /Sessions` nennt sie, `POST /Sessions/<Id>/Playing/Stop` merkt sich die Stelle |
| Seerr: `/__debug/mode?set=ok\|down\|expired` | 503 bei jeder Anfrage bzw. alle bisherigen Sitzungen ungültig (erst eine neue Anmeldung gilt) |
| Seerr: `/__debug/permissions?set=<Bits>`, `/__debug/identity?jellyfin=<Kennung>\|none` | Rechte des Benutzers (ohne Wert: `MOCK_SEERR_PERMISSIONS`, sonst 1072 = anfragen, verwalten, 4K) und die Jellyfin-Kennung, die `/auth/me` für `demo` nennt (`none`: keine; eine andere: fremde Sitzung). `demo2` (Passwort `demo`) hat eine eigene Sitzung und das Jellyfin-Konto `jf-demo2` |
| Seerr: `/__debug/request?id=&status=`, `/__debug/requests?count=&open=&by=` (Anfragender: 1 demo, 2 demo2, 3 „ben“; Titel „Anfrage 90001“ …), `/__debug/season?id=&season=`, `/__debug/media?tmdb=&status=[&type=tv]` | Stand einer Anfrage, viele Anfragen (die ältesten `open` warten), eine Staffel geliefert, Stand eines Titels (5 verfügbar, 6 gesperrt, 7 gelöscht) |
| Seerr: `/__debug/quota?type=movie\|tv&limit=&used=&days=`, `/__debug/search?error=1\|0`, `/__debug/service?error=1\|0&list=1\|0&users=1\|0`, `/__debug/discover?extra=&have=&error=1\|0[&list=]`, `/__debug/qc?set=ok\|unsupported\|denied\|foreign` | Kontingent (`limit=0`: ohne Grenze), die Suche scheitert, *Anfrage ändern* bekommt Profile und Ordner (`error`), die Liste der Server (`list`) oder die Benutzer (`users`) nicht, Umfang und Fehler von *Entdecken*, Quick Connect über Seerr |

Mock-Seerr kann außerdem: `GET /request` mit `take`, `skip`, `filter`, `sort`, `requestedBy` und `pageInfo` (ohne das Recht, alle zu sehen, nur die eigenen
der Sitzung, wie Seerr), `POST /request/<Id>/approve|decline|retry`, `DELETE /request/<Id>` (verwalten = Rechte 2 oder 16; ohne nur eigene wartende, sonst 401
wie Seerr 3.5.1); Anfragen tragen den Benutzer ihrer Sitzung (demo 1, demo2 2); die Angaben eines Titels nennen `mediaInfo.seasons` und `mediaInfo.requests`
(Serie „Wintersignale“, TMDB 2001: Staffel 1 da, 2 und 3 offen; eine schon vergebene Staffel noch einmal anfragen gibt 409), dazu `/movie|tv/<Id>/recommendations|similar`,
`/collection/<Id>` (Filmreihe 77) und `/movie/<Id>/ratingscombined` (IMDb für 603), `/user/<Id>/quota` (Grenze im Prozess über `SEERR.quota`), `/person/<Id>` und
`/person/<Id>/combined_credits` (Person 9202 „Mara Ellison“ ist dieselbe wie in der Mediathek), `/discover/trending` mit `mediaType` und `timeWindow` (je Art eine Liste mit 14 Filmen und 12 Serien; sieben Filme und
zwei Serien davon gibt es über ihre TMDB-Nummer in der Mediathek, „Woche“ hat eine andere Reihenfolge; `MOCK_SEERR_OLD=1` oder `SEERR.old` wie ein älteres Seerr gemischt; im Protokoll steht die Art), `/auth/logout`. Jellyfin: `GET /Playback/BitrateTest?Size=`
(`MOCK_BITRATE_MBPS` bremst); Personen mit Biografie, Lebensdaten, Geburtsort und TMDB-Nummer (`GET /Items?ids=`, `personIds`, `GET /Persons?searchTerm=`;
„Jonas Whitfield“ bekommt seine Angaben erst nach `POST /Items/<Id>/Refresh`, „Nadia Gast“ spielt nur in einer Folge); Suchen der Mediathek stehen im
Protokoll (`/Items search`), und für den Abgleich der Suche gibt es „The Glass Garden“ (TMDB 5501) auch bei Seerr (als Film ohne Stand und als Serie) und
„Code of the Wild“ (5502) dort teilweise verfügbar. Die Fälle stehen in `test/mock-server.test.js`.

Die UI-Szenarien (Screenshots, Layout-Prüfung auf Überlappungen, Wiedergabe mit simuliertem mpv) laufen mit
`JC_DEV=1`, siehe `tools/shots/`:

```powershell
$env:JC_DEV='1'; $env:JC_FAKE_MPV='1'
npx electron . --user-data-dir=$env:TEMP\jc-test --shots=tools/shots/player.js
```

| Szenario | prüft |
| --- | --- |
| `player.js` | Oberfläche des Players, Layout ohne Überlappung, Server-Meldungen, Intro überspringen, Abschnitte auf der Zeitleiste, Bildschirm *Nächste Folge* |
| `player-countdown.js` | **Überspringen und Nächste Folge wie die Apple-App** (Plan P22, Simulator): nur *Intro überspringen*, Füllen und Springen bei *Automatisch*, einmal je Abschnitt, Rückblick mit Meldung, Countdown im Abspann mit kleinem Bild (Ränder von mpv), Anhalten, Ausblenden, Ende mit Bild der nächsten Folge, Pause hält sie auf und *Weiter* beginnt sie, Sprung vor das Ende, *Schließen* per Escape, ohne Autoplay, *Bewegung reduzieren*; danach steht der Bildschirm bis zum ersten Bild (*Lädt*, nichts verschiebt sich, Tasten ohne Wirkung, *Schließen* auf jedem Weg, Englisch, Fehler); Fensterknöpfe auf der Seite (echte Klicks, maximiert, minimiert, im Vollbild keine) |
| `web-mode.js` | **Oberfläche ohne Electron** (eigenes Fenster ohne Vorlade-Datei, Mock-Server mit CORS): `window.jc` aus `src/web/jc-web.js`, Anmeldung und Fehler (401), Konfiguration in localStorage (Token kodiert), Neustart bleibt angemeldet, Startseite, Film, Serie, Suche, Einstellungen ohne Desktop-Bereiche, Bilder direkt vom Server, Wiedergabe-Haken (`JCHost.play`), Ereignisse der Hülle, gebauter Ordner `www`; **kompakte Ansicht** bei 390 px (Tab-Leiste unten, keine Überlappung, kein Scrollbalken, Poster über dem Titel, drei Spalten, kein seitlicher Überlauf, Anmeldekarte im Bild) und wieder 1280 px (Desktop-Layout wie zuvor), Aufnahmen `W-02` bis `W-08` |
| `player-fullscreen.js` | **Vollbild im Player** (Simulator, native Messung per GetWindowRect): im Fenster deckt das Overlay genau den Host, im Vollbild den ganzen Bildschirm mit mindestens einem Bildpunkt Reserve ringsum (gegen den Taskleistenstreifen unten), nach erneutem Angleichen unverändert, zurück im Fenster wieder ohne Rand |
| `player-jump.js` | **Sprungknöpfe drehen** (Simulator, echte Maus im Steuerungs-Fenster): Klick zurück und vor (Sprung, eine Drehung gegen bzw. mit dem Uhrzeigersinn, Zwischenwerte), die Zahl steht still, die Pfeilspitze liegt mittendrin woanders und danach wieder am Platz, zwei schnelle Klicks hängen zwei Drehungen aneinander (der Winkel läuft nie zurück), `J` und `L` drehen mit, Pfeil rechts nicht, *Bewegung reduzieren* (nur Abblenden), Sprungweite 30 s (Zahl, Hinweistext, Sprung), Kreisel und stehende Zeit, solange das Bild der neuen Stelle fehlt |
| `player-episodes.js` | **Folgen und Staffeln im Player** (Simulator): Knopf nur bei Serien, Liste mit Staffel-Reitern, bei vielen Staffeln mit Pfeilen und dem gewählten Reiter im Bild (seit 1.2.110), laufende Folge, Wechsel mit Server-Log, Taste E/Escape, Mausrad, Spoilerschutz, schmales Fenster; die Zeilen in Worten für den Bildschirmleser |
| `track-wish.js` | **Sprache und Untertitel in der nächsten Folge** (seit 1.2.129, Simulator, Testserver mit `variants`): die Wahl auf der Detailseite und im Player gilt in der nächsten Folge, per Knopf, aus der Folgenliste und von selbst am Ende, auch über eine Folge ohne die Sprache hinweg und nie als Kommentar oder für Hörgeschädigte, wenn eine gewöhnliche Spur da ist; je Titel eine Frage an den Server, die Fassung, Ton und Untertitel nennt; „Aus“ ist eine Wahl; eine feste Einstellung schlägt, was niemand gewählt hat; nach dem Schließen gilt nichts mehr; nächster Teil eines Films, andere Fassung hin und zurück, Jellyfin 12 mit einem Eintrag je Fassung |
| `back-latency.js` | Zurück-Taste bei langsamem Server (4 s Verzögerung der Stopped-Antwort), Schließen während des Ladens, Esc/Backspace/Maustaste, Mehrfachklick; Ruhezustand während eines Transcodes (schließt sofort, ein Ende, dann `ActiveEncodings`), Aufwachen ohne Schlaf spielt weiter; seit 1.2.129 die letzte Meldung, die der Server nicht annimmt (503, abgelaufene Anmeldung, neue Adresse): die Seiten warten nicht, sie kommt mit derselben Stelle nach und verfällt, sobald der Titel neu startet oder als gesehen gilt |
| `transcode-audio.js` | Spurwechsel im Transcode, Qualitätswahl im Player (Stufen wie die Apple-App), Adressen für mpv ohne Token (Strom und Untertitel), Rückfall auf Transcode, Stereo-Profil, Bitstream-Schutz, Ton-Rückfall, Kanalumschaltung, Statistik nur bei offener Info; ein Klick auf die laufende Spur lädt nicht neu; ein Untertitel, der zuerst scheitert, kommt nach (seit 1.2.129) |
| `reload.js` | F5, Neu-laden-Knopf, Metadaten aktualisieren (Refresh, Ersetzen, 403), Statuscodes aus dem Hauptprozess |
| `trailer.js` | Trailer auf der Detailseite gegen **echtes YouTube** (Verzögerung, stumm, 4K/Full HD/720p, Lautstärke, kein Nebel, freier Blick: Knöpfe blenden aus, das Logo gleitet mit den Angaben an ihre Stelle, die Abschnitte darunter bleiben, Zurückkommen; Ton-Knopf, Ausblenden, Stopp bei Wiedergabe); braucht Internet |
| `home-trailer.js` | Startseite: Banner und Reihen mit Neuzugängen, Trailer im Banner gegen **echtes YouTube** (bleibt stehen, geht nach dem Ende weiter, Punkt-Klick, nichts blendet aus, Seite verlassen und zurück, Schalter); braucht Internet |
| `audit-dialogs.js`, `audit-themes.js`, `audit-edge.js` | Audit: Menüs und Dialoge in drei Fenstergrößen (Untertitel, Mehr, Bearbeiten, Identifizieren, Benutzer), Textkontrast aller Themes (inkl. aller Einstellungen), Randfälle mit sehr langen Titeln und Namen, Namen der bedienbaren Elemente, Konsole |
| `trailer-corner.js` | Stil „Logo in die Ecke“ bei Film und Serie in drei Fenstergrößen, mit **Bildsampler** (Lage, Größe, Deckkraft pro Bild): kein Sprung, gleichmäßige Bewegung, weicher Anlauf und Ende, Landung in der Ecke direkt über der Handlung, kein Überfahren von Text, **alles unter dem Kopf bleibt in jedem Bild stehen** (seit 1.2.109), sauberes Zurückkommen; echte Klicks auf ausgeblendete Knöpfe (nichts) und auf eine Staffel darunter (gewählt); beim Scrollen startet nichts; Stil „Logo unten mittig“; „Bewegung reduzieren“ (das Logo blendet um, statt zu gleiten); braucht Internet |
| `home-hairline.js` | Haarlinie am unteren Rand von Banner und Detailseite (mit und ohne Trailer, Einblenden, fünf Fenstergrößen). Rechnet in Bildpunkten (Aufnahme ÷ `innerWidth`, bei 125 % Skalierung 1,25). Banner: Zeilen um die Unterkante gegen die Seitenfarbe darunter. Detailseite: Aufnahme mit gegen Aufnahme ohne Hintergrund (Median über die Breite, damit Glas-Knöpfe nicht zählen). `HAIR_ONLY=home\|detail\|scan` wählt den Teil, `scan` sucht über das ganze Bild nach einer einzeiligen, durchgehenden Linie, `HAIR_NOBAND=1` schaltet die Deckbänder zur Gegenprobe ab; braucht Internet |
| `trailer-volume.js` | **Lautstärkekapsel des Trailers** (ohne Internet, echte Maus und Tasten): zu = runder Glas-Knopf, die Kapsel hat **exakt das Glas der Knöpfe** (computed Styles gleich), wächst beim Zeigen rechts aus dem Knopf (links bündig, gleiche Höhe), der Knopf ist dabei durchsichtig (ein Teil, keine Naht), bleibt in der Lücke und auf der Kapsel offen, beim Ziehen auch außerhalb, fährt nach 0,7 s (Maus weg) bzw. 2,2 s (Mausrad, Klick, Tab auf den Knopf) von selbst wieder ein, bleibt aber, solange der Regler den Fokus der Tastatur hat (seit 1.2.128), der Knopf bleibt dabei bis zum Ende durchsichtig, Klick und Tab funktionieren, am rechten Rand wächst sie nach links |
| `trailer-release.js` | Trailer nach einer Minute Ruhe (Fenster verdeckt oder aus dem Blick) abgebaut, hier mit 1,5 s: kurze Pausen behalten denselben Player, danach kein YouTube-Rahmen mehr (Hauptprozess geprüft), Arbeitsspeicher sinkt, beim Zurückkommen ein neuer Player, `destroy` räumt den Zeitgeber ab; braucht Internet |
| `trailer-once.js` | Trailer nur einmal: keine Schleife in der Einbettung, nach dem Ende kein Neustart durch Scrollen oder Sichtbarkeitswechsel, Banner spielt eine Folie im selben Besuch nicht noch einmal, neuer Besuch spielt wieder; braucht Internet |
| `home-back.js` | zurück auf die Startseite auf vielen Wegen (aus Detail, Bibliothek, Einstellungen, Suche, gescrollt, mit und ohne Trailer im Banner): Bild für Bild, ob Banner und Reihen an ihrem Platz sind |
| `settings-live.js` | Einstellungen wirken ohne Neuladen (Banner, Trailer, Theme lässt die Seiten im Speicher; Tags ohne Schalter) |
| `settings-rules.js` | **Einstellungen wie die Apple-App** (Plan P23): Reihenfolge der Bereiche, Konto zuerst; Hinweis je Untertitelmodus, Untertitelsprache nur, wo sie wirkt; ausgegraut mit Satz: *Automatisch springen*, Trailer, Pausenbildschirm, Bitratengrenze, *WASAPI exklusiv*, *Minimiert starten*; Unteroptionen des Banners nur mit Banner; seit 1.2.125 Bitratengrenze mit den Stufen des Players, eine gespeicherte 10 nur, solange sie gewählt ist |
| `access-audit.js` | **Bedienungshilfen** (Plan P23): Namen auf allen Seiten, in allen 13 Bereichen der Einstellungen und im Profilmenü; Tabulator nur auf Sichtbares mit sichtbarem Fokus (Startseite, Detailseite, Einstellungen); *Bewegung reduzieren*: nichts steigt auf, zoomt oder rückt (Startseite, Filme, Detailseite, Einstellungen, Menü, Hinweis), mit Gegenprobe bei voller Bewegung |
| `motion-reduced.js` | **Durchsicht „Bewegung reduzieren“** (seit 1.2.103, Apple 145.21, echte Maus): ein Schreiber im Fenster hält jede laufende Animation und jeden Übergang fest, dessen Bilder sich in Lage oder Größe unterscheiden. Gegenprobe bei voller Bewegung (Aufbau der Seite, Karte hebt sich, Pfeile, Abspielknopf); danach still: zehn Seiten oben und gerollt mit allen Menüs, Personenseite, alle Bereiche der Einstellungen, Banner, Favorit, Pfeil, „Gesehen“, Staffel-Reiter, Schalter, Hinweis, Rückfrage, Profilmenü, Player (Einblenden der Leiste, Bedienung, vier Menüs, Pausenbildschirm), Anmeldung. Dauert rund fünf Minuten |
| `player-bar-start.js` | **Leiste des Players beim Start** (seit 1.2.103, Apple 147.20, Simulator, Folgenliste des Mock-Servers angehalten): alle 30 ms, welche Knöpfe zu sehen und welche bedienbar sind. Vor dem Titel nur die Kopfzeile; die Leiste blendet mit dem Titel ein; „Nächste Folge“ und „Folgen“ stehen wartend da, kein Knopf kommt später dazu; mit der Liste gelten beide; dieselbe Serie erneut: sofort; Film: keine Folgenknöpfe; `E` und `N` tun wartend nichts |
| `settings-spacing.js` | **Abstände der Einstellungen** (Plan-Apple-B115 Q1): jeder Bereich an denselben Regeln gemessen (Zeilen 18 px oben und unten, 22 px seitlich, Blöcke 28 px auseinander, Gruppentitel 10 px über der Gruppe), eigenes gefülltes Symbol je Bereich, Bilder oben und am Ende; seit 1.2.103 auch die Kopfzeile beim Rollen (Apple 147.23: deckt ganz, die Liste der Bereiche bleibt darunter); seit 1.2.104 auch Blöcke im eigenen Behälter eines Abschnitts (bis 1.2.103 standen die Gruppen unter „Ambient Glow“ ohne Abstand aufeinander, und die Prüfung sah nur Blöcke direkt im Stapel) |
| `glow-look.js` | Ambient Glow: Bereiche (Anmeldung ohne Aurora, Startseite, Filme, Serien, Suche, Einstellungen; keiner auf Detailseiten), Startseite oben erst ohne Banner, unten bis unter das Banner (beginnt nie darunter) und beim Scrollen mit ihm hinauf, danach oben und unten wie auf Filme, keine Unschärfe und keine Animation, Einstellungen (Ein/Aus, Einzelfarbe, Verlauf gemerkt, Intensität, eigener Bereich, Bereich aus, zurücksetzen) wirken sofort und werden gespeichert; Aufnahmen `GL-*.png` |
| `card-corner.js` | **Ecke der Karten wie Apple 119.22**: Ring auf dem Plakat eines angefangenen Films an der Stelle des Hakens (24 px, Farben, Stand des Servers), kein Balken auf Plakaten, Balken der breiten Karte mit „37 Prozent gesehen“, gesehen schlägt den Ring, Serien mit Zahl bzw. Haken, Tags nur 4K oder HD, englischer Text; Aufnahmen `CC-*.png`; in Worten für den Bildschirmleser, je einmal (seit 1.2.129) |
| `card-tags.js` | **Tags der Plakate an derselben Stelle** (seit 1.2.126): Abstand links und unten und Höhe der Tags von Mediathek und Seerr gleich, beide Arten in einem Raster, Startseite, Suche, *Entdecken*, *Empfohlen*, Anfragen offen und abgeschlossen, je in einem großen und dem kleinsten Fenster; jeder Stand kommt vor; wechselt der Stand, bleibt genau ein Tag; Aufnahmen `CT-*.png` |
| `tags-look.js` | Tags wie in der Apple-App: Karten (genau eines, unten links, nur die Auflösung), Banner (keine), Detailseite (Reihenfolge, gewählte Tonspur, Wiedergabe-Tag ruhiger, einzeilig), feste Farben in allen Designs und mit anderer Akzentfarbe, Schein als geteiltes Bild ohne Weichzeichner, nichts abgeschnitten; Aufnahmen `TG-*.png` |
| `trailer-series.js` | Stil „Logo unten mittig“ bei Serien und Filmen in drei Fenstergrößen (Bilder vom Ruhezustand, aus der Mitte, vom Ende): Logo und Angaben landen mittig direkt über der Handlung, die Abschnitte darunter stehen unverändert da; braucht Internet |
| `admin.js` | Verwaltung gegen den Mock: ohne Rechte nichts sichtbar, Server (Info, Durchsuchen, Neustart/Herunterfahren mit doppelter Rückfrage), Aufgaben, Aktivität, Benutzer (anlegen, sperren, Passwort, löschen), Einträge bearbeiten/identifizieren/löschen, 403 bei entzogenen Rechten |
| `subtitles.js` | lange Untertitel-Listen: Auswahl auf der Detailseite (kurz, aufgeklappt, gewählte Sprache bleibt sichtbar), Informationen (Untertitel als Sprachen, jede einmal), Spur-Panel im Player (mpv-Simulator mit 24 Zusatzspuren) |
| `seerr.js` | Seerr: Verbinden (nur Jellyfin-Konto, beim Profil gespeichert, erneut mit vorbelegter Adresse), Suche, **Seite eines Titels** (Laden, Angabenzeile mit FSK, Besetzung, weitere Titel, Informationen, Anfragen von dort, Fehlerfälle, Zurück), Anfragen, abgelaufene Sitzung, Trennen mit Rückfrage (Abmeldung bei Seerr), Konsole ohne Skriptfehler (Mock-Seerr) |
| `search-page.js` | Suche (P14): Hinweis ohne Treffer nur zum beantworteten Text, 350 ms Ruhe (ein Wort = eine Suche), veraltete Antwort verworfen, Fehler der Mediathek mit *Erneut versuchen*, Abgleich mit Seerr über TMDB-Nummer und Art (gleiche Nummer als Serie bleibt, teilweise vorhandene Serie bleibt), Ausfälle von Seerr und der Mediathek ohne Fehlerseite, nach einer Anfrage nur Seerr neu, zweiter Klick auf *Suche* und Strg+K behalten den Text (eigener Port 8988); seit 1.2.129 Nachladen bei Seerr scheitert (die Treffer bleiben), abgelaufene Anmeldung, Klammern und Ausrufezeichen, Kontingent am „+“ |
| `person-page.js` | Personen (P13): Besetzung der Mediathek und eines Seerr-Titels als Verweise, Seite aus beiden Wegen (Lebensdaten, Kapsel, Biografie, Foto oder Initialen), Mediathek zuerst und Filmografie ohne ihre Titel (TMDB-Nummer), Rollen zusammengefasst, Anfrage aus der Filmografie, Gastrolle, gestorben, unbekannte Person, Nachladen nur als Administrator (eigener Port 8989); Anmeldung bei Seerr abgelaufen, kein Seerr (seit 1.2.129) |
| `seerr-title.js` | Seite eines Seerr-Titels (P12): Serie mit Staffeln und Stand, Staffelauswahl (vorhandene gesperrt, Fokus auf der ersten offenen), nur gewählte Staffel angefragt, Kontingent (Hinweis, erschöpft gesperrt), fehlendes Recht, weitere Titel öffnen ihre Seite bzw. die Mediathek, doppelter Klick; „In Seerr öffnen“ im Menü „…“ (seit 1.2.113: Film und Serie mit abgefangenem Browser, schon bevor Seerr antwortet, Fehler als Hinweis, „…“ steht ab dem ersten Bild; eigener Port 8990); seit 1.2.129 das Kontingent einer Serie in Staffeln (vorgewählt, gesperrt mit Satz, von Seerr abgelehnt, noch unterwegs), nichts angelegt, abgelaufene Anmeldung |
| `seerr-trailer.js` | Trailer auf der Seite eines Seerr-Titels gegen **echtes YouTube** (seit 1.2.108): Ton-Knopf am Ende der Knopfreihe (derselbe Glas-Knopf wie „…“), Ton an/aus, Lautstärke-Kapsel, Regler und Mausrad mit gespeichertem Wert; die Reihe zeichnet sich bei einer Anfrage neu, der Ton-Knopf bleibt derselbe und blendet nicht neu ein; „Trailer ausblenden“ im Menü „…“, Verlassen der Seite, automatische Wiedergabe aus; seit 1.2.109 der freie Blick: die Knöpfe gehen, Handlung und Reihen unter dem Kopf bleiben stehen; braucht Internet (eigener Port 8947) |
| `requests-tab.js` | Reiter *Anfragen* (P11): Meine Anfragen, Offen/Abgeschlossen, Stand-Tags, nachgeladene Titel, Zurückziehen mit Rückfrage, Antippen öffnet den Titel, Kontextmenü-Taste, Verwalten mit fremden Anfragen (Genehmigen, Ablehnen, Entfernen), entzogenes Recht, Blättern hinter 120 Anfragen, Neuladen in einem Abruf, Seerr aus (eigener Port 8991); Neuladen gescheitert: die Liste bleibt, der Grund steht einmal, *Erneut versuchen* holt sie von vorn (seit 1.2.129) |
| `requests-manage.js` | Anfragen verwalten: Staffeln ändern, Anfrage ändern (Zielserver, Profil, Ordner, *Anfragen als*), *Als verfügbar markieren*, Genehmigen; seit 1.2.129 mit Grund und *Erneut versuchen*, wenn Server, Profile oder Benutzer ausbleiben |
| `discover-tab.js` | „Entdecken“ unter Filme und Serien: Listen, Genre, *Nur Fehlende*; seit 1.2.129 zeigen die Karten Änderungen bei Seerr ohne Neuladen, Fehler am Ende der Liste und abgelaufene Anmeldung mit genau einem Hinweis |
| `seerr-home-rows.js` | Reihen von Seerr auf der Startseite (*Meine Anfragen*, *Merkliste*, *Entdecken*, *Beliebte …*, *Demnächst*): Reihenfolge, ausgeblendet keine Abfrage, was beim ersten Laden ausblieb, kommt nach |
| `seerr-states.js` | Seerr je Profil und vier Zustände (P10): Stand in den Einstellungen, Reiter *Anfragen* verbunden / nicht erreichbar / abgelaufen, *Erneut prüfen*, *Erneut versuchen*, *Erneut anmelden*, fremde Sitzung (abgemeldet und verworfen), zweites Profil mit anderem Jellyfin-Konto, Wechsel stellt die eigene Sitzung her, `language=de` (eigener Port 8993, zweite Adresse 8992); Trennen während einer Anmeldung (seit 1.2.129) |
| `seerr-issue.js` | **Problem melden** (Mock-Seerr, Port 8897): Eintrag im Menü „…“ gleich nach dem Favoriten (öffnet das Fenster; fehlt ohne Seerr, ohne TMDB-Nummer und nach dem Trennen), kein zweiter Weg in der Leiste, vier Arten, Kommentar freiwillig, *Melden* erst nach der Wahl, Film, Serie und Folge (Staffel und Folge gehen mit), Ersatztext ohne Kommentar, Esc sendet nichts, Fehler im Fenster (403, Titel Seerr unbekannt) ohne Textverlust, gewählte Art klar markiert; abgelaufene Anmeldung: *Erneut anmelden* im Fenster, der Text bleibt (seit 1.2.129) |
| `compact-audit.js` | **Handy-Ansicht auf Abgeschnittenes absuchen** (Web-Fassung, 22 Seiten und Menüs in 412×891, 360×740 und 800×411): Text und Knöpfe außerhalb des Fensters oder von einem Rahmen mit `overflow: hidden` gekappt, Tab-Beschriftungen nur mit „…“, Seitenende unter der Tab-Leiste, Menüs, die herausragen, waagerechtes Scrollen; Aufnahmen bei 412 px |
| `android-host.js` | **Hülle der Android-App ohne Handy** (Mock-Server): Web-Bau mit `--host`, Nachbildung der **echten Capacitor-Brücke** (`nativePromise`, `PluginHeaders`, ohne `registerPlugin`; `CapacitorHttp`, `JellycloudPlayer`) per Debug-Protokoll eingeschleust, dazu ein Lauf mit der echten Laufzeit `@capacitor/core`, Diagnose-Zeile unter Einstellungen > Info; Hülle meldet Plattform/Version/Gerätename, Anmeldung und 401 über die „native“ Schicht, **Wiedergabe-Plan** (Direct Play, Token nur im Header, Startstelle aus „Weiterschauen“, Dauer, Titel, Geräteprofil ohne AC3/DTS), „Von vorn“, **Rückfall auf Transcode** ab der erreichten Stelle bei Decoder-Fehler, Fehlermeldung bei Serverfehler, Ereignisse (aktiv, geschlossen), Folgen-Titel, Links nur http(s); seit P18 die **Mitteilungen des Systems** (`JellycloudNotifications`: Erlaubnis erst auf Wunsch, Zeigen mit dem Ziel als Text, Zurücknehmen einzeln und je Profil, Antippen beim kalten Start und bei laufender App, Weg in die Einstellungen); seit P21 die **Bitratensteuerung** (Obergrenze an `PlaybackInfo` als Zahl, über das Internet höchstens die Grenze des Servers mit Messung, Kanäle beim Umwandeln nach der Tonausgabe `audioOutput`: 6 am Lautsprecher, 8 an einer 7.1-Ausgabe, HLS-Adresse ohne Token, Schalter „Mehrkanalton behalten“ nur hier); seit P22 die **Regeln des Players** (Abschnitte, nächste Folge mit Spoilerschutz, Tags mit fertigen Farben, Bildformat, Untertitelstil, Rücksprung beim Fortsetzen, Spurwahl nur bei HLS), der **offene Player** (Bitten `next`, `switch`, `transcode` mit `continue`, `close`, `closed`) und nur die Einstellungen, die der Android-Player umsetzt |
| `no-scrollbar.js` | **Kein Scrollbalken**: auf Startseite, Film, Einstellungen und Bibliothek ist `scrollbar-width` aus, es bleibt kein Streifen am Rand (Inhalt so breit wie das Fenster), und **Mausrad und Bild-runter-Taste scrollen trotzdem**; kein scrollbares Element, keine Stylesheet-Regel (`thin`/`auto`, `::-webkit-scrollbar`) schaltet einen Balken ein; geöffnetes Sortier-Menü ohne Balken; eine Liste, die in sich rollt, läuft oben und unten weich aus, wo es weitergeht; Eingaben mit Fokus-Wiederholung (die VM verschluckt sie zwischendurch) |
| `hover-audit.js` | **Hover-Prüfung** (Port 9197, echte Mausereignisse per `sendInputEvent`, ohne Trailer): fährt auf den unteren und linken Rand von 100 bedienbaren Elementen auf sieben Seiten und misst, ob der Hover stabil bleibt (kein Zittern, kein Verlust), ob **Knöpfe, Reiter (Staffeln) und Auswahlfelder ohne Weichzeichner** sind (sonst Streifen am Rand), ob ein **Klick ganz am Rand** ankommt, ob bei Animationen *aus* nichts abhebt, ob jedes bedienbare Element den Zeiger zeigt, Karten nach dem Wegfahren wieder in Ruhe sind, **Menü bei Tastatur und Maus nur einen hervorgehobenen Eintrag** hat, die Knöpfe im **Player-Overlay** und „Weiter“ des Pausenbildschirms am Rand stabil sind und der Text beim Zeigen in allen vier Themes mindestens 4,5 : 1 Kontrast hat |
| `discord.js` | **Discord Rich Presence** (**Fake-Discord** auf eigener Pipe über `JC_DISCORD_PIPE`, Mock-Seerr, Port 9097): Einstellungen (nur Ziffern in der eigenen ID, Test mit falscher und richtiger ID, Status), **eingebaute Anwendung** (Feld nur optional, Einschalten genügt, Test ohne ID) und **eigener Name** (Feld, Servername, leer, auf 128 gekürzt), Anzeige für Film und Folge (Titel, Jahr und Genres, S1E2, Poster von TMDB über Seerr, Fortschritt, Knopf), Pause, Weiterspielen, Sprung, keine Flut bei normalem Weiterlaufen, Titel verbergen, Poster-Quellen (Server im Heimnetz = kein Bild), Ende (Schonfrist, dann weg), Neustart von Discord, Ausschalten; nichts Vertrauliches auf dem Draht |
| `nav-shell.js` | **Navigation und Hülle** (Port 8994): fünf Reiter in fester Reihenfolge, Profil und Reiter in einer Kapsel, Abstände und Tastaturfokus im schmalen Fenster, Strg+1 bis Strg+5, Filme mit Bibliothekswahl (zweite Bibliothek, Kollektionen, gemerkt), Serien, Reiter bleibt auf der Detailseite gewählt, Klick auf den gewählten Reiter führt nach oben, von der Startseite geöffnete Mediathek, Anfragen ohne Seerr (Überschrift unter der Kopfzeile), gleiche Breite der Leiste mit Seerr, Profilmenü (Aufbau, rechtsbündig, Escape, Einstellungen, Quick Connect, Abmelden mit Rückfrage, Profilwechsel); Aufnahmen `NAV-*.png` |
| `window-hits.js` | **Klicks am oberen Rand, wie Windows sie sieht** (seit 1.2.144, Port 8097): fragt das Fenster selbst (`WM_NCHITTEST`, ohne die Maus anzufassen), ob an jedem Bedienelement Inhalt oder Fensterrahmen liegt, denn simulierte Klicks gehen an Ziehflächen vorbei. Fünf Fensterbreiten mit und ohne *Läuft gerade*, alle Seiten, Detailseite, Profilmenü, Geräteliste, Mitteilungen, ein Menü bis zum oberen Rand, Quick Connect; kein toter Punkt in der Kapsel; am freien Platz lässt sich das Fenster ziehen, bei offenem Menü nicht; Klicks, während das Poster ausblendet; Strg+Klick auf ein Poster; nachlaufendes Mausrad |
| `quick-connect.js` | **Konto, Profile, Quick Connect** (Port 8995): Anmeldung (Marke, Kapselfelder, Fehler am richtigen Feld, Code in Kacheln, *Zurück*), *Konto* (Verbindung, Profile, Abmelden mit Rückfrage), Maske für andere Geräte (verdeckt die App, als wer und wo, Eingabe bereinigt, falscher und schon bestätigter Code, Erfolg, ausgeschaltet, Escape, Code nicht in der Konfiguration; seit 1.2.114 über der Startseite, oben und gerollt: darunter ist nichts sichtbar, zurück an dieselbe Stelle, Folienwechsel des Banners), Profil umbenennen, neue Adresse desselben Servers, fremder Server abgelehnt, Profil entfernen, Rückkehr in die App prüft, Start ohne Server; Aufnahmen `QC-*.png`; seit 1.2.129 *Abbrechen* während der Anmeldung, „Erneut anmelden“ nach einer abgelaufenen |
| `second-address.js` | **Zweite Adresse, Umleitung, abgelaufene Anmeldung** (Port 8958): *Profil bearbeiten* mit interner und externer Adresse; fällt die interne aus, geht es über die externe weiter und später still zurück, die offene Seite bleibt samt Bildlauf und Eingabe stehen, und Plakate, die noch hängen, kommen gleich von der externen; wacht die interne nach 7 s auf, steht kein Hinweis da; eine Umleitung zu einem anderen Rechner ersetzt die Adresse, beim Start und mitten in der App, und die Aktion kommt dort an; dieselbe Anmeldung unter einer anderen Adresse ist kein zweites Profil; ein anderer Server unter der Adresse meldet niemanden ab; „Erneut anmelden“ mit Grund; „Erneut versuchen“ prüft auch die andere Adresse; führt die Adresse von Seerr zu einem anderen Rechner, geht seine Sitzung nicht mit |
| `address-notice.js` | Hinweis „Verbunden über …“ (Port 8956): nach dem Start und nach einem eigenen Wechsel der Adresse, vier Sekunden oder ein Klick, über *Auf diesem Gerät fortsetzen*; Umbruch langer Adressen; Verbindungsprotokoll ohne Zugangsdaten |
| `connection-trouble.js` | **Ohne Verbindung sagen alle Seiten dasselbe** (Port 8999): Satz und Symbol der Lage, „Erneut versuchen“ vergeblich, eine Webseite statt des Servers, „Gesehen“ und Favorit scheitern, Startseite, von der nur ein Teil kommt; Listen, die auf Dauer nicht kommen, während die Anmeldung antwortet, ergeben keine Schleife |
| `outage-return.js` | **Ausfall und Rückkehr mit einer Adresse** (seit 1.2.139, Port 8953): kein Dauerfragen bei stehender Verbindung; Startseite, Detailseite, Mediathek (erste Seite, Listenende) und Verwaltung kommen ohne Klick zurück, der Bildlauf bleibt; der Kanal der Fernsteuerung steht gleich wieder; gescheiterte Plakate erscheinen; ein Aussetzer lädt genau einmal nach, ebenso eine Abfrage, die auf Dauer scheitert, während die Anmeldung länger als die Frist braucht; scheitert *Abspielen* im Ausfall, findet die App den Server danach trotzdem wieder; scheitert eine hängende Abfrage erst nach dem Nachladen, bleiben Listen und Staffeln nicht aus; *Erneut versuchen* lädt die Seite nur einmal und holt ihre übrigen Teile mit; Seerr weg bei offener Startseite, auf Detailseite, Person, Seerr-Titelseite und *Entdecken*, die Listen *Anfragen* und *Gemeldete Probleme* bleiben dabei stehen; auf der Anmeldeseite fragt niemand nach Seerr; Start ohne Server, auch mit zwei schweigenden Adressen; ein Server, der für jede Antwort 6 s braucht; die Top 10 fragen gleich nach dem Wechsel der Adresse |
| `player-controls.js` | **Bedienung des Players** (seit 1.2.127, Simulator): Klick (auch neben ein offenes Menü), schneller und langsamer Doppelklick, Mausrad und Touchpad, gehaltene Tasten, Menü mit der Tastatur, Lautstärke hebt Stumm auf, andere Qualität bei ausgefallenem Server (der Film läuft weiter), Fehlerbild mit Grund und *Schließen*, Bildschirm nur während der Wiedergabe wach, Vollbild beim Start, Beschriftungen in der Sprache der Oberfläche, Schrift vor einem weißen Bild lesbar, Vorschau über der Zeitleiste; gewählte Zeile und laufendes Kapitel für den Bildschirmleser, Wahl der Qualität während eines Wechsels (seit 1.2.129) |
| `player-crowded.js` | **Player mit viel Inhalt auf wenig Platz** (seit 1.2.128, Simulator): zwölf Tonspuren, 30 Untertitel, 40 Kapitel und lange Namen in kleinen Fenstern. Ein Name wird erst gekürzt, wenn er seine Zeile allein füllt; „−“ bei *Kanäle* bleibt beim Durchschalten unter dem Zeiger; *Kapitel* öffnet beim laufenden; Vorschau, *Intro überspringen*, Info, Menü und Meldung liegen in der richtigen Reihenfolge übereinander; ein Fehler schließt die Info und sperrt Klick, Mausrad und Tasten der Leiste; der Pausenbildschirm zeigt in sechs Fenstergrößen nur ganze Zeilen |
| `certificate.js` | **Selbst signierte Zertifikate** (seit 1.2.127, zwei HTTPS-Server mit eigenem Zertifikat): Meldung statt „nicht erreichbar“, *Trotzdem verbinden* bei Anmeldung und Seerr, der Schalter wirkt sofort in beide Richtungen, fremde Rechner bleiben gesperrt; leitet der Server auf http um, kommt dort weder Kennwort noch Token an (seit 1.2.132) |
| `page-status.js` | **Zustände und Grundmaße** (Port 8996): Leer- und Fehlerhinweis in der Mitte des Inhaltsbereichs, Knopf 18 darunter ohne den Hinweis zu verschieben, Fläche fängt keine Klicks ab, *Erneut versuchen* während des Versuchs gesperrt, Fehler beim Nachladen am Listenende ohne ungefragten neuen Versuch, Detailseite ohne Titel, Suche; Drücken (Knopf 0,94 und blasser, Karte 0,95 und dunkler), Feld so hoch wie der Knopf, Fehlerkontur; Aufnahmen `PS-*.png`; 401 bei gültiger Anmeldung heißt „keine Berechtigung“, abgelaufen führt eine Aktion zu *Erneut anmelden* (seit 1.2.129) |
| `home-banner.js` | **Banner der Startseite** (Port 8972): Inhalt, Maße und Klickfläche wie die Apple-App, Herz, Ruhe beim Hinausscrollen, kleines Fenster; seit 1.2.122 neue Staffel und neue Folge in *Neueste* (die Serie steht mit Angaben, *Abspielen* und Herz da, eine Abfrage für alle, keine beim Blättern, stilles Nachladen) und ihre Karten; Aufnahmen `B-*.png`; seit 1.2.129 stilles Nachladen, bei dem die Serien ausbleiben |
| `home-customize.js` | **Startseite anpassen** (Port 8797): Einstellungen *Startseite* (Banner aus, Folien, Reihen ein/aus und umsortieren, Zurücksetzen), Wirkung sofort auf der Startseite, Banner nur aus der Mediathek, neue Bibliothek hinten, alles ausgeblendet, Überstehen eines Neustarts |
| `notifications.js` | **Mitteilungen** (P17, Port 8985): ohne Seerr kein Eintrag und kein Punkt; erster Abgleich still bei bestätigter Verbindung; je Änderung eine Mitteilung, roter Punkt mit Zahl in der Bezeichnung, „n neue“ im Profilmenü, Übersicht (Wortlaut, Plakat, Tag, Zeit), Kontextmenü, *Alle gelesen*, Antippen öffnet den Titel, *Alle entfernen* (kommt nicht wieder), Einstellungen (Arten, aus: kein Abgleich und kein Punkt, wieder an: still), Verwalter: *Neue Anfrage*, Seerr trennen nimmt alles mit |
| `messages.js` | **Meldungen aus einer Familie** (seit 1.2.123, Port 8973): Punkt am Profil (Rot, Maß, in jedem Design und bei jeder Akzentfarbe gleich), am Reiter „Anfragen“ nie eine Zahl und keine Abfrage danach (seit 1.2.126); Karten der Mitteilungen; Kapsel der kurzen Hinweise (Maße, Lage, nur eine zugleich, vier Sekunden, Knopf, bleibt unter der Maus, langer Satz); ein gefundenes Update bringt keinen Hinweis unten, keinen Punkt am Profil und keine Zeile im Profilmenü (es steht oben rechts, siehe `update.js`); „Seerr verbinden“ und „Neu verfügbar“ lassen die Seitenpunkte des Banners frei; Aufnahmen `ME-*.png` |
| `handoff.js` | **Auf diesem Gerät fortsetzen** (P19, Port 8983, Testserver mit WebSocket): Quelle (Steuerung angemeldet, Kanal mit Token nur im Kopf, Lebenszeichen, Pause/Unpause/PlayPause von außen, Unlesbares übergangen, Stopp von einem anderen Gerät mit genauer Stelle, danach abgemeldet) und Ziel (Kapsel mit Gerät und Titel, fremdes Konto nie, eine Abfrage alle 5 s für *Start*, *Filme*, *Serien* und *Anfragen*, beim Wechsel zwischen ihnen ohne Ausblenden, nicht in der Suche, auf Unterseiten und während der Wiedergabe, kein letzter Eintrag und kein Hinweis darunter, Antippen: frisch lesen, Stopp, Start an der gemeldeten Stelle; Auswahl bei zwei Geräten; anderer Titel oder nicht steuerbar: Meldung, nichts startet; Einstellung aus); Aufnahmen `HO-*.png` |
| `system-notify.js` | **Mitteilungen des Systems** (P18, Port 8984; die Benachrichtigungen von Windows fängt eine Attrappe ab, `ctx.notifier`): Schalter unter dem Hauptschalter, Standard aus; aus: nichts an Windows; eingeschaltet *Windows-Einstellungen öffnen*, nur Neues und genau einmal, Wortlaut, Kennung ohne Adresse; Antippen holt das Fenster nach vorn, öffnet den Titel (auch über einer offenen Quick-Connect-Maske), gelesen und zurückgenommen; eine eines anderen Profils öffnet nichts; gelesen, *Alle entfernen* und Seerr trennen nehmen zurück; Mitteilungen aus: kein Schalter; Aufnahmen `SN-*.png` |
| `item-menu.js` | **Detailseite und Kontextmenü** (P16, Port 8986, echte Mausklicks): Menü am Mauszeiger, unter dem Plakat bei langem Drücken und Tastatur, Einträge je Stand, Schließen (Escape, Klick daneben, Mausrad, Seitenwechsel; Scrollen von selbst nicht); Aus „Weiterschauen“ entfernen, Favorit und Gesehen danach auf Startseite (ohne Neuaufbau, Stellen bleiben), Mediathek (Karte an ihrem Platz), Detailseite (Folgen, *Abspielen*) und in der Seite im Speicher; „Fortsetzen ab“, „S1 E4 Fortsetzen ab“, Staffel beim Öffnen ohne Extras, Knopfreihe *Abspielen*, *Gesehen*, *…* (kein Gesehen-Tag), Informationen; Top 10 am Plakat; Seite eines Seerr-Titels; seit 1.2.129 „Gesehen“ an einer Serie sofort an Folgen und *Abspielen*, zurück, wenn es nicht gespeichert wird; Staffeln und Folgen ohne Datei; neue und verschwundene Staffel |
| `title-collections.js` | **Kollektionen auf der Seite eines Titels** (seit 1.2.129): je eine Reihe mit den übrigen Titeln, höchstens drei Reihen und 20 Titel, die ältesten zuerst; die Überschrift öffnet die Kollektion und geht zurück, statt sie noch einmal zu stapeln; Server vor Jellyfin 12, Störung und langsame Antwort ohne Hinweis; eine späte Reihe verschiebt nichts; „Gesehen“ tauscht nur die Karte, an der Kollektion gilt es für alles darin, verspätete Antworten eingeschlossen; *Erneut versuchen*; schmal, 125 %, Englisch, kompakt; die Seite einer Kollektion nach Jahr |
| `top-ten.js` | **Top 10** (P15, Port 8987): ohne Seerr keine Seerr-Reihen, kein Hinweis, keine Anfrage, gesperrt im Editor; Banner nur Neues aus der Mediathek; Top 10 Filme und Serien (nur Mediathek, Reihenfolge der Trends, weniger als zehn ohne Ersatz), Platz nach *Als Nächstes*, Beschriftung, Maße und Ebenen, Rand im Glow-Verlauf, 80 % ohne Zeiger, Platzhalter nur beim ersten Laden, Zeitraum und *Aktuell* in den Einstellungen, ohne Glow farblos, Arbeitsspeicher; Pfeile frei über den Plakaten, Ecken in Worten (seit 1.2.129) |
| `top-ten-start.js` | **Top 10 beim Start** (U4, Port 8950): Inhalt der Ablage (keine Adresse, kein Konto), nach dem Neustart stehen beide Reihen beim ersten Aufbau ohne Platzhalter und ohne Trendabfrage, derselbe Stand bleibt unberührt, neuer Stand derselben Titel wird an seinem Platz getauscht (Rollstelle bleibt), andere Rangfolge beginnt vorn und tritt auf, nach 30 Minuten neu geladen, Seerr nicht erreichbar: Reihen bleiben; die oberste sichtbare Reihe bleibt stehen, wenn darüber Reihen gehen oder kommen (140.8); Seerr trennen und Abmelden leeren die Datei |
| `my-requests-start.js` | **„Meine Anfragen“ beim Start** (Port 8951, Seerr 8952 und 8954): nach dem Neustart steht die Reihe da, bevor Seerr auf irgendetwas geantwortet hat, mit denselben Karten; unveränderte Antwort, neuer Stand, keine Anfragen mehr, andere Sprache; Ausfall und Rückkehr (der Minutentakt bemerkt sie, Anfragen und Top 10 kommen von selbst nach); Start unterwegs, wenn die zuletzt benutzte Adresse schweigt; abgelaufene Anmeldung, auch während die Startseite steht oder Antworten unterwegs sind; fremdes Konto oder andere Nummer, während die Startseite steht, während sie lädt, in den Einstellungen und im Minutentakt; Anmeldung mit einem anderen Konto, Trennen, Umzug beider Server, Abmelden während eines Umzugs; Aufnahmen `MR-*.png` |
| `review-fixes.js` | Fehler aus der Durchsicht (Port 8997), jeder nachgestellt und behoben: Bibliothek lädt nach einer kurzen, ganz geladenen Liste (Favoriten) beim Zurückwechseln auf *Alle* weiter, auf einem sehr großen Bildschirm (Zoom 25 %) auch ohne Scrollen, ein Filter während des ersten Ladens gilt, Zurück während eines Seitenübergangs zeigt die passende Seite, der Rahmen der Oberfläche lässt beim Neuaufbau keinen Zuhörer für `route` zurück, die Suche bleibt nach geleertem Feld nicht abgeblendet |
| `startup-anim.js` | **Startanimation**: Ablauf (Umriss, Dreieck, Schriftzug, Zoom, Oberfläche blendet ein), Zeit rund 2,7 s, Überspringen per Klick und Taste, Klicks treffen die Oberfläche ab ihrem ersten Bild (auch gleich nach dem Überspringen), ruhige Fassung bei *Bewegung reduzieren*, kein Schalter und keine Vorschau in den Einstellungen, kein zweites Mal beim Neuaufbau, Warten bis das Fenster sichtbar ist, Hinweise erst danach, Bildabstände (Mock, Port 8497) |
| `home-trending.js` | Startseite: Reihe **Filme im Trend** (nur Filme, Reihenfolge, Stände, Anfragen und Details aus der Reihe, Zwischenspeicher), **ohne Seerr weder Reihe noch Hinweis** (seit 1.2.14, E8; im Editor gesperrt), ausgeblendet keine Abfrage, Verbinden/Trennen baut die Startseite neu, Fehler und abgelaufene Anmeldung ohne leere Reihe (Mock-Seerr, eigener Port 8197) |
| `limits.js` | Bitratensteuerung (Plan P21, seit 1.2.95 ohne eigene Messung): Heimnetz ohne Abfrage der Grenzen, Anfrage mit „keine Grenze“ als Zahl; über das Internet fragt die App selbst höchstens die Grenze des Servers an (Konto vor Server), „Automatisch“ ist dort genau diese Grenze und ohne Grenze unbegrenzt, der Server wird nie nach der Leitung gefragt, Qualitätsmenü mit „Automatisch · bis 8 Mbit/s“ und nur Stufen bis zur Grenze (kein Eintrag „Grenze des Servers“), Einstellung über der Grenze gilt als die Grenze, eine Einstellung außerhalb der Stufen bleibt als eigene Zeile im Menü stehen (auch nach einer anderen Wahl im Player), zuletzt bekannte Grenze, Anzeige in den Einstellungen, Technik-Info, keine Einblendung beim Start |
| `series-start.js` | „Abspielen“ einer Serie (seit 1.2.95): die Folge kommt mit ihren Mediendateien in einer Antwort („Als Nächstes“ bzw. erste Folge der ersten Staffel) und wird danach nicht noch einmal einzeln abgefragt; Fortsetzen an der gemerkten Stelle, alles gesehen beginnt von vorn; Neuladen (Qualität), die Vorschau der Wiedergabe und ein direkter Start fragen weiter frisch (die Vorschau verbraucht die bereitgehaltene Folge nicht), die bereitgehaltene Folge gilt nur einmal und nur für sich, ungültige Kennung abgelehnt |
| `playback-remote.js` | Wiedergabe unterwegs (seit 1.2.111, Port 9311): Datei knapp unter der Grenze des Servers → genau die Grenze angefragt, Direct Play; darüber → Umwandlung mit passender Auflösung (seit 1.2.120 gleich in der ersten Anfrage) und dem Grund im Protokoll; passt das Bild unter das Ziel, keine Grenze; ein zweiter Start fragt Heimnetz und Grenze nicht noch einmal ab; Zeitmarken im Protokoll der Reihe nach, das erste Bild einmal je Titel, keine Adresse und kein Titel darin; die Vorschau der Detailseite plant genauso. Seit 1.2.116: sprengt nur der Ton die Grenze (18,5 Mbit/s, Bild 10,5, Grenze 11), kommt das Bild als Kopie (Adresse für mpv, Protokoll, Tags, Detailseite), seit 1.2.117 notfalls mit Stereo; zu wenig Platz oder ein Server, der die Grenze für den Ton nicht beachtet → passende Auflösung. Seit 1.2.119: Fortsetzen im Strom des Umwandlers am Stückanfang, sonst genau. Seit 1.2.121: Stücklänge je Behälter (MKV 3 s, MP4 mindestens 12 s, neu kodiert die des Servers). Seit 1.2.124: MP4 beginnt genau, nicht am Stückanfang |
| `open-app-tick.js` | Abgleich bei offener App (seit 1.2.97, Apple 119.9, wartet echte Takte ab und läuft rund 2 min): sichtbar gleichen die Mitteilungen innerhalb von 60 s von selbst ab (Punkt am Profil), die Seiten laden dabei nicht nach (das bleibt bei der Viertelstunde); verdeckt geht über einen ganzen Takt keine Abfrage an Seerr; bei der Rückkehr sind die Mitteilungen gleich wieder aktuell |
| `open-app-refresh.js` | **Stilles Nachladen der Mediathek** (Port 8991): kein Sprung, unveränderte Karten bleiben, der Fokus auch; seit 1.2.129 scheitert oder hängt es, holt das Weiterblättern die Liste von vorn (keiner doppelt, keiner fehlt, höchstens ein Hinweis), gefilterte Listen folgen „Gesehen“ und Favorit, „Zufall“ steht fest |
| `live-refresh.js` | Meldungen des Servers (WebSocket, Port 8984): Nachladen mit Abstand, getauschte Bilder ohne Neuaufbau, unter dem Player und bei verdecktem Fenster später nachgeholt |
| `row-arrows.js` | Pfeile der Kartenreihen und Auftritt der Karten (seit 1.2.98, Apple 147.1 und 147.2, echte Mausereignisse): ohne Zeiger kein Pfeil, mit Zeiger nur der in die Richtung, in die es weitergeht; ein Klick stellt die angeschnittene Karte an den Rand der Reihe, höchstens ein Fenster weit, zurück ebenso; Doppelklick zwei Schritte; bis ans Ende stand jede Karte einmal ganz im Bild, dort ist der Pfeil fort und nimmt keinen Klick an; „Bewegung reduzieren“ ohne Gleiten; Besetzung mit denselben Pfeilen mittig auf dem Foto, ohne Pfeil, wenn sie ins Fenster passt; Staffel-Reiter (seit 1.2.110, eine Serie mit 24 Staffeln): kleinere Pfeile im Seitenrand, der gewählte Reiter ganz im Bild nach dem Öffnen einer späten Staffel, nach der Wahl eines angeschnittenen und nach einer neuen Fensterbreite, keine Pfeile in der Kompakt- und der TV-Form; `--rise-step` 35 ms bei 1280 Breite und 28 ms bei 1900 (eigener Port 8948) |
| `tab-focus.js` | Tabulatortaste (seit 1.2.128, echte Tasten): was den Fokus bekommt, steht ganz im Bild. Jede Karte einer langen Reihe vor und zurück, geblättert an Kartenkanten statt bei jeder Karte gerückt, die Reihe samt Überschrift unter der Kopfleiste; ein Klick oder ein Fokus, den die App selbst setzt, bewegt nichts; Staffel-Reiter frei von den Pfeilen; Mediathek und Einstellungen in einem kleinen Fenster (920 × 620); Mitteilungen mit den Pfeiltasten; keine Fläche, die nicht rollen darf, verschiebt ihren Inhalt |
| `focus-ring.js` | Fokusring (seit 1.2.128): jedes Bedienelement aller Seiten, aller Bereiche der Einstellungen und der Verwaltung, der Menüs und Fenster, der Kapsel „Auf diesem Gerät fortsetzen“ und der Steuerung des Players bekommt den Fokus wie von der Tastatur; gemessen wird, ob rundherum Platz für seinen Ring ist oder ob eine Fläche, die rollt oder abschneidet, ihn kappt; nichts Unsichtbares nimmt den Fokus an |
| `autostart.js` | Minimierter Start mit `--autostart`, Einstellungen in der Entwicklung (Registry bleibt unberührt) |
| `player-close.js` | Nach dem Schließen des Players (seit 1.2.36): Start- und Serienseite bleiben stehen (dieselbe Ansicht, keine Platzhalter, kein Einblenden, Scrollposition bleibt), auch wenn der Server die Stelle erst nach 4 s bestätigt („closed“ und „reported“); der neue Stand ist trotzdem da (Film in „Weiterschauen“, Fortschritt der Folge) |
| `movie-parts.js` | **Filme aus mehreren Teilen und Fassungen** (seit 1.2.48): Teile auf der Detailseite und im Player, von selbst weiter zum nächsten, Fassung wechseln an derselben Stelle; „Gesehen“ und *Aus „Weiterschauen“ entfernen* gelten für alle Teile (seit 1.2.129) |
| `play-curtain.js` | Klick auf *Abspielen* mit dem **echten** mpv (ohne `JC_FAKE_MPV`): Die Oberfläche ist in höchstens 250 ms schwarz und vor dem mpv-Fenster, nach dem Schließen wieder sichtbar (kein hängender Vorhang, keine Klicksperre), zweiter Klick ebenso. Misst ohne Bildschirmzugriff (Seitenaufnahme und Fensterliste), läuft also auch ohne angemeldete Sitzung |
| `pause-screen.js` | Pausenbildschirm im Player (fake mpv): erscheint nach der eingestellten Wartezeit, Logo/Titel, Folge, Angaben, Beschreibung, Fortschritt und „Endet um“ stimmen, Maus/Taste/Rad blenden aus (Maus ohne Bewegung nicht), Weiter-Knopf und Leertaste, kein Erscheinen bei Menü/Info, drei Fenstergrößen ohne Überlappung, Rückfall ohne Logo, Spoilerschutz, abgeschaltet, 3 s; Aufnahmen mit Ersatz-Video |
| `play-handover.js` | Klick auf *Abspielen*, während der Trailer läuft (Detailseite im freien Blick, Banner; fake mpv; braucht Internet): Bild für Bild in der Seite gemessen, dass sich Trailer-Ebene und Klassen erst ändern, wenn der Vorhang zu ist, und dass der Trailer danach aufgeräumt wird |
| `update.js` | Updater durch die Oberfläche: Quelle weder zu sehen noch zu ändern (auch nicht über die Schnittstelle), Quelle nicht erreichbar; Glaskapsel oben rechts (Glas, Höhe und Lage wie die Leiste in der Mitte, sonst keine Meldung, ein echter Klick am Rand führt zu *Info*, bleibt bei einer neuen Suche und nach dem Neuaufbau der Oberfläche, neun Fensterbreiten in beiden Sprachen mit und ohne *Läuft gerade*), Laden mit Fortschritt und Abbruch, Installieren (gesperrt während der Wiedergabe, sonst mit `--updated /S --force-run`), automatische Prüfung findet die nächste Version; mit zusätzlichem Startargument `--updated` auch der Hinweis nach dem Update |
| `perf-library.js` | Kennzahlen für große Bibliotheken (`PERF_N`, `PERF_LABEL`), zum Vergleich vor und nach Änderungen |
| `real.js` | Ablauf mit dem **echten** mpv (Einbetten, Sichtbarkeit per Pixelmessung, Seek, Vollbild mit 2 Einheiten Rand); ohne `JC_FAKE_MPV` starten. Die vier Pixelmessungen brauchen Zugriff auf den Bildschirm, sonst `SKIP` |

`test/fake-mpv.js` lässt sich per Umgebung steuern, etwa `FAKE_NO_AO=1` (Tonausgabe nicht zu öffnen), `FAKE_FAIL_DIRECT=1` (Direct Play scheitert), `FAKE_LOAD_MS` und `FAKE_PICTURE_MS` (bis die Datei offen ist, bis zum ersten Bild), `FAKE_DEVICE_CHANNELS`, `FAKE_TRACKS` (Spuren je Datei), `FAKE_NO_DECODER` (Formate, die mpv nicht lesen kann); die Liste steht im Kopf der Datei.

## Aufbau

| Pfad | Inhalt |
| --- | --- |
| `src/main/` | Hauptprozess: Jellyfin-API (`jellyfin.js`), Direct-Play-Profil (`profile.js`), mpv-Steuerung (`mpv.js`, `mpv-args.js`), Player-Sitzung (`player.js`), Nebenfragen der Wiedergabe, die noch einmal gestellt werden, bis der Server antwortet (`ask-again.js`), Spuren nach dem, was im Strom steckt, und ihre Namen (`player-tracks.js`), Netzzugriffe samt selbst signierter Zertifikate (`net-fetch.js`), die Zertifikate für mpv (`certificates.js`), Ausgabegerät und Kanäle (`audio-output.js`), Selbst-Aktualisierung (`updater.js`), Angaben für den Pausenbildschirm (`pause-info.js`), Folgenliste des Players (`episode-list.js`), Lage des Overlays im Vollbild (`fullscreen-bounds.js`), Konfiguration (`config.js`), Bildspeicher des App-Protokolls (`image-cache.js`), Discord Rich Presence (`discord-ipc.js`, `discord-presence.js`), Übertragen auf Chromecast (`google-cast*.js`) |
| `src/renderer/` | Oberfläche (Vanilla-JS-Module, `css/app.css`); die Einstellungen je Bereich in `js/views/*-settings.js`, ihre Bausteine in `settings-parts.js` |
| `src/player/` | Overlay-Fenster über dem mpv-Video |
| `src/shared/glow.js` | Ambient Glow: Farben, Verläufe, Bereiche, Standard, tolerantes Lesen, Ändern (`set.*`), die eine Lesestelle `resolve`, Begrenzung eigener Farben, Glockenabfall, Reichweite, CSS der zwei Scheine |
| `src/shared/card-corner.js` | Ecke einer Karte: Haken, Zahl der ungesehenen, Ring eines angefangenen Titels (nur Plakate und Top 10) oder nichts; Fortschritt aus `PlayedPercentage` (Balken und Ring) |
| `src/shared/media-tags.js` | Tags: welche ein Titel bekommt, in welcher Reihenfolge (Karten, Detailseite) und ihre fest gerechneten Farben (Fläche, Kontur, Schrift, Schein); Baustein zum Zeichnen `src/renderer/js/tags.js` |
| `src/shared/media.js` | Auswertung von HDR/Dolby Vision/Atmos (Hauptprozess und Oberfläche); Erkennung wie in der Apple-App (`premiumAudio`): Atmos nur auf TrueHD/E-AC-3 und DTS:X nur auf DTS, jeweils mit Nachweis (`AudioSpatialFormat` oder Profil, nie der Name der Spur), `DOVIInvalid` ist kein Dolby Vision, DTS-HD MA nur bei `MA` als Wort oder „Master Audio“, dazu LPCM und ALAC |
| `src/shared/seerr-state.js` | Stände bei Seerr nach Seerr 3.5.1 (6 gesperrt, 7 gelöscht): anfragbar nur ohne Stand und gelöscht, nie gesperrt (`isRequestable`, `isTaken`, `isPresent`); bis 1.1.6 waren 6 und 7 vertauscht; seit 1.2.5 auch der Stand von Anfrage und Titel (`requestOf`, `titleState`, Staffel-Anfragen), Bezeichnungen DE/EN, Art des Tags und die Rechte (`canRequest`, `canManageRequests`, `canViewAllRequests`) wie `SeerrMediaState.swift` |
| `src/shared/jellyfin.js`, `seerr.js`, `config-core.js`, `backend.js` | Clients, Konfiguration und die Rückseite der Oberfläche ohne Electron-Abhängigkeit; gemeinsam für Hauptprozess, Tests und `src/web` (siehe „Gemeinsamer Kern und Web-Fassung“) |
| `src/shared/http.js`, `app-language.js` | Eine Frist für die ganze Antwort, Weiterleitungen, Gründe einer gescheiterten Verbindung und der Stand einer Antwort als Satz; Meldungen in der Sprache der Oberfläche (`text(de, en)`) |
| `src/web/`, `tools/build-web.js`, `mobile/` | Oberfläche ohne Electron (`jc-web.js`), Baustein für den Ordner `www/` (mit `--host` samt Hülle), die frühere Android-App (Capacitor, bis 1.2.37) |
| `android/`, `tools/test-android.ps1` | Die Android-App (nativ, Kotlin und Jetpack Compose; seit 1.2.38 die veröffentlichte Fassung, „Jellycloud Next“ ist ihre Testfassung daneben) und ihr Vollbild-Player `android/player`, den auch die frühere Capacitor-App benutzt; Werkzeuge in `%LOCALAPPDATA%\jc-android`; Tests gegen den Mock-Server, Bildaufnahmen ohne Gerät (`android/README.md`) |
| `src/shared/home-rows.js` | Regeln für die angepasste Startseite (Grenzen, Standardreihenfolge wie die Apple-App, neue Reihen hinter ihrem Vorgänger, ausgeblendete Reihen, Seerr-Reihen); gemeinsam für Hauptprozess und Oberfläche |
| `src/shared/format.js` | Schreibweisen der Angabenzeilen: Laufzeit („2 Std. 10 Min.“), Uhrzeit, Staffeln („Staffeln 1–3, 5“), Bewertung, Folgen („S2 · E5 · Titel“), Art; DE/EN, eine Stelle für alle Ansichten und den Player (Vorlage `Format.swift`) |
| `tools/` | Mock-Server, Icon-Generator, Screenshot-Szenarien; `self-signed.js` erzeugt für die Tests ein selbst signiertes Zertifikat (kein Schlüssel im Projekt) |
| `test/` | Tests und `fake-mpv.js` (simuliert mpv per JSON-IPC) |

Das Token verlässt den Hauptprozess nie: Die Oberfläche lädt Bilder über das Protokoll `jellycloud://`, mpv bekommt es als
HTTP-Header.

**Die Anmeldung geht nur an den eigenen Server (seit 1.2.132 und 1.2.135, wie in der Apple-App):** gleiches Schema, gleicher Rechner, gleicher Anschluss.
- **Umleitungen (Windows):** keine Anfrage folgt einer von https auf http, und keine an Jellyfin oder Seerr einer zu einem anderen Rechner oder Anschluss (`staysHome` in
  `net-fetch.js`; erlaubt bleibt derselbe Rechner, der jetzt https verlangt). Wer gefragt hat, bekommt die Antwort 3xx. Bis dahin schickte Chromium das Token an jedes Ziel mit,
  bei 307 und 308 auch das Kennwort der Anmeldung (gemessen). Ist der Server umgezogen, findet ihn die App ohne Anmeldung (`locate` in `http.js`), vergleicht seine Kennung und
  geht erst dann mit ihr dorthin (`moveOn` in `backend.js`); den angefangenen Aufruf, auch *Abspielen*, schickt sie dort noch einmal (`askServer` in `connection.js`), und
  Abmelden beendet die Sitzung am Ziel. Während einer Wiedergabe bleibt die Adresse, wie sie ist.
- **Seerr** nennt ohne Anmeldung keine Kennung. Seine Sitzung geht deshalb nur an denselben Rechner mit (`sameHost` in `server-addresses.js`: von http auf https oder an einen
  anderen Anschluss, wie die Cookies eines Browsers). Führt die Adresse zu einem anderen Rechner, nennen die Einstellungen das Ziel, und man meldet sich dort neu an.
- **Adressen, die der Server nennt:** Bilder und Vorschaubilder baut die App selbst aus der Adresse des Servers. Ein Strom außerhalb des Servers läuft nicht, ein Untertitel dort
  fehlt. Eine `.strm`, die auf eine Liste im Netz zeigt (HLS, DASH), öffnet nur der Server (`isList` in `profile.js`): mpv schickte das Token an jede Adresse darin (gemessen).
  Weil mpv eine Liste am Inhalt erkennt, folgt es ihr nur beim Strom des Umwandlers (`access-references` in `mpv.js`): eine `Film.mkv`, in der in Wahrheit eine Liste steht, läuft
  nicht direkt, und ein solcher Untertitel fehlt, auch neben dem Strom des Umwandlers. Was der Server für Matroska hält, liest mpv nur so (`demuxer=mkv`): dort sind Verweise Kapitel
  mit eigener Reihenfolge, und die gelten. Die Listen von Jellyfin selbst nennen nur eigene Stücke.
- **mpv** schickt das Token an kein Ziel einer Umleitung: einer einzelnen Datei folgt es ohne, der Liste des Umwandlers gar nicht (an ihre Stücke ginge es mit). Der **Steuerkanal**
  folgt keiner.
- **Android** folgt mit einer Anmeldung keiner Umleitung (Strom: nur innerhalb von http bzw. https, ohne Anmeldung an einem fremden Ziel) und gibt sie im Player nur Adressen des
  eigenen Servers mit, auch bei denen, die eine Liste nennt (`OwnServer.java`). Umzug, Seerr und Abmelden wie unter Windows (`SeerrHub.kt`, `endSession` in `AppModel.kt`).

Drag and Drop: Aus der Oberfläche lässt sich nichts herausziehen (Links, Bilder, Karten haben kein Ziehbild) und nichts darauf ablegen (eine Datei oder ein Link im Fenster tut nichts). Das sichern `src/renderer/js/no-drag.js`
(`dragstart`, `dragover`, `drop`; Eingabefelder sind ausgenommen, dort bleibt Text ziehen normal) und `-webkit-user-drag: none` in `app.css` und `player.css`; das Overlay-Fenster des Players nutzt dasselbe Modul. Das Szenario
`ui.js` prüft es mit.

## Backup

`tools\backup.ps1` spiegelt den Projektordner per robocopy (`/MIR`) nach `C:\Users\WIN-KI\OpenCloud\Persönlich\Jellyfin Client` (Cloud-Ordner). Mit `-DryRun` zeigt es nur an, was passieren würde. Nicht gesichert wird
`dist\win-unpacked` (rund 480 MB, ändert sich bei jedem Bau, aus dem Quellcode neu erzeugbar); alles andere inklusive `node_modules` und dem aktuellen Installer schon. Weil gespiegelt wird, verschwindet im Backup,
was im Projekt gelöscht wurde (zum Beispiel alte Installer). Aufruf: `powershell -NoProfile -ExecutionPolicy Bypass -File tools\backup.ps1`.

## Robustheit (Durchsicht)

Aus einer Durchsicht des Codes, jeweils mit Test (`test/` bzw. `tools/shots/review-fixes.js`):

- **Defekte `config.json`:** Ist die Datei nicht lesbar (von Hand bearbeitet, beschädigt), startet die App mit Standardwerten, sichert die alte Datei aber vorher als `config.json.corrupt` im Datenordner. Früher überschrieben die Standardwerte sie sofort, Server, Anmeldungen
  und Einstellungen waren weg. Beim Speichern weicht die App auf direktes Schreiben aus, wenn das Umbenennen der Zwischendatei scheitert (Virenscanner hält die Datei offen, EPERM/EBUSY); die Fensterposition wird aus dem Zeitgeber heraus nie mehr mit einem Absturzfenster quittiert.
- **Bildspeicher** (`src/main/image-cache.js`): Verdrängt das am längsten *nicht benutzte* Bild (vorher das älteste abgelegte), zählt ein zweimal abgelegtes Bild einmal (zwei gleichzeitige Anfragen nach demselben Poster ließen die Summe wachsen, der Speicher räumte zu früh), und gleichzeitige
  Anfragen nach demselben Bild laden es nur einmal vom Server. Eine kaputte `jellycloud://`-Adresse (abgeschnittene Prozent-Kodierung) wird mit 400 beantwortet statt mit einem Fehler im Protokoll.
- **Abmelden** wartet bei nicht erreichbarem Server höchstens 4 s (vorher 20 s Stillstand); lokal wird ohnehin abgemeldet.
- **Bibliothek:** Nach einer kurzen, ganz geladenen Liste (zum Beispiel *Favoriten*) lud *Alle* nur die erste Seite, weil der Beobachter fürs Nachladen abgeschaltet blieb. Er wird jetzt nach jeder Seite neu angelegt, auch das behebt den Stillstand auf sehr großen Bildschirmen, auf denen
  die erste Seite die Fläche nicht füllt. Ein Filter oder eine Sortierung, die während des ersten Ladens gewählt wird, gilt jetzt sofort (die veraltete Antwort wird verworfen). Eine leere Seite beendet die Liste, auch wenn der Server mehr verspricht.
- **Seitenwechsel:** Drückt man *Zurück* gleich nach dem Klick auf ein Poster (Übergang zur Detailseite), zeigt die App nicht mehr die Detailseite zur Adresse der Startseite (`router.js`, Nummer der jüngsten Navigation).
- **Kopfleiste:** Jeder Neuaufbau (Anmeldung, Sprache, Strg+Umschalt+R, Seerr verbinden) ließ einen Zuhörer für `route` und die ganze alte Kopfleiste im Speicher zurück; sie werden jetzt abgeräumt.
- **Suche:** Wird das Feld geleert, bevor die Antwort kommt, bleibt der Hinweis nicht mehr abgeblendet.
- **Hover (0.0.49):** Knöpfe, Optionen, Reiter, Themenkacheln, Seitenleiste und die Knöpfe des Players hoben sich beim Zeigen um 1 bis 2 Bildpunkte an. Stand die Maus in der letzten Bildpunktzeile, lag sie danach außerhalb: der Hover fiel weg, das Element sank zurück, bekam ihn wieder und **zitterte**; ein Klick ganz am Rand ging
  sogar **verloren**, weil das Drücken den Knopf verkleinert (im Test 3 von 6 Klicks). Jetzt hält ein unsichtbarer Streifen in Richtung der Bewegung die Trefferfläche unter der Maus (`::before` in `app.css` und `player.css`), das Aussehen ist gleich. Bei *Bewegung reduzieren* (System) entfällt die Hebung. Der Knopf *Intro überspringen*
  im Player hob sich nie an, weil seine Eingangsanimation (`both`) den Endwert festhielt (jetzt `backwards`). In Menüs wandert der Fokus mit der Maus: mit der Tastatur geöffnet leuchteten sonst der erste Eintrag und der unter der Maus zugleich. Nicht prüfbar mit simulierten Mausereignissen: ein Hover, der an der Ziehfläche der
  Titelzeile hängen bleiben könnte (bekanntes Verhalten von Electron bei `-webkit-app-region: drag`).
- **Hover ohne Bewegung (seit 1.2.33):** Die Hebung beim Zeigen ist für alle Bedienelemente der Oberfläche entfallen (Knöpfe, Auswahlfelder, Reiter, Optionen,
  Themenkacheln, Marke, Seitenleiste der Einstellungen); sie werden nur heller, wie `hoverEffect(.highlight)` der Apple-App. Heben gilt nur noch für Karten
  (`.lift`), beim Link „Alle“ einer Reihe ruckt nur der Pfeil. Die Seitenleiste der Einstellungen bekam beim Zeigen vorher fast den Look des gewählten Eintrags
  (Glas mit Lichtkante, als harter Sprung, weil sich ein Verlauf nicht überblenden lässt) und rutschte 2 px; jetzt eine ruhige Fläche. Die unsichtbaren
  Streifen gegen das Zittern sind damit überflüssig (die Trefferfläche bleibt fürs Drücken); das Flackern am Banner-Knopf „Fortsetzen“ (`hover-audit.js`,
  seit 1.2.31) ist weg. Dazu in den Einstellungen eine Höhe für alle Bedienelemente einer Zeile (36 px; vorher 48 px hohe Felder neben 34 px hohen Knöpfen),
  „Name in Discord“ mit „Servername“ in einer Zeile, eigene Umriss-Symbole für *Wiedergabe* (Play im Rechteck) und *Discord* (Controller statt des
  Monitors von *Bild & HDR*). Durchsicht mit `tools/shots/settings-hover-look.js` (Ruhe und Hover jeder Art von Bedienelement als Bild, Stilunterschiede im Protokoll).
- **Problem melden:** Schließt man das Fenster, während gesendet wird, und es scheitert, erscheint der Fehler als Hinweis (früher stand er im unsichtbaren Fenster).

Nicht geändert, aber gut zu wissen: Der Installer ist **nicht signiert** (die Prüfsumme in `latest.json` kommt aus derselben GitHub-Quelle, sie schützt vor beschädigten Downloads, nicht vor einem manipulierten Repo).

### Durchsicht 1.2.127

Die ganze Windows-App Datei für Datei gelesen und bedient. Die wichtigsten Änderungen:

- **Player:** ein Weg für jeden Fehler (Fehlerbild mit dem Grund und *Schließen*; der Strom und seine Umsetzung enden auch dann, wenn beim Laden geschlossen wird), ein Weg
  zum Wechseln der Folge, Spuren und ihre Namen nach dem, was wirklich im Strom steckt, externe Untertitel laden nebenher (wer solange „Aus“ wählt, bekommt sie nicht
  mehr), der Bildschirm bleibt nur während der Wiedergabe wach, Lautstärke hebt Stumm auf, der Kapitel-Knopf steht von Anfang an da.
- **Verbindung:** eine Frist für die ganze Antwort statt nur für ihren Anfang, Weiterleitungen, zweite Adresse auch bei 502–504 und 520–530, Meldungen in der Sprache der
  Oberfläche mit dem Wortlaut der Apple-App.
- **Seiten:** scheitert ein Teil, bleibt der Rest stehen, und der gescheiterte Teil lässt sich einzeln neu laden; Lage, Fokus und Staffel überstehen Neuladen und Zurück;
  nach mehr als 20 s Abwesenheit laden die Seiten bei der Rückkehr still nach; jede Bibliothek mit Filmen oder Serien hat ihre Reihe, auch eine gemischte.
- **Listen** verlangen vom Server je Titel nur noch Breite und Höhe statt aller Ton- und Untertitelspuren (`LIST_FIELDS`): die Karte zeigt ohnehin nur *4K* oder *HD*.
- **Darstellung:** Schein und Ziffer der Top 10 aus derselben Schrift, Staffelreiter laufen aus statt abzubrechen, Menüs der Seiten mit Symbolen, Zahlen in der
  Schreibweise der Sprache („1,5×“).

### Durchsicht 1.2.128

Dasselbe für die Android-App (Handy, Tablet, Fernseher), danach eine Gegenprüfung beider Apps. Die wichtigsten Änderungen an der Android-App:

- **Seiten:** eine Seite lädt in ihrem eigenen Bereich (`loadInStack`): Drehen, Reiterwechsel und eine Unterseite darüber brechen nichts mehr ab; scheitert ein Teil,
  bleibt der Rest stehen, und der gescheiterte Teil lässt sich einzeln neu laden; nach mehr als 20 s Abwesenheit wird bei der Rückkehr still nachgeladen; ein Tipp auf den
  aktiven Reiter rollt nach oben.
- **Verbindung und Anmeldung:** reißt eine Antwort mittendrin ab, ist das ein Verbindungsfehler wie jeder andere (daran konnte die App abstürzen); nach einer
  abgelaufenen Anmeldung bleibt das Profil mit eigenem Namen, zweiter Adresse, Seerr und Mitteilungen erhalten; beim Ändern der Serveradresse geht die Anmeldung erst
  hinaus, wenn es derselbe Server ist; *Profil hinzufügen* mit vier Profilen sagt, warum es nicht geht, statt nichts zu tun.
- **Player:** der Film beginnt, sobald der Plan steht, Abschnitte, nächste Folge und Teile kommen nach; bei einem Netzfehler setzt er bis zu dreimal an derselben
  Stelle neu an (nach 1, 3 und 6 s, höchstens eine Minute lang), statt sich gleich zu schließen; werden die Kopfhörer abgezogen oder kommt ein Anruf, hält er an; eine
  gehaltene Pfeiltaste ergibt einen Sprung ans Ziel statt vieler; OK drückt *Intro überspringen* auch bei ausgeblendeter Steuerung; in der Pause bleibt der Bildschirm
  höchstens 5 Minuten an. HDR auf einem Gerät ohne HDR rechnet das Gerät
  selbst um: das heißt jetzt auch im Player *Direct Stream*, nicht *Transcoding*. Scheitert ein Wechsel der Spur oder Qualität, läuft der alte Strom auch dann weiter,
  wenn der Server ihn erst nach einem Fehler wieder herausgibt.
- **Anfragen:** Grund, wenn eine Anfrage nicht geht, und das verbleibende Kontingent; *Weitere Staffeln anfragen* auch im Menü einer Serie der eigenen Bibliothek; eine
  Anfrage geht nur einmal hinaus; die Listen laden vollständig und von selbst neu.
- **Einstellungen und Rückfragen:** eine Form für alle Rückfragen (`ConfirmDialog`, `NoticeDialog`) und Blätter (`AppSheet`); *Abmelden* im Profilmenü fragt nach; auf dem
  Fernseher lässt sich ein Regler mit hoch und runter verlassen; ein langes Protokoll wird als Datei geteilt.
- **Listen** verlangen wie unter Windows nur noch Breite und Höhe je Titel.
- **Darstellung:** Kopfzeilen aller Seiten auf derselben Höhe; im Querformat hält der Inhalt Abstand zu Kamera und Systemleiste; *Läuft gerade* mit einer Karte je Stream;
  Titel enden mit „…“ statt mitten im Wort. Banner und Titelbilder stehen oben klar bis an den Rand (vorher lagen immer ein Schein und ein dunkler Streifen darüber); rollt
  eine Seite, läuft ihr Inhalt unter der Kopfzeile weich aus (`SoftEdges.kt`) oder tritt hinter Uhr und Knöpfen zurück. Der Punkt für ungelesene Mitteilungen sitzt auf dem
  Rand des Profilbilds.
- **Drehen:** offene Rückfragen, eine angefangene Meldung, die Staffelwahl, der Farbwähler, aufgeklappte Texte und der Code von Quick Connect überstehen Drehen und
  Reiterwechsel, die Anmeldeseite auch das Passwort (nur im Speicher, nie im gesicherten Zustand).
- **Seite verlassen:** Favorit, *Gesehen*, Anfragen, Antworten und Meldungen laufen zu Ende; scheitert eine, sagt es ein Hinweis mit dem Grund.
- **Fernseher:** der Fokus bleibt, wenn ein Knopf gesperrt wird oder eine Reihe verschwindet (dann nimmt ihn die Reihe an ihrer Stelle), Einstellungen und *Gemeldete
  Probleme* merken sich die Zeile, eine verdeckte Seite nimmt keinen Fokus an; die Anmeldung steht zweispaltig ganz auf dem Bildschirm; in Eingabefeldern steht die
  Marke hinter dem Text (vorher davor: Löschen tat nichts). Im Player liegt der Fokus nach dem Einblenden und nach *Intro überspringen* auf *Abspielen* (vorher auf
  *Zurück*: das nächste OK schloss den Player); Menüs zeigen alle Zeilen, und die Schrift der Seite scheint nicht mehr durch sie.
- **Kleine Bildschirme und große Schrift:** quer öffnet die Detailseite mit *Abspielen* im Bild (vorher war nur der leere obere Teil des Bildes zu sehen); der
  aufgeklappte Stapel *Neu verfügbar* rollt bis zu *Alle schließen*; Kopfzeilen, Segmente, Einstellungen, Informationen und die Titel auf Kacheln ohne Bild werden
  kleiner oder brechen sauber um, statt mitten im Wort zu enden; im Player steht *Intro überspringen* über *Nächste Folge* statt darauf, und der Bildschirm *Nächste Folge*
  lässt zuerst die Beschreibung, dann die zweite Zeile des Titels weg, statt *Ausblenden* oder die Frist abzuschneiden.

Aus der Gegenprüfung, beide Apps:

- **Wiedergabe:** Abschnitte, nächste Folge und Teile eines Films (unter Windows auch die Folgenliste) fragt der Player nach 3, 10 und 30 s noch einmal, dann jede Minute.
  Den Plan eines Wechsels im laufenden Player (nächste Folge, Teil, Spur, Fassung, Qualität) wiederholt er bei einem reinen Verbindungsfehler nach 1, 3 und 6 s; der erste Start
  meldet den Fehler gleich. Scheiterte bis 1.2.127 eine einzige dieser Anfragen, fehlten *Nächste Folge* und *Intro überspringen* für den ganzen Titel, und ein Film aus
  mehreren Teilen galt als einteilig. Ein Wechsel von Spur oder Qualität beginnt dort, wo der alte Strom steht, samt gesammeltem Sprung; lehnt der Server ihn ab, läuft der
  alte weiter, und ein Hinweis nennt den Grund. Folgen ohne Datei werden übersprungen.
- **Spurwahl:** Kommentar, Hörfilmfassung und Untertitel für Hörgeschädigte wählt die Automatik nur noch, wenn die eingestellte Sprache nichts anderes hat (bei *Vorgabe
  des Servers* gilt weiter dessen Wahl).
- **Unterwegs mit abgelaufener Anmeldung:** die App bittet um die neue Anmeldung an der Adresse, die gerade antwortet (Server und Seerr); vorher hieß es „nicht erreichbar“.
  Wird eine Adresse geändert, geht das Token erst hinaus, wenn dort derselbe Server antwortet. Wechselt das Netz während der Wiedergabe, prüft die App gleich nach dem
  Schließen, welche Adresse jetzt gilt. Ein abgelaufenes Profil lässt sich auch bei vier Profilen erneuern, Platz für ein neues schafft man schon auf der Anmeldeseite.
- **Abgelaufene Anmeldung bei Seerr:** Seerr lehnt eine Anfrage ohne gültige Sitzung genauso ab wie eine ohne Berechtigung (403). Die Apps fragen deshalb nach, ob die Sitzung
  noch gilt (`/auth/me`), und nennen die abgelaufene Anmeldung überall beim Namen; vorher stand dort „keine Berechtigung“.
- **Stand:** eine Anfrage zeigt überall denselben, auch nach dem Zurück; Listen, Top 10 und Treffer des einen Profils stehen nie beim anderen.
- **Texte:** Deutsch und Englisch im Wortlaut der Apple-App, überall dieselbe Schreibweise; ein Ausfall heißt auf jeder Seite gleich.
- **Darstellung:** in Titeln und kurzen Meldungen bleibt kein einzelnes Wort mehr in der letzten Zeile; Listen, die in einer Karte rollen, laufen am Rand weich aus.

Nur Windows:

- **Bedienung:** die Tabulatortaste zeigt angeschnittene Karten ganz, Zurück gibt der Karte den Fokus wieder, die Anmeldung passt in jede Fenstergröße, *Startseite zurücksetzen*
  fragt nach, das Entfernen eines Profils und das Abmelden zeigen, dass sie laufen. In *Einstellungen* und *Verwaltung* stehen Titel und Leiste still; im niedrigen
  Fenster rollt die Leiste für sich, alle Bereiche bleiben erreichbar. Ein Untermenü öffnet auf derselben Seite seines Knopfes wie das Menü davor, und jedes Menü wächst
  aus der Ecke an seinem Knopf.
- **Player:** die Knöpfe des Systemfensters scheinen nicht mehr durch, und nach einem Absturz von mpv gehen auch Fensterknöpfe und Vollbild (vorher nur *Schließen*). Sprünge
  während des Ladens gelten; endet ein Titel mitten in einem Wechsel, folgt trotzdem der nächste Teil oder die nächste Folge; Folgen ohne Datei stehen nicht in der
  Folgenliste. In kleinen Fenstern stehen
  Format und Art einer Spur neben ihrem Namen (vorher fielen sie weg, und mehrere Spuren derselben Sprache waren nicht zu unterscheiden). Kurze Netzabbrüche überbrückt
  er, mpv nimmt dieselben Zertifikate an wie die App, und nach einem Sprung zeigt ein Kreisel, dass das Bild noch kommt (siehe *Kurze Netzabbrüche* und *Zertifikate für mpv*).
  Vor und zurück springt er genau so weit wie eingestellt statt bis zum nächsten Schlüsselbild (siehe *Genaue Sprünge*).
  Ein Sprung, während der Server weg ist, gilt nicht mehr als Ende der Folge. *Kapitel* öffnet beim laufenden, kurze Meldungen stehen über offenen Menüs, und *Intro
  überspringen* scheint nicht durch sie; der Pausenbildschirm schneidet in niedrigen Fenstern keine Zeile mehr an. Die Technik-Info nennt Codec und Kanäle der laufenden
  Tonspur (vorher die der Standardspur), und im Fehlerbild öffnen die Tasten der verschwundenen Leiste nichts mehr.
- **Schrift über Bildern:** Menüs, Technik-Info, Zeiten und Kopfzeile des Players sind auch vor hellen Szenen lesbar. Über einem laufenden Trailer stehen die Angaben heller
  und nicht mehr in einem dunklen Kasten, die Detailseite ist links nicht mehr dunkler als rechts, und die Verläufe enden ohne sichtbare Kante.
- **Fokusrahmen:** er ist überall ganz zu sehen, auch an Karten, Reitern und Feldern am Rand (`focus-ring.js` misst jeden).
- **Startseite und Seerr:** scheitert beim ersten Laden ein Teil der Startseite, steht der Fehler da statt „Noch nichts da“, oder die fehlenden Reihen kommen nach 30 s
  nach; Seiten von Seerr sehen nach einem Ausfall beim Zurück wieder nach. Fällt Seerr nur kurz aus, bleibt auf der Seite eines gemeldeten Problems das
  Menü vollständig, und eine Antwort erscheint gleich im Verlauf.
- **Hinweise und Fehler:** kurze Hinweise verdecken weder *Auf diesem Gerät fortsetzen* noch das Antwortfeld einer Meldung; scheitert das Speichern der Metadaten, rollt
  das Fenster zum Grund; bei der Suche steht derselbe Fehler nicht mehr zweimal da; der Lautstärkeregler am Trailer bleibt offen, solange die Tastatur ihn bedient.
- **Stylesheets:** Angaben, die eine spätere Regel mit demselben Auswähler ohnehin überschrieb, sind weg (mit dem CSS-Leser von Chromium verglichen: kein Endwert ist anders).

### Durchsicht 1.2.129

Zwei Listen aus der Durchsicht der Apple-App (24 und 18 Punkte) an beiden Apps nachgesehen und behoben, was dort zutraf; dazu eigene Funde und sechs Wünsche. Beide Apps:

- **Sprache und Untertitel gehen mit** (`src/shared/track-wish.js`, `TrackWish.kt`): was in einer Folge gewählt ist, gilt auch in der nächsten, im nächsten Teil eines Films und in einer anderen
  Fassung desselben Titels, siehe *Sprache und Untertitel in der nächsten Folge*.
- **„Läuft auf …“** steht auf der ersten Seite von *Start*, *Filme*, *Serien* und *Anfragen* und bleibt beim Wechsel zwischen ihnen stehen, siehe *Auf diesem Gerät fortsetzen*.
- **Update:** ein gefundenes Update steht oben rechts in einer eigenen Glaskapsel: *Update verfügbar*, darunter die Version, beim Laden der Stand. Unter Windows sitzt sie rechts in der oberen Leiste, auf
  Handy und Tablet neben dem Profilbild der Startseite, am Fernseher rechts in seiner oberen Leiste; ist kein Platz, bleibt das runde Symbol. Der Hinweis unten, der Punkt am Profilbild und die Zeile im
  Profilmenü sind dafür weg. Unter Android vergisst eine Suche ohne Antwort das gefundene Update nicht mehr.
- **Kollektionen des Titels** stehen auf der Seite eines Films oder einer Serie, und die **Symbole** kommen in der ganzen App aus einem Satz mit denen der Einstellungen (beides siehe oben).
- **Profile und Adressen:** ein Profil gehört zu Server und Benutzer. Meldest du dich unter einer anderen Adresse desselben Servers an, entsteht kein zweites Profil: sie wird zur externen Adresse des
  vorhandenen. Leitet eine gespeicherte Adresse inzwischen auf https um, ersetzt die App sie von selbst, bei Jellyfin und bei Seerr; Name, Seerr, Reihen, Filter und Mitteilungen ziehen mit. Umleitungen von
  https auf http folgt sie nie.
- **Abgelaufene Anmeldung:** ein 401 allein beendet sie nicht mehr. Die App fragt erst `/Users/Me` und dann die Kennung des Servers ohne Token: gilt die Anmeldung noch, nennt sie nur den Grund („keine
  Berechtigung“); antwortet dort ein anderer Server oder eine Anmeldeseite davor (fremdes WLAN mit derselben Adresse), versucht sie die zweite Adresse und sagt sonst *Hier antwortet ein anderer Server*, das
  Profil bleibt angemeldet. Ist sie wirklich abgelaufen, heißt die Seite *Erneut anmelden* und nennt den Grund, bis man es versucht; die abgelöste Anmeldung wird am Server abgemeldet. *Erneut versuchen* prüft
  auch die zweite Adresse und nennt erst danach einen Grund: antwortet sie, lädt die Seite gleich über sie.
- **Anmeldung bei Seerr abgelaufen:** überall derselbe Grund mit *Erneut anmelden*, nirgends mehr ein *Erneut versuchen*, das nichts ändert. Meldet sich ein anderes Seerr-Konto an, gehen Listen und Mitteilungen
  des früheren.
- **Listen:** sie enden nicht mehr stumm. Kommt beim Blättern ein Titel dazu, fällt einer weg oder scheitert ein stilles Neuladen, holt das nächste Weiterblättern die Liste von vorn, an derselben Stelle; scheitert auch
  das, steht am Ende einmal der Grund mit *Erneut versuchen*. Mit einem Filter wie *Ungesehen* verschwindet ein eben gesehener Titel gleich. Was der Server während einer Wiedergabe meldet, wird danach nachgeholt.
  Eine Person mit sehr vielen Folgen zeigt wieder alle ihre Filme und Serien.
- **Kontingent bei Serien:** es zählt Staffeln, nicht Anfragen. Vorgewählt sind höchstens so viele, wie noch gehen; mit mehr sagt ein Satz, warum *Anfragen* gesperrt ist. Lehnt Seerr wegen des Kontingents ab oder
  legt es nichts an, steht das so da (vorher „keine Berechtigung“ bzw. „Angefragt“).
- **Suche bei Seerr:** Titel mit Klammern, Ausrufezeichen oder Stern („(500) Days“, „M\*A\*S\*H“) werden gefunden; scheitert das Nachladen, bleiben die Treffer stehen, mit dem Grund und *Erneut versuchen*.
- **„Gesehen“** wirkt sofort auf *Abspielen* und die Folgenliste, auch von anderswo gesetzt; bei einem Film aus mehreren Dateien gilt es für alle Teile, ebenso *Aus „Weiterschauen“ entfernen*. Wer während des
  Speicherns startet, beginnt vorn. An einer Kollektion gilt es für alles darin: die Seiten ihrer Titel und alle Karten ziehen still nach, und die Karten der Kollektionen zählen ihre ungesehenen Titel mit.
- **Folgen und Staffeln ohne Datei** (*Fehlende Episoden* am Konto) stehen nirgends mehr als abspielbar.
- **Spuren außerhalb der Datei:** Ton und Bilduntertitel in eigenen Dateien neben dem Film stehen im Menü, wenn der Server umwandeln darf; er mischt sie ein, und eine Spur der Datei läuft danach wieder direkt. Darf das
  Konto nicht umwandeln lassen, läuft der Titel mit den Spuren der Datei, statt zu scheitern. Untertitel, die der Server ausblendet, verschieben die Wahl nicht mehr (vorher lief ein anderer als der gewählte).
- **Untertitel als Datei:** SAMI und MicroDVD kommen als srt; scheitert das Laden, versucht der Player es nach 3, 10, 30 und 60 s noch einmal, ohne den Film aufzuhalten.
- **Pause und Weiter**, während ein Titel oder eine andere Spur lädt, gelten jetzt auch von der Fernbedienung, vom Kopfhörer und von einem anderen Gerät.
- **Ende der Wiedergabe:** war der Server beim Schließen gerade weg, kommt die letzte Stelle bis zu zwei Minuten lang nach; war die Anmeldung abgelaufen, bis zu zehn Minuten nach der neuen.
- **Banner:** es nennt keine falsche Staffelzahl mehr (bei neuen Folgen stand dort deren Anzahl) und behält seine Serien, wenn eine Abfrage scheitert. Eine unvollständige Top-10-Liste gilt nicht als frisch.
- **Bildschirmleser** nennen, was auf Karten, in den Top 10, an Folgen und in Listen gezeichnet ist („Gesehen“, „4 ungesehen“, „37 Prozent gesehen“), welche Zeile einer Auswahl gewählt und welcher Filter gesetzt ist.
- **Seerr trennen** während einer laufenden Anmeldung bleibt getrennt, die neue Sitzung wird dort abgemeldet.

Nur Windows:

- **Top 10:** die Pfeile zum Blättern sind wieder zu sehen (die Plakate lagen darüber).
- **Verbindung:** antwortet unterwegs die interne Adresse nicht, nimmt die App gleich die externe, statt erst die Frist abzuwarten. *Abbrechen* gilt: eine Anmeldung, die danach noch gelingt, wird nicht übernommen.
- **Sortierung „Zufall“** würfelt einmal: vorher fehlten beim Blättern Titel, andere standen doppelt da.
- **Anfrage ändern:** fehlen Server, Profile oder Benutzer, steht der Grund da, mit *Erneut versuchen*; vorher fehlten die Felder ohne ein Wort.
- **Ausgabegerät:** das Menü steht an seinem Knopf, auch wenn die Geräte erst danach kommen.
- **Player:** ein Klick auf die laufende Spur lädt einen umgewandelten Strom nicht mehr neu; was man während eines Wechsels noch wählt, geht in ihn ein, geladen wird einmal. Die Stopptaste schließt auch, während etwas
  lädt. Wer beim minimierten Fenster selbst anhält, bleibt angehalten. Eine Untertiteldatei unter einer fremden Adresse bekommt die Anmeldung nicht, sie bleibt weg.
- **Transcoding erlauben** aus heißt jetzt wirklich: es läuft nur, was direkt läuft; sonst nennt eine Meldung den Grund und die Einstellung. Vorher wandelte der Server trotzdem um.
- **Ton oder Bild, das mpv nicht lesen kann,** kommt umgewandelt vom Server; darf er das nicht, nennt ein Hinweis den Grund. Vorher lief der Film still oder schwarz weiter. Nach dem Rückfall auf Stereo ist der Ton jetzt
  wirklich wieder da, und eine Pause gleich nach dem Start löst ihn nicht mehr aus (siehe *Ton-Ausgabe und Kanalerkennung*).

Nur Android:

- **Startseite:** die Reihen von Seerr kommen einzeln, sobald sie da sind, und bleiben bei einem Ausfall stehen; antwortet Seerr wieder, kommen sie von selbst zurück (mit dem nächsten Netz, sonst nach einer Minute).
  „Neu verfügbar“ sucht einen Titel, der in der Mediathek noch fehlte, beim nächsten Mal noch einmal.
- **Entdecken und Anfragen** blättern weiter, auch wenn eine Seite für die gewählte Anzeige nichts bringt oder eine frühere noch hängt; „Angefragt“ steht nach der Rückkehr gleich an der Karte. Unter *Gemeldete Probleme* steht
  die Gesamtzahl, wenn es mehr sind.
- **Untertitel:** eine Datei, die hängt oder erst später kommt, hält den Film nicht mehr auf; Dateien mit der Endung `.webvtt` werden gelesen.
- **„Abspielen“ einer Kollektion,** deren nächster Titel eine Serie ist: die Seite sucht erst die Folge und sagt, wenn es keine gibt. Vorher ging der Player auf und gleich wieder zu. Drehen
  bricht das nicht ab, und wer die App solange verlässt, den überrascht kein Player.
- **Qualität im Player:** sie fehlte nach der Übernahme aus der früheren App, wenn dort *Transcoding erlauben* aus war.
- **Fernseher:** zurück von der Seite einer Person liegt der Fokus wieder auf ihr.
- **Geteilter Bildschirm:** auch in der unteren Hälfte steht die Überschrift der ersten Reihe über der Reiterleiste.

### Obere Leiste anklickbar (1.2.144)

Meldung eines Nutzers: „oben die Leiste ist manchmal nicht anklickbar“. Es waren mehrere Ursachen:

- **Windows, Profil und Cast-Zeichen:** die Kapsel ragte rechts in die Ziehfläche neben ihr. Windows hält eine Ziehfläche (`-webkit-app-region: drag`) für den Fensterrahmen, gleich was in der Seite
  darüber liegt; ein Klick dort kommt nie an. Das Profil war so zu mehr als der Hälfte tot, neben *Läuft gerade* ganz. Die Kapsel wächst jetzt, indem die freie Fläche links genau so viel mehr
  Platz bekommt, statt über einen negativen Rand. Eine neue Leiste oder Kapsel darf nie über einer Ziehfläche liegen; `element.click()` und `sendInputEvent` merken das nicht, nur `window-hits.js`.
- **Windows, nach dem Klick auf ein Poster:** solange es ausblendete (0,48 s), lag ein Abbild der ganzen Seite obenauf, und jeder Klick ging verloren. Zum Übergang gehört jetzt nur noch das Poster;
  die neue Seite nimmt Klicks an, sobald sie steht, die Leiste sofort.
- **Windows, Mausrad:** lief es beim Klick auf das Profil noch nach, schloss es das Menü im selben Augenblick wieder. Was unter der Kopfleiste aufgeht, schließt jetzt nicht mehr durch Rollen (es rollt
  ja nicht mit), dafür auch durch einen Klick auf den freien Platz daneben und auf die Titelzeile.
- **Windows, Lücken:** zwischen den Knöpfen und am oberen und unteren Rand der Kapsel geschah nichts. Die Knöpfe nehmen jetzt bis zur Mitte der Lücke und bis zum Rand Klicks an, das Aussehen ist gleich.
- **Android 16 und neuer:** nach einer abgebrochenen Zurück-Geste nahm keine Seite mehr Tipps an, auch ihre Kopfzeile nicht, bis die App neu begann (`StackHost.kt`: nach dem Abbruch wartete dort noch etwas in
  einem schon beendeten Vorgang und kam nie zu Ende). Lange auf die Zurück-Taste gedrückt,
  geht die Seite jetzt nach rechts wie sonst auch, vorher nach links. Beides im Test nachgestellt (`ShellTest`), nicht auf einem Gerät.
- **Android, Übertragen:** klappte die Steuerkarte auf, solange noch ein kurzer Hinweis an ihrer Stelle stand, ging der erste Tipp auf die Seite verloren (`CastFlowTest`).

## Bekannte Grenzen

- Automatisch geprüft wird mit einem Mock-Server, einem mpv-Simulator und dem echten mpv. An einem echten Jellyfin (12.4 und 10.11.11, lokal, eigene Testdateien) ist von
  Hand nachgesehen: Anmeldung, Startseite, Titelseiten, Kollektionen, Fassungen, Spuren in der nächsten Folge, Fortsetzen und Umwandeln, am 12.4 auch die Pause am Ende einer
  Folge. **Nicht** geprüft: eine große Mediathek.
- Mit dem echten mpv geprüft: Start, Direct Play per HTTP mit Token-Header, `gpu-next`, Hardware-Dekodierung `d3d11va`, Bild sichtbar,
  Pause/Seek/Tempo/Lautstärke, Untertitel, Größenänderung, Vollbild. **Nicht** geprüft: echtes HDR/Dolby Vision auf einem HDR-Monitor und Audio-Passthrough
  zu einem Receiver (dafür braucht es passende Hardware und Quelldateien).
- HDR-Durchreichen hängt von Windows (HDR aktiviert), Monitor und Treiber ab.
- Die Geräteerkennung für die Kanäle ist gegen den echten Windows-Aufruf geprüft (liefert Gerät, Kanalzahl, Bauart) und die Entscheidungslogik per Test. Mit einem echten
  Receiver, Kopfhörern oder einer Stereo-Anlage wurde sie **nicht** ausprobiert; der Rückfall bei fehlender Tonausgabe ist mit einem echten mpv und einem absichtlich ungültigen Gerät geprüft.
- Der Transcode-Pfad ist an einem echten Jellyfin 12.4 ohne Grafikkarte geprüft: Start, Fortsetzen, Sprünge, Bitratenstufen. Spurwechsel und Rückfall dabei nur gegen den
  Mock-Server mit simuliertem mpv.
- Übertragen auf Chromecast ist mit einem nachgebauten Gerät und mit dem echten Empfänger von Jellyfin in einem Browserfenster geprüft, **nicht** an einem echten Chromecast.
  Geräte ohne Bild (Lautsprecher und ihre Gruppen) stehen nicht in der Liste.
- Musikbibliotheken und Live-TV werden nicht unterstützt. Von einem anderen Jellyfin-Client aus gehen nur Stopp, Pause und Weiter (siehe *Auf diesem Gerät fortsetzen*).
- Electron meldet beim Start, dass `safeStorage.isEncryptionAvailable` und `encryptString` veraltet sind (Ersatz: `isAsyncEncryptionAvailable`, `encryptStringAsync`). Die App läuft damit mit der gepinnten Electron-Version (45.2.1) einwandfrei;
  bei einem Wechsel auf eine neuere Version müsste `config.js` auf die asynchronen Aufrufe umgestellt werden (alle Aufrufer von `saveServer`/`getServer` werden dann asynchron).
- Die Verwaltung (Administratoren) ist nur gegen den Mock-Server geprüft, nicht gegen einen echten Jellyfin-Server.
- Der Updater ist gegen einen lokalen Webserver und einen Ordner geprüft, nicht mit dem echten Installer (stilles Ersetzen der installierten App) und nicht gegen eine Quelle im Internet. Ein Update-Ablauf mit echtem Installer sollte einmal von Hand
  ausprobiert werden, bevor man sich darauf verlässt. Ohne Signatur gibt es keine Herkunftsprüfung außer der Prüfsumme aus `latest.json`.
- Prüfungen der Oberfläche (`tools/shots/audit-*.js`): Menüs und Dialoge passen in drei Fenstergrößen, Textkontrast in allen vier Themes (WCAG AA), Randfälle (sehr lange Titel und Namen, fehlende Bilder, viele Genres), Namen aller bedienbaren Elemente.
- **Bedienungshilfen (seit 1.2.22, Plan P23, `tools/shots/access-audit.js`):** jedes bedienbare Element hat auf allen Seiten und in allen Bereichen der
  Einstellungen einen Namen (auch die Schieberegler: sie heißen wie ihre Zeile); mit der Tabulatortaste erreicht man nur Sichtbares und sieht immer,
  wo der Fokus steht (ausgeblendete Bannerfolien sind `inert`, die Pfeile der Reihen sind eine Hilfe nur für die Maus, der Abspielknopf einer Karte
  erscheint mit dem Fokus). Bei *Bewegung reduzieren* wie die Apple-App nur das Nötigste: Inhalte stehen sofort da (kein Aufsteigen), nichts schimmert
  oder zoomt (Banner, Hintergrundbild der Detailseite), Seiten, Fenster, Menüs und Hinweise blenden nur ein; der Ladekreis, der Zeitbalken des Banners, die
  Marke des gewählten Reiters und die Reaktion beim Drücken bleiben. **Offen:** die Schrift folgt nicht der Textgröße des Systems (unter Windows
  nicht umgesetzt, auf Android am Gerät zu prüfen); mit dem Bildschirmleser selbst (Sprachausgabe, TalkBack) nicht geprüft, nur die Namen. Seit 1.2.129 nennen
  sie auch, was nur gezeichnet ist: Haken, Zahl und Ring einer Karte, die laufende Folge, die gewählte Zeile einer Auswahl, den gesetzten Filter.
