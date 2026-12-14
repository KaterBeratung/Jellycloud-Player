// Linien-Icons im 24x24-Raster (Stil: Feather/Lucide-aehnlich). Alles Konstanten, daher als innerHTML sicher.
const S = 'fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"';
const F = 'fill="currentColor" stroke="none"';

const paths = {
  play: `<path ${F} d="M7 4.6v14.8a1 1 0 0 0 1.5.86l12-7.4a1 1 0 0 0 0-1.72l-12-7.4A1 1 0 0 0 7 4.6z"/>`,
  pause: `<g ${F}><rect x="6" y="4" width="4.2" height="16" rx="1.2"/><rect x="13.8" y="4" width="4.2" height="16" rx="1.2"/></g>`,
  back: `<path ${S} d="M15 5l-7 7 7 7"/>`,
  'chevron-left': `<path ${S} d="m15 18-6-6 6-6"/>`,
  'chevron-right': `<path ${S} d="m9 18 6-6-6-6"/>`,
  'chevron-down': `<path ${S} d="m6 9 6 6 6-6"/>`,
  'chevron-up': `<path ${S} d="m6 15 6-6 6 6"/>`,
  search: `<g ${S}><circle cx="11" cy="11" r="7"/><path d="m20 20-3.6-3.6"/></g>`,
  settings: `<g ${S}><path d="M4 6h9M17 6h3M4 12h3M11 12h9M4 18h11M19 18h1"/><circle cx="15" cy="6" r="2"/><circle cx="9" cy="12" r="2"/><circle cx="17" cy="18" r="2"/></g>`,
  home: `<g ${S}><path d="M3.5 11 12 3.8l8.5 7.2"/><path d="M5.5 9.8V20h4.2v-5.6h4.6V20h4.2V9.8"/></g>`,
  // Hinweis "Verbunden über … (intern|extern)" (Apple 115.9: house.fill und globe)
  'house-fill': `<path ${F} d="M12 3.2a1 1 0 0 1 .65.24l8.2 7a1 1 0 0 1-1.3 1.52l-.55-.47v8.01a1.5 1.5 0 0 1-1.5 1.5h-3v-5.2a1 1 0 0 0-1-1h-3a1 1 0 0 0-1 1V21h-3A1.5 1.5 0 0 1 5 19.5v-8.01l-.55.47a1 1 0 1 1-1.3-1.52l8.2-7A1 1 0 0 1 12 3.2z"/>`,
  globe: `<g ${S}><circle cx="12" cy="12" r="9"/><path d="M3 12h18M4.6 7.5h14.8M4.6 16.5h14.8"/><path d="M12 3a13.5 13.5 0 0 1 0 18a13.5 13.5 0 0 1 0-18z"/></g>`,
  film: `<g ${S}><rect x="3.5" y="4" width="17" height="16" rx="2.4"/><path d="M8 4v16M16 4v16M3.5 9h4.5M3.5 15h4.5M16 9h4.5M16 15h4.5"/></g>`,
  tv: `<g ${S}><rect x="3" y="5" width="18" height="12.5" rx="2.4"/><path d="M8 21h8M12 17.5V21"/></g>`,
  folder: `<path ${S} d="M3.5 7.5a2 2 0 0 1 2-2h4l2 2.2h7a2 2 0 0 1 2 2V17.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"/>`,
  music: `<g ${S}><path d="M9 18V6l10-2v12"/><circle cx="6.5" cy="18" r="2.5"/><circle cx="16.5" cy="16" r="2.5"/></g>`,
  heart: `<path ${S} d="M12 20.2s-7.5-4.6-7.5-10.3A4.4 4.4 0 0 1 12 7.3a4.4 4.4 0 0 1 7.5 2.6c0 5.7-7.5 10.3-7.5 10.3z"/>`,
  'heart-fill': `<path ${F} d="M12 20.2s-7.5-4.6-7.5-10.3A4.4 4.4 0 0 1 12 7.3a4.4 4.4 0 0 1 7.5 2.6c0 5.7-7.5 10.3-7.5 10.3z"/>`,
  // Merkliste (SF Symbols bookmark / bookmark.fill)
  bookmark: `<path ${S} d="M7 4.5h10a1 1 0 0 1 1 1v14.2l-6-3.9-6 3.9V5.5a1 1 0 0 1 1-1z"/>`,
  'bookmark-fill': `<path ${F} d="M7 4.5h10a1 1 0 0 1 1 1v14.2l-6-3.9-6 3.9V5.5a1 1 0 0 1 1-1z"/>`,
  check: `<path ${S} d="m5 12.5 4.6 4.6L19.5 7"/>`,
  'check-circle': `<g ${S}><circle cx="12" cy="12" r="9"/><path d="m8 12.4 2.8 2.8L16.2 9.6"/></g>`,
  // ausgefuellter Kreis mit Haken (aktives Profil, bestaetigtes Geraet)
  'check-circle-fill': `<path ${F} fill-rule="evenodd" d="M12 2.5a9.5 9.5 0 1 1 0 19 9.5 9.5 0 0 1 0-19zm4.75 6.6a1 1 0 0 0-1.41-.04l-4.6 4.4-2.06-2.02a1 1 0 1 0-1.4 1.43l2.75 2.7a1 1 0 0 0 1.39.01l5.29-5.07a1 1 0 0 0 .04-1.41z"/>`,
  // Glocke (Mitteilungen, wie "bell" der Apple-App)
  bell: `<g ${S}><path d="M6.2 16.5V11a5.8 5.8 0 0 1 11.6 0v5.5l1.7 1.7H4.5z"/><path d="M10 20.4a2.2 2.2 0 0 0 4 0"/></g>`,
  // Briefumschlag geschlossen (als ungelesen markieren) und offen (als gelesen markieren, "Alle gelesen")
  envelope: `<g ${S}><rect x="3.5" y="5.5" width="17" height="13" rx="2.2"/><path d="m4.3 7 7.7 6 7.7-6"/></g>`,
  'envelope-open': `<g ${S}><path d="M3.5 10.2 12 4.3l8.5 5.9v8.1a2.2 2.2 0 0 1-2.2 2.2H5.7a2.2 2.2 0 0 1-2.2-2.2z"/><path d="m4.2 10.6 7.8 5.5 7.8-5.5"/></g>`,
  // leerer Kreis (Kontextmenue: als ungesehen markieren, wie "circle" der Apple-App)
  circle: `<circle ${S} cx="12" cy="12" r="9"/>`,
  // Herz, durchgestrichen (Favorit entfernen, wie heart.slash)
  'heart-off': `<g ${S}><path d="M12 20.2s-7.5-4.6-7.5-10.3A4.4 4.4 0 0 1 12 7.3a4.4 4.4 0 0 1 7.5 2.6c0 5.7-7.5 10.3-7.5 10.3z"/><path d="M4 4.5l16 15"/></g>`,
  // Person im Kreis (gemerktes Profil)
  // Abspielen im Rechteck (Einstellungen "Wiedergabe", wie play.rectangle der Apple-App), Umriss wie die anderen Symbole der Seitenleiste
  'play-rect': `<g ${S}><rect x="2.8" y="5" width="18.4" height="14" rx="3.2"/><path d="M10.3 9.4v5.2l4.3-2.6z"/></g>`,
  // Spiel-Controller (Einstellungen "Discord": Rich Presence zeigt die Wiedergabe wie ein Spiel; kein Markenlogo)
  gamepad: `<g ${S}><path d="M7.6 7.6h8.8a4.4 4.4 0 0 1 4.3 3.5l.85 4.4a2.5 2.5 0 0 1-4.4 2.1l-1.6-1.9H8.45l-1.6 1.9a2.5 2.5 0 0 1-4.4-2.1l.85-4.4a4.4 4.4 0 0 1 4.3-3.5z"/><path d="M8.2 10.4v3M6.7 11.9h3"/><circle cx="15.6" cy="11.1" r=".35"/><circle cx="17.3" cy="12.8" r=".35"/></g>`,
  // Abspielen im Kreis ("Laeuft gerade", wie play.circle der Apple-App), Strich wie das Profilsymbol
  'play-circle': `<g><circle ${S} cx="12" cy="12" r="9"/><path ${F} d="M10.2 8.4v7.2a.6.6 0 0 0 .9.52l5.9-3.6a.6.6 0 0 0 0-1.04l-5.9-3.6a.6.6 0 0 0-.9.52z"/></g>`,
  'person-circle':`<g ${S}><circle cx="12" cy="12" r="9"/><circle cx="12" cy="10" r="3"/><path d="M6.7 18.2c1.1-2 3-3.1 5.3-3.1s4.2 1.1 5.3 3.1"/></g>`,
  // Telefon mit Funkwellen links und rechts (Quick Connect, wie das Symbol der Apple-App)
  qc: `<g ${S}><rect x="8.5" y="3.5" width="7" height="17" rx="1.8"/><path d="M11 17.5h2M5.6 9a5 5 0 0 0 0 6M3.2 6.8a8.4 8.4 0 0 0 0 10.4M18.4 9a5 5 0 0 1 0 6M20.8 6.8a8.4 8.4 0 0 1 0 10.4"/></g>`,
  // Ablage mit Inhalt (Reiter Anfragen, wie tray.full der Apple-App)
  tray: `<g ${S}><path d="M3.5 13.5 6 5.5h12l2.5 8V18a1.5 1.5 0 0 1-1.5 1.5H5A1.5 1.5 0 0 1 3.5 18z"/><path d="M3.5 13.5h4.6l1.2 2.2h5.4l1.2-2.2h4.6M8.5 9h7M9.5 11.5h5"/></g>`,
  // zwei Personen (Anfragen verwalten: die aller Benutzer)
  users: `<g ${S}><circle cx="9" cy="8.5" r="3.3"/><path d="M3 19.5c.8-3.2 3.2-4.8 6-4.8s5.2 1.6 6 4.8"/><path d="M15.4 5.5a3.2 3.2 0 0 1 0 6.1M17.6 14.9c1.7.6 2.9 2.1 3.4 4.6"/></g>`,
  // Schluessel, durchgestrichen (Anmeldung abgelaufen, wie key.slash der Apple-App)
  'key-off': `<g ${S}><circle cx="7" cy="12" r="3.4"/><path d="M10.4 12h10.1M17.6 12v3M14.6 12v2.2M3.5 4.5l17 15"/></g>`,
  // zwei Pfeile gegeneinander (wechseln)
  swap: `<g ${S}><path d="M4 8.5h14M14.5 5 18 8.5 14.5 12"/><path d="M20 15.5H6M9.5 12 6 15.5 9.5 19"/></g>`,
  star: `<path ${F} d="m12 2.8 2.8 5.9 6.4.8-4.7 4.4 1.2 6.4L12 17.2l-5.7 3.1 1.2-6.4L2.8 9.5l6.4-.8z"/>`,
  plus: `<path ${S} d="M12 5v14M5 12h14"/>`,
  x: `<path ${S} d="M6 6l12 12M18 6 6 18"/>`,
  'win-min': `<path ${S} d="M6 12h12"/>`,
  'win-max': `<rect ${S} x="6.5" y="6.5" width="11" height="11" rx="1.5"/>`,
  more: `<g ${F}><circle cx="5.5" cy="12" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="18.5" cy="12" r="1.7"/></g>`,
  volume: `<g ${S}><path d="M4 9.5v5h3.6L13 19V5L7.6 9.5z"/><path d="M16.2 8.8a4.6 4.6 0 0 1 0 6.4M18.8 6.2a8.2 8.2 0 0 1 0 11.6"/></g>`,
  'volume-low': `<g ${S}><path d="M4 9.5v5h3.6L13 19V5L7.6 9.5z"/><path d="M16.2 8.8a4.6 4.6 0 0 1 0 6.4"/></g>`,
  'volume-mute': `<g ${S}><path d="M4 9.5v5h3.6L13 19V5L7.6 9.5z"/><path d="m16.5 9.5 5 5M21.5 9.5l-5 5"/></g>`,
  subtitles: `<g ${S}><rect x="3" y="5" width="18" height="14" rx="3"/><path d="M7 11.5h3.2M13 11.5h4M7 15h5.4M15 15h2"/></g>`,
  audio: `<path ${S} d="M4 10v4M8 6.5v11M12 3.5v17M16 7.5v9M20 10.5v3"/>`,
  fullscreen: `<path ${S} d="M4 9.5V4h5.5M20 9.5V4h-5.5M4 14.5V20h5.5M20 14.5V20h-5.5"/>`,
  'fullscreen-exit': `<path ${S} d="M9.5 4v5.5H4M14.5 4v5.5H20M9.5 20v-5.5H4M14.5 20v-5.5H20"/>`,
  info: `<g ${S}><circle cx="12" cy="12" r="9"/><path d="M12 11v5.2M12 7.8h.01"/></g>`,
  // Warnschild (Dreieck mit Ausrufezeichen): "Problem melden"
  'wifi-off': `<g ${S}><path d="M2.8 9.2a13.5 13.5 0 0 1 18.4 0M5.8 12.4a9 9 0 0 1 12.4 0M8.9 15.6a4.5 4.5 0 0 1 6.2 0M12 19h.01"/><path d="M4 3.5l16 17"/></g>`,
  'cloud-off': `<g ${S}><path d="M7.2 18.5h10.3a4 4 0 0 0 .7-7.94A6.1 6.1 0 0 0 6.6 9.3a4.6 4.6 0 0 0 .6 9.2z"/><path d="M4 3.5l16 17"/></g>`,
  warning: `<g ${S}><path d="M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"/><path d="M12 9.5v4M12 17.2h.01"/></g>`,
  'skip-next': `<g><path ${F} d="M5.5 5.2v13.6a.9.9 0 0 0 1.4.75l9.6-6.8a.9.9 0 0 0 0-1.5L6.9 4.45a.9.9 0 0 0-1.4.75z"/><path ${S} d="M19 5v14"/></g>`,
  back10: `<g ${S}><path d="M4.5 12a7.5 7.5 0 1 0 2.4-5.5"/><path d="M4.5 4.5v4h4"/></g><text x="12" y="15.2" font-size="6.8" font-weight="700" text-anchor="middle" ${F} font-family="Segoe UI,sans-serif">10</text>`,
  fwd10: `<g ${S}><path d="M19.5 12a7.5 7.5 0 1 1-2.4-5.5"/><path d="M19.5 4.5v4h-4"/></g><text x="12" y="15.2" font-size="6.8" font-weight="700" text-anchor="middle" ${F} font-family="Segoe UI,sans-serif">10</text>`,
  speed: `<g ${S}><path d="M4.5 17a8 8 0 1 1 15 0"/><path d="m12 16 3.6-5.2"/></g>`,
  aspect: `<g ${S}><rect x="3" y="6" width="18" height="12" rx="2.4"/><path d="M7.5 10v4M16.5 10v4"/></g>`,
  // Teile eines Films (rectangle.split.3x1 der Apple-App): ein Rahmen in drei Felder geteilt
  parts: `<g ${S}><rect x="3" y="6" width="18" height="12" rx="2.4"/><path d="M9 6v12M15 6v12"/></g>`,
  list: `<path ${S} d="M8.5 6h12M8.5 12h12M8.5 18h12M4 6h.01M4 12h.01M4 18h.01"/>`,
  az: `<path ${S} d="M3.5 18 7.5 6l4 12M5 14h5M14 6h6.5L14 18h6.5"/>`, // Buchstabenfilter der Mediatheken
  // Filter und Sortierung (line.3.horizontal.decrease.circle der Apple-App): drei kuerzer werdende Linien im Kreis; Neuerung "Filter und Sortierung merken"
  filter: `<g ${S}><circle cx="12" cy="12" r="9"/><path d="M7.5 9h9M9.5 12h5M11 15h2"/></g>`,
  server: `<g ${S}><rect x="3" y="4" width="18" height="6.5" rx="2.2"/><rect x="3" y="13.5" width="18" height="6.5" rx="2.2"/><path d="M7 7.25h.01M7 16.75h.01"/></g>`,
  user: `<g ${S}><circle cx="12" cy="8.5" r="3.8"/><path d="M4.5 20c.9-3.6 3.9-5.4 7.5-5.4s6.6 1.8 7.5 5.4"/></g>`,
  palette: `<g ${S}><path d="M12 3.5a8.5 8.5 0 1 0 0 17c1.3 0 1.9-.9 1.5-2-.4-1.2.3-2.2 1.6-2.2H17a3.5 3.5 0 0 0 3.5-3.5C20.5 7 16.8 3.5 12 3.5z"/><circle cx="7.8" cy="11" r="1" fill="currentColor"/><circle cx="10.5" cy="7.6" r="1" fill="currentColor"/><circle cx="15" cy="8" r="1" fill="currentColor"/></g>`,
  monitor: `<g ${S}><rect x="3" y="4" width="18" height="12.5" rx="2.4"/><path d="M8.5 20.5h7M12 16.5v4"/></g>`,
  // Arten von Geraeten fuer "Auf diesem Geraet fortsetzen" (Plan P19)
  phone: `<g ${S}><rect x="6.5" y="2.5" width="11" height="19" rx="2.6"/><path d="M10.5 18.5h3"/></g>`,
  tablet: `<g ${S}><rect x="4" y="2.5" width="16" height="19" rx="2.4"/><path d="M10.5 18.5h3"/></g>`,
  laptop: `<g ${S}><rect x="4.5" y="5" width="15" height="10.5" rx="1.8"/><path d="M2.5 19h19"/></g>`,
  refresh: `<g ${S}><path d="M20 11a8 8 0 0 0-14.3-4.6L4 8"/><path d="M4 4v4h4"/><path d="M4 13a8 8 0 0 0 14.3 4.6L20 16"/><path d="M20 20v-4h-4"/></g>`,
  // Von vorn: ein Pfeil gegen den Uhrzeigersinn (arrow.counterclockwise der Apple-App); refresh (zwei Pfeile) bleibt "Neu laden"
  restart: `<g ${S}><path d="M6.3 17.7A8 8 0 1 0 5.7 6.4L4 8"/><path d="M4 4v4h4"/></g>`,
  download: `<g ${S}><path d="M12 4v11"/><path d="m7.5 11 4.5 4.5 4.5-4.5"/><path d="M5 19.5h14"/></g>`,
  external: `<g ${S}><path d="M14 4h6v6"/><path d="m20 4-9 9"/><path d="M18 14v4.5a1.5 1.5 0 0 1-1.5 1.5h-11A1.5 1.5 0 0 1 4 18.5v-11A1.5 1.5 0 0 1 5.5 6H10"/></g>`,
  layers: `<g ${S}><path d="m12 3.5 8.5 4.5L12 12.5 3.5 8z"/><path d="m3.5 12 8.5 4.5 8.5-4.5M3.5 16l8.5 4.5 8.5-4.5"/></g>`,
  trash: `<g ${S}><path d="M4.5 7h15M9.5 7V4.5h5V7M6.5 7l.8 12.5h9.4L17.5 7M10 11v5M14 11v5"/></g>`,
  logout: `<g ${S}><path d="M14 4.5h4.5A1.5 1.5 0 0 1 20 6v12a1.5 1.5 0 0 1-1.5 1.5H14"/><path d="M10 8l-4 4 4 4M6 12h10"/></g>`,
  link: `<g ${S}><path d="M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1"/><path d="M14 10a4 4 0 0 0-5.7 0l-3 3A4 4 0 0 0 11 18.7l1-1"/></g>`,
  shield: `<g ${S}><path d="M12 3.2 5 6v5.6c0 4.4 3 8 7 9.4 4-1.4 7-5 7-9.4V6z"/><path d="m9 12 2.2 2.2L15.4 10"/></g>`,
  edit: `<g ${S}><path d="M4 20h4L19 9a2.1 2.1 0 0 0-3-3L5 17z"/><path d="m14 7 3 3"/></g>`,
  power: `<g ${S}><path d="M12 3v8"/><path d="M6.6 6.6a8 8 0 1 0 10.8 0"/></g>`,
  stop: `<rect ${F} x="6.5" y="6.5" width="11" height="11" rx="2.2"/>`,
  // Logo: Wolke als Umriss mit Play-Symbol (gleiche Form wie das App-Icon, build/icon.png). Die Farbe kommt aus der Textfarbe (.brand-mark).
  'cloud-logo': `<g transform="translate(0 1.73) scale(0.046875)" stroke="currentColor" stroke-linejoin="round" stroke-linecap="round"><path d="M126 351H400A64 64 0 0 0 400 223A64 64 0 0 0 312 152A103 103 0 0 0 127 198A77 77 0 0 0 126 351Z" fill="none" stroke-width="34"/><path d="M231 193L231 271L299 232Z" fill="currentColor" stroke-width="18"/></g>`,
  sparkle:`<path ${F} d="M12 2.5l1.9 5.6 5.6 1.9-5.6 1.9L12 17.5l-1.9-5.6L4.5 10l5.6-1.9zM18.5 15l.9 2.6 2.6.9-2.6.9-.9 2.6-.9-2.6-2.6-.9 2.6-.9z"/>`,
  // Menues zum Sortieren und Filtern (Apple 121.10, FilterMenuSymbol): Name, Hinzugefuegt, Datum, Laufzeit, Zufall, Genre, Listen von Entdecken,
  // "Nur Fehlende", Kollektionen. Dieselben Zeichen in Android (design/Icons.kt).
  textformat: `<g ${S}><path d="M3 18.5 7.6 6.5l4.6 12M4.8 14.2h5.6M20.4 12.1v6.4"/><circle cx="17.2" cy="15.3" r="3.2"/></g>`,
  calendar: `<g ${S}><rect x="3.5" y="5" width="17" height="15.5" rx="2.4"/><path d="M3.5 10h17M8 3v4M16 3v4"/></g>`,
  'calendar-plus': `<g ${S}><rect x="3.5" y="5" width="17" height="15.5" rx="2.4"/><path d="M3.5 10h17M8 3v4M16 3v4M12 12.6v5.2M9.4 15.2h5.2"/></g>`,
  'calendar-clock': `<g ${S}><path d="M20.5 11V7.4A2.4 2.4 0 0 0 18.1 5H5.9a2.4 2.4 0 0 0-2.4 2.4v10.7a2.4 2.4 0 0 0 2.4 2.4H11M3.5 10h17M8 3v4M16 3v4M17.3 15.3v2.1l1.3 1"/><circle cx="17.3" cy="17.3" r="4.2"/></g>`,
  clock: `<g ${S}><circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/></g>`,
  shuffle: `<path ${S} d="M3.5 7h2.8c5 0 6.4 10 11.4 10h2.8M17.7 14.4l2.8 2.6-2.8 2.6M3.5 17h2.8c1.5 0 2.6-.9 3.5-2.2M14.2 9.2c.9-1.3 2-2.2 3.5-2.2h2.8M17.7 4.4 20.5 7l-2.8 2.6"/>`,
  masks: `<path ${S} d="M3.2 4.8c2.9.9 5.8.9 8.7 0v5.5a4.35 4.35 0 0 1-8.7 0zM5.7 8.3h.8M8.6 8.3h.8M6 11.2c.9.8 2.2.8 3.1 0M13.3 9.6c2.5.8 5 .8 7.5 0v5.2a3.75 3.75 0 0 1-7.5 0zM15.5 12.6h.7M17.9 12.6h.7M15.7 16.4c.8-.6 1.9-.6 2.7 0"/>`,
  flame: `<path ${S} d="M12 21c-3.8 0-6.5-2.6-6.5-6.2 0-3.6 2.6-5.6 3.7-8.3.9 1.7 1.6 2.8 3 3.7.3-2.6 1.3-4.9 3.2-6.7.5 3.4 3.1 5.6 3.1 10.2 0 4.2-2.6 7.3-6.5 7.3z"/>`,
  trend: `<path ${S} d="M4 4v16h16M7.5 15.2l3.6-4 3 2.6 5.4-6M15.8 7.6h3.7v3.6"/>`,
  'circle-dashed': `<path ${S} d="M13.21 3.89A8.2 8.2 0 0 1 16.88 5.41M18.59 7.12A8.2 8.2 0 0 1 20.11 10.79M20.11 13.21A8.2 8.2 0 0 1 18.59 16.88M16.88 18.59A8.2 8.2 0 0 1 13.21 20.11M10.79 20.11A8.2 8.2 0 0 1 7.12 18.59M5.41 16.88A8.2 8.2 0 0 1 3.89 13.21M3.89 10.79A8.2 8.2 0 0 1 5.41 7.12M7.12 5.41A8.2 8.2 0 0 1 10.79 3.89"/>`,
  'film-stack': `<g ${S}><rect x="3.5" y="7.5" width="13.5" height="13" rx="2.2"/><path d="M7.4 7.5v13M13.1 7.5v13M7 4.5h11a2.5 2.5 0 0 1 2.5 2.5v10"/></g>`
};

export function iconSvg(name, size = 20) {
  const body = paths[name] ?? paths.info;
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="${size}" height="${size}" aria-hidden="true" focusable="false">${body}</svg>`;
}

export const ICON_NAMES = Object.keys(paths);
