/* Gemeinsames Modul: Uebertragen auf einen Chromecast (Plan-Chromecast.md), die Regeln ohne Netz und ohne Zustand. Dort spielt der Empfaenger des
   Jellyfin-Projekts: er holt sich den Titel selbst vom Server und meldet ihm, wo er steht. Hier steht, welche Nachrichten er bekommt, wie sein Stand zu lesen
   ist und unter welcher Adresse er den Server wohl erreicht. Der Ablauf steht in src/main/google-cast.js; Gegenstueck fuer Android: core/Cast.kt, mit
   denselben Testfaellen. "cast" heisst im Projekt schon die Besetzung, deshalb ueberall google-cast. Laeuft als CommonJS und als klassisches Skript
   (window.JCGoogleCast). */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory(require('./handoff'), require('./server-addresses'));
  else root.JCGoogleCast = factory(root.JCHandoff, root.JCServerAddresses);
})(typeof self !== 'undefined' ? self : this, function (Handoff, Addresses) {
  'use strict';

  const TICKS = Handoff.TICKS_PER_SECOND;
  /** Kennung des Empfaengers bei Google. */
  const RECEIVER = 'F007D354';
  const NS = Object.freeze({ receiver: 'urn:x-cast:com.google.cast.receiver', media: 'urn:x-cast:com.google.cast.media', jellyfin: 'urn:x-cast:com.connectsdk' });
  /** So viele Folgen gehen hoechstens als Warteschlange mit: eine Nachricht darf 64 KB nicht ueberschreiten. */
  const QUEUE_MAX = 100;
  /** Mehr Datenrate (bit/s) verlangt die App fuer kein Geraet, auch ohne Grenze. */
  const BITRATE_MAX = 120e6;
  /**
   * Einen Titel mit dieser Kennung gibt es auf keinem Server. Er steht am Ende jeder Warteschlange: folgte auf den letzten nichts, legte der Empfaenger seinen
   * Startbildschirm ueber einen neuen Film, der inzwischen laeuft (Pruefstand, 27.12.2026).
   */
  const NO_ITEM = 'f'.repeat(32);

  // ---------- Nachrichten an den Empfaenger ----------

  /** Der Empfaenger, den das Konto verlangt (eine Jellyfin-Einstellung), sonst der uebliche. me: Antwort auf /Users/Me. */
  const receiverId = (me) => {
    const own = me?.Configuration?.CastReceiverId;
    return /^[0-9A-F]{8}$/i.test(own ?? '') ? own.toUpperCase() : RECEIVER;
  };

  const SPELLED = { ä: 'ae', ö: 'oe', ü: 'ue', Ä: 'Ae', Ö: 'Oe', Ü: 'Ue', ß: 'ss', æ: 'ae', Æ: 'Ae', ø: 'o', Ø: 'O', œ: 'oe', Œ: 'Oe', ł: 'l', Ł: 'L' };
  /** Der Empfaenger streicht aus dem Namen des Geraets alles ausser diesen Zeichen. Umgeschrieben bleibt er lesbar ("Kueche" statt "Kche"), und leer wird er nie. */
  const receiverName = (name) =>
    String(name ?? '').normalize('NFC').replace(/[^\x00-\x7f]/g, (c) => SPELLED[c] ?? c).normalize('NFD').replace(/[^\w\s]/g, '').replace(/\s+/g, ' ').trim() || 'Chromecast';
  /** So heisst das Geraet beim Server (DeviceId): der Empfaenger bildet sie aus dem Namen, den er bekam. */
  const serverDeviceId = (name) => btoa(String(name ?? '').replace(/[^\w\s]|[^\x00-\xff]/g, ''));

  /**
   * Eine Nachricht an den Empfaenger. Mit jeder stellt er sich auf Server und Konto des Absenders um: who muss deshalb eine ganze Uebertragung lang gleich
   * bleiben. command nur aus der Liste im Plan: einen unbekannten Befehl behandelt er als "Abspielen". Ohne maxBitrate misst er erst die Leitung, das dauert bis zu
   * fuenf Sekunden und kommt viel zu niedrig heraus.
   */
  const message = (command, options, who) => ({
    command, options, userId: who.userId, deviceId: who.deviceId, accessToken: who.token, serverAddress: who.url, serverId: who.serverId, serverVersion: who.serverVersion,
    receiverName: receiverName(who.device), maxBitrate: who.maxBitrate
  });

  /**
   * Immer alle Felder: was fehlt, behielte er vom Titel davor. Eintraege ohne Type, sonst reihte er bei einer einzelnen Folge selbst weitere ein. Die Spuren gelten
   * nur mit einer Fassung; hat der Titel eine einzige, heisst sie wie er.
   */
  const playOptions = ({ ids, startTicks, mediaSourceId, audioIndex, subtitleIndex }) => ({
    items: [...ids, NO_ITEM].map((Id) => ({ Id })), startIndex: 0, startPositionTicks: Math.round(startTicks) || 0, mediaSourceId: mediaSourceId ?? ids[0],
    audioStreamIndex: audioIndex ?? null, subtitleStreamIndex: subtitleIndex ?? null
  });

  // ---------- Was das Geraet meldet ----------

  /** Die App, die auf dem Geraet laeuft (RECEIVER_STATUS); null, wenn keine laeuft. ours: der Empfaenger, der gebraucht wird, und er nimmt Nachrichten an. */
  function appOf(payload, receiver = RECEIVER) {
    const app = payload?.status?.applications?.[0];
    if (!app) return null;
    const ours = app.appId === receiver && !!app.transportId && (app.namespaces ?? []).some((n) => n.name === NS.jellyfin);
    return { ours, idle: !!app.isIdleScreen, name: app.displayName || null, sessionId: app.sessionId, transportId: app.transportId };
  }

  /** Lautstaerke des Geraets (RECEIVER_STATUS); fixed: sie laesst sich nur mit der Fernbedienung aendern. */
  function volumeOf(payload) {
    const v = payload?.status?.volume;
    if (!v || !Number.isFinite(v.level)) return null;
    return { level: Math.min(1, Math.max(0, v.level)), muted: !!v.muted, fixed: v.controlType === 'fixed', step: v.stepInterval > 0 ? v.stepInterval : 0.05 };
  }

  /** Die Nummer index, wenn sie Untertitel nennt, die im Bild stehen muessen, sonst null. */
  const burnedIn = (texts, index) => (index != null && index >= 0 && !texts.includes(index) ? index : null);

  const PHASES = { PLAYING: 'playing', PAUSED: 'paused', BUFFERING: 'buffering', LOADING: 'loading' };

  /**
   * Der Medienstand (MEDIA_STATUS), null ohne: phase 'loading' | 'playing' | 'paused' | 'buffering' | 'idle' (dann ended: FINISHED, CANCELLED, INTERRUPTED,
   * ERROR). id (mediaSessionId) ist nach jedem Laden eine neue und trennt so den alten Stand vom neuen. before: der Stand davor; was gespielt wird (media),
   * nennt das Geraet nur, wenn es sich aendert. Waehrend der naechste Titel laedt, steht er in extendedStatus.
   * Untertitel: Textspuren (texts) blendet das Geraet selbst ein und aus, die anderen brennt der Server ins Bild (burned). text: die Textspur, die zu sehen ist, -1
   * ohne, null, solange das Geraet dazu nichts sagt. Beides zugleich gibt es auch, wenn nach dem Laden eine Textspur des Titels davor stehen blieb.
   */
  function mediaOf(payload, before = null, now = Date.now()) {
    const raw = payload?.status?.[0];
    if (!raw) return null;
    const coming = raw.extendedStatus?.playerState === 'LOADING' ? raw.extendedStatus : null;
    const id = coming?.mediaSessionId ?? raw.mediaSessionId;
    const same = before?.id === id ? before : null;
    const media = (coming ? coming.media : raw.media) ?? same?.media ?? null;
    const custom = media?.customData ?? {};
    const texts = (media?.tracks ?? []).filter((t) => t.type === 'TEXT').map((t) => t.trackId);
    const active = (coming ? null : raw.activeTrackIds) ?? same?.active ?? null;
    const text = active && (active.find((track) => texts.includes(track)) ?? -1);
    const burned = burnedIn(texts, custom.subtitleStreamIndex);
    const phase = coming ? 'loading' : PHASES[raw.playerState] ?? 'idle';
    // Einen umgewandelten Strom ohne Liste zaehlt der Empfaenger ab der Stelle, an der er begann
    const from = custom.canClientSeek === false ? Number(custom.startPositionTicks) || 0 : 0;
    const runTimeTicks = Number(custom.runtimeTicks) || Math.round((Number(media?.duration) || 0) * TICKS);
    return {
      id, media, phase, ended: phase === 'idle' ? raw.idleReason ?? null : null,
      itemId: custom.itemId ?? null, mediaSourceId: custom.mediaSourceId ?? null, playSessionId: custom.playSessionId ?? null, audioIndex: custom.audioStreamIndex ?? null,
      subtitleIndex: burned ?? text, active, texts, text, burned,
      positionTicks: from + Math.round((Number(coming ? 0 : raw.currentTime) || 0) * TICKS), rate: Number(raw.playbackRate) || 1, runTimeTicks,
      canSeek: custom.canSeek !== false && runTimeTicks > 0, clientSeek: custom.canClientSeek !== false, at: now
    };
  }

  /**
   * Hat der Absender mit dem Zugang token geladen, was dort steht? Mehrere Absender teilen sich einen Empfaenger, und auch ein anderer kann denselben Titel oder die
   * naechste Folge starten. Der Zugang steht in der Adresse des Stroms; fehlt er dort (etwa bei .strm), sagt nur die Nummer des Titels etwas. Nur vergleichen, nie
   * protokollieren.
   */
  function isLoadedBy(m, token) {
    const address = String(m.media?.contentId ?? '');
    return !/api_?key=/i.test(address) || address.includes(token);
  }

  /** Die Stelle jetzt: waehrend es laeuft, zaehlt sie seit der Meldung weiter. */
  function positionAt(m, now = Date.now()) {
    const ran = m.phase === 'playing' ? Math.max(0, now - m.at) * m.rate * (TICKS / 1000) : 0;
    return Math.round(m.runTimeTicks > 0 ? Math.min(m.runTimeTicks, m.positionTicks + ran) : m.positionTicks + ran);
  }

  /** Der laufende Titel in der Form von Jellyfin, aus dem, was das Geraet anzeigt: fuer eine fremde Uebertragung, deren Eintrag dieses Konto nicht lesen darf. */
  function itemOf(m) {
    const meta = m?.media?.metadata ?? {};
    if (!m?.itemId) return null;
    const episode = meta.metadataType === 2 || !!meta.seriesTitle;
    return { Id: m.itemId, Type: episode ? 'Episode' : 'Movie', Name: meta.title, SeriesName: meta.seriesTitle, ParentIndexNumber: meta.season, IndexNumber: meta.episode, RunTimeTicks: m.runTimeTicks };
  }

  /** Die Uebertragung als Sitzung in der Form von handoff.js: so gelten itemLines, titleId, titleThumb und livePositionTicks unveraendert. */
  function sessionOf({ device, userId, item, positionTicks, isPaused, now = Date.now() }) {
    const raw = {
      Id: 'gcast', UserId: userId, DeviceId: serverDeviceId(receiverName(device)), DeviceName: device, Client: 'Chromecast', SupportsRemoteControl: true, NowPlayingItem: item,
      PlayState: { PositionTicks: positionTicks, IsPaused: isPaused }
    };
    return { ...Handoff.normalizeSession(raw), lastActivity: now };
  }

  /** "Harbor Lights · S1 · E2" oder der Filmtitel, fuer Fragen und Fehlertexte. */
  const titleOf = (item) => (item ? Handoff.titleLine(Handoff.normalizeSession({ Id: 'gcast', NowPlayingItem: item })) : null);

  /**
   * Ist diese Sitzung des Servers die Uebertragung, die schon als Kapsel dasteht (state: gcast:state)? "Laeuft gerade" zaehlt sie nicht noch einmal. Hat eine
   * andere App sie gestartet, schickte die den Namen womoeglich, wie er ist.
   */
  function isOwnCast(session, state) {
    const name = state?.session?.deviceName;
    return !!name && !!session?.deviceId && [receiverName(name), name].some((n) => session.deviceId === serverDeviceId(n));
  }

  /**
   * Muss das Geraet neu laden, damit es das Gewaehlte spielt? Fassung, Ton und Untertitel im Bild lassen sich nicht umschalten, Textspuren schon (textTracks). Was
   * nicht genannt ist, ist recht. In der Warteschlange waehlt der Server je Folge neu.
   */
  const needsReload = (m, { mediaSourceId, audioIndex, subtitleIndex }) =>
    (!!m.mediaSourceId && !!mediaSourceId && m.mediaSourceId !== mediaSourceId) ||
    (audioIndex != null && m.audioIndex != null && m.audioIndex !== audioIndex) ||
    (subtitleIndex != null && burnedIn(m.texts, subtitleIndex) !== m.burned);
  /** Die Textspur, die zu den gewaehlten Untertiteln gehoert; -1: keine (aus, oder sie stehen im Bild). */
  const textOf = (m, subtitleIndex) => (m.texts.includes(subtitleIndex) ? subtitleIndex : -1);
  /** activeTrackIds, mit denen nur die Textspur text zu sehen ist: neben ihnen kann dort auch die Bildspur stehen. */
  const textTracks = (m, text) => [...(m.active ?? []).filter((id) => !m.texts.includes(id)), ...(text >= 0 ? [text] : [])];

  // ---------- Das Ende am Server ----------

  /**
   * Hat der Server die Stop-Meldung des Empfaengers abgelehnt? ticks: die Stelle, die er dabei nannte. Er rechnet sie aus Sekunden um, manchmal mit Rest, und den
   * nimmt der Server nicht. Dann haelt der die Wiedergabe noch Minuten fuer laufend, deshalb meldet die App das Ende selbst (stopped).
   */
  const isRefused = (ticks) => typeof ticks === 'number' && !Number.isInteger(ticks);
  /** Die Meldung fuer den Server, dass der Titel m an der Stelle positionTicks zu Ende ist. */
  const stopped = (m, positionTicks) => ({ ItemId: m.itemId, MediaSourceId: m.mediaSourceId, PlaySessionId: m.playSessionId, PositionTicks: Math.round(positionTicks) });
  /** In wessen Namen: die Angaben, unter denen der Server den Empfaenger kennt. An "Chromecast" erkennt er auch, dass das Token einem anderen Geraet gehoert. */
  const identity = (device) => ({ client: 'Chromecast', device: receiverName(device), deviceId: serverDeviceId(receiverName(device)) });

  // ---------- Welche Adresse der Chromecast bekommt ----------
  // Er steht im selben Netz wie diese App, fragt aber meist Googles DNS und kennt weder "localhost" noch Namen, die nur das Heimnetz kennt, noch ein VPN

  const parse = (address) => {
    try {
      const url = new URL(address);
      return /^https?:$/.test(url.protocol) && url.hostname ? url : null;
    } catch {
      return null;
    }
  };
  const withHost = (url, host) => {
    const out = new URL(url);
    out.hostname = host;
    return out.href.replace(/\/+$/, '');
  };
  const isIp = (host) => /^\d+\.\d+\.\d+\.\d+$/.test(host) || host.startsWith('[');
  const isLoopback = (host) => /^(localhost|.+\.localhost|127\.\d+\.\d+\.\d+|\[::1\])$/i.test(host);
  /** Enger als bitrate.js ipIsPrivate, das auch 127.x und 169.254.x zum Heimnetz zaehlt. */
  const isPrivate = (ip) => /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip);
  /** Tailscale (100.64.0.0/10) und Adressen, die sich eine Netzwerkkarte ohne Router selbst gibt: erreicht der Fernseher fast nie. */
  const isWeak = (ip) => /^(100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.|169\.254\.)/.test(ip);

  /**
   * Unter welchen Adressen der Chromecast den Server versuchen soll, eine nach der anderen: { url, plain }. Jede wird erst ermittelt, wenn die davor nicht ging.
   * plain: unverschluesselt, obwohl diese App ueber https verbunden ist; das geht nur mit Zustimmung und nur im eigenen Netz.
   * @param {object} o used: die Adresse, die diese App benutzt; other: die zweite des Profils; home: LocalAddress des Servers; serverId; localAddress: die eigene
   *   Adresse dieses Rechners im Netz des Geraets; worked: was mit diesem Geraet und Server zuletzt ging; plainOk: fuer diesen Server hat der Nutzer schon zugestimmt
   * @param {object} d resolve(host) -> IP-Adressen; probe(url) -> { id } des Servers dort, { untrusted: true } bei einem Zertifikat, dem sonst niemand traut
   *   (der Chromecast lehnt es immer ab), sonst null
   */
  async function* addresses({ used, other, home, serverId, localAddress, worked, plainOk = false }, { resolve, probe }) {
    const secure = parse(used)?.protocol === 'https:';
    const offered = [];
    const weak = [];
    const isNew = (url) => !!url && !offered.some((o) => Addresses.same(o, url)) && offered.push(url) > 0;
    const isPlain = (url) => secure && parse(url).protocol === 'http:';
    const answers = async (url) => Addresses.sameId((await probe(url))?.id, serverId);
    const ipsOf = async ({ hostname }) => {
      if (isIp(hostname)) return [hostname];
      const ips = (await resolve(hostname)) ?? [];
      return ips.includes(localAddress) ? [localAddress] : ips; // dieser Rechner: von den Adressen seiner Karten zaehlt die im Netz des Geraets
    };
    /** Unverschluesselt nur dorthin, wo der Name ausschliesslich ins eigene Netz zeigt: so sagt es die Frage an den Nutzer. */
    async function* offer(url) {
      const plain = isPlain(url);
      const ips = plain ? await ipsOf(parse(url)) : null;
      if (!plain || (ips.length && ips.every(isPrivate))) yield { url, plain };
    }

    /** So, wie der Chromecast sie kennen kann; null: keine fuer ihn. Die benutzte (sure) antwortet hier ja; dort zaehlt nur noch, ob ihr Zertifikat gilt. */
    const forDevice = async (address, sure) => {
      const url = parse(address);
      if (!url) return null;
      if (isLoopback(url.hostname)) {
        const own = localAddress ? withHost(url, localAddress) : null;
        return own && (await answers(own)) ? own : null;
      }
      const ips = await ipsOf(url);
      if (url.protocol === 'http:' && !isIp(url.hostname)) {
        for (const ip of ips.filter(isPrivate)) if (await answers(withHost(url, ip))) return withHost(url, ip);
      }
      if (!sure || url.protocol === 'https:') {
        const found = await probe(address);
        if (found?.untrusted || (!sure && !Addresses.sameId(found?.id, serverId))) return null;
      }
      if (!ips.length || !ips.every(isWeak)) return address;
      weak.push(address);
      return null;
    };

    // Was zuletzt ging; unverschluesselt aber erst nach den sicheren, solange dem niemand zugestimmt hat
    if (worked && (plainOk || !isPlain(worked)) && (await answers(worked)) && isNew(worked)) yield* offer(worked);
    for (const address of [used, other]) {
      const url = await forDevice(address, address === used);
      if (isNew(url)) yield* offer(url);
    }
    // Im Heimnetz, wie der Server sich selbst nennt, oder an seinem ueblichen Port. In einem Container nennt er eine Adresse, die nur dort gilt: deshalb zuletzt
    const real = (url) => !!url && !isLoopback(url.hostname);
    const known = [used, other, home].map(parse).filter(real);
    const lan = (await Promise.all(known.map(ipsOf))).flat().filter(isPrivate).map((ip) => `http://${ip}:8096`);
    for (const url of [...(real(parse(home)) ? [home] : []), ...lan, worked]) if (isNew(url) && (await answers(url))) yield* offer(url);
    for (const url of weak) if (isNew(url)) yield* offer(url);
  }

  return {
    RECEIVER, NS, QUEUE_MAX, BITRATE_MAX, NO_ITEM, receiverId, receiverName, serverDeviceId, message, playOptions, appOf, volumeOf, mediaOf, isLoadedBy, positionAt, itemOf, sessionOf,
    titleOf, isOwnCast, needsReload, textOf, textTracks, isRefused, stopped, identity, addresses
  };
});
