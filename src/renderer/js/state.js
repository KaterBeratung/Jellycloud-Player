/** Globaler UI-Zustand. Kommt aus dem Hauptprozess (ohne Tokens). */
export const state = {
  loggedIn: false,
  isAdmin: false, // das Jellyfin-Konto ist Administrator (Richtlinie des Benutzers): nur dann gibt es die Verwaltung
  servers: [],
  activeServerId: null,
  settings: null,
  appVersion: '',
  locale: 'de',
  platform: 'desktop', // "desktop" | "web" | "ios" | "android" (Rueckseite, extraState); nur im Desktop-Programm gibt es mpv, Autostart, Updates und Discord
  mpv: null,
  views: [],
  autostartSupported: false, // Windows-Autostart nur in der installierten App
  update: null, // Stand der Selbst-Aktualisierung (Hauptprozess, updater.js): status, version, notes, size, received, error ...
  justUpdated: false, // die App wurde eben vom Installer nach einem Update gestartet
  discordBuiltIn: false, // die Discord-Anwendung fuer Rich Presence ist eingebaut: niemand braucht eine eigene Application-ID (Hauptprozess, discord-presence.js)
  seerr: null, // Seerr des aktiven Profils ({ url, userName }), nie mit Zugangsdaten
  seerrAddress: null, // Seerr-Adresse zum Vorbelegen (letzte Verbindung des Profils oder aus der Zeit vor Version 10)
  maxProfiles: 4, // hoechstens so viele Profile je Geraet (wie in der Apple-App)
  connection: null, // Ergebnis der letzten Verbindungspruefung { profileId, jellyfin: { state, isAdmin }, seerr: { state, reason?, detail?, user? } } (connection.js); user: Seerr-Benutzer mit Rechten aus /auth/me
  audioOut: null // erkanntes Ausgabegeraet und gewaehlte Kanaele (Hauptprozess, audio-output.js); null: noch nicht oder nicht erkennbar
};

export async function refreshState() {
  const s = await window.jc.getState();
  Object.assign(state, s);
  refreshAudioOut(); // nicht abwarten: die Detailseite liest den Wert erst, wenn er da ist
  return state;
}

/** Liest state.audioOut (fresh: das Geraet neu erkennen). Danach waehlt die Wiedergabe vielleicht andere Spuren (Ereignis "tracks-changed"). */
export async function refreshAudioOut({ fresh = false } = {}) {
  state.audioOut = await window.jc.audioOutput({ fresh }).catch(() => null);
  document.dispatchEvent(new CustomEvent('tracks-changed'));
}

export async function updateSettings(patch) {
  const next = await window.jc.setSettings(patch);
  state.settings = next;
  if (patch.player) refreshAudioOut(); // Sprachen, Kanaele und Geraet bestimmen, welche Spuren die Wiedergabe waehlt
  return next;
}

export const activeServer = () => state.servers.find((s) => s.id === state.activeServerId) ?? null;
