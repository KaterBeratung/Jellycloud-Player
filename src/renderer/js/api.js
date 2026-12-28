import { askSeerr, askServer, connectionInUse, explainRefusal } from './connection.js';

const keyOf = (method, args) => `${String(method)} ${JSON.stringify(args)}`;

/**
 * Duenne Schicht ueber window.jc: alle Jellyfin-Aufrufe laufen im Hauptprozess (Token verlaesst ihn nie). Lehnt Jellyfin ab (401), sieht sie nach, was es heisst,
 * bevor der Fehler die Seite erreicht: ist die Anmeldung abgelaufen, steht dann schon die Anmeldeseite, und keine Seite meldet es selbst. Einen Umzug des
 * Servers macht der Aufruf mit, und einen Ausfall bemerkt er (askServer).
 */
export const api = new Proxy(
  {},
  {
    get:
      (_t, method) =>
      (...args) =>
        askServer(async () => {
          const via = connectionInUse();
          try {
            return await window.jc.api(String(method), ...args);
          } catch (e) {
            throw await explainRefusal(e, via);
          }
        }, keyOf(method, args))
  }
);

/** Dasselbe fuer Seerr und die Top 10 (window.jc.seerrDiscover, topTen …): jeder Aufruf bemerkt einen Ausfall, auch wenn die Seite den Fehler verschluckt. */
export const seerrApi = new Proxy(
  {},
  {
    get:
      (_t, method) =>
      (...args) =>
        askSeerr(() => window.jc[method](...args), keyOf(method, args))
  }
);

const IDS_PER_REQUEST = 60;
/** Die Eintraege zu diesen Kennungen, in deren Reihenfolge; was es nicht mehr gibt, fehlt. In Bloecken: eine Adresse ueber 8 KB lehnt der Server ab. */
export async function itemsById(ids) {
  const blocks = [];
  for (let i = 0; i < ids.length; i += IDS_PER_REQUEST) blocks.push(ids.slice(i, i + IDS_PER_REQUEST));
  const answers = await Promise.all(blocks.map((b) => api.getItems({ ids: b.join(',') })));
  const found = new Map(answers.flatMap((r) => r.Items ?? []).map((item) => [item.Id, item]));
  return ids.map((id) => found.get(id)).filter(Boolean);
}

/**
 * Bilder werden als jellycloud://-Adressen genannt. Im Desktop-Programm holt sie ein Protokoll im Hauptprozess (mit Zugangsdaten und Bildspeicher),
 * in der Web-/Handy-Fassung macht window.jc.mapImage (src/web/jc-web.js) daraus die Adresse des Servers.
 */
const mapImage = (url) => (window.jc.mapImage ? window.jc.mapImage(url) : url);

const TMDB_PATH = /^\/[\w-]{8,64}\.(?:jpg|jpeg|png|webp)$/;
/** Bild von TMDB (Plakat, Foto; size etwa "w342") zu dem Pfad, den Seerr nennt; ohne Bild oder mit einem Pfad anderer Form null. */
export const tmdbImage = (size, file) => (typeof file === 'string' && TMDB_PATH.test(file) ? { url: mapImage(`jellycloud://tmdb/${size}${file}`), hash: null } : null);

/** Bild-URL ueber das jellycloud://-Protokoll, das im Hauptprozess authentifiziert und cached. */
export function imgUrl(id, type, { w, h, tag, q = 88, idx } = {}) {
  const p = new URLSearchParams();
  if (w) p.set('maxWidth', Math.round(w));
  if (h) p.set('maxHeight', Math.round(h));
  if (tag) p.set('tag', tag);
  p.set('quality', q);
  return mapImage(`jellycloud://img/${id}/${type}${idx != null ? `/${idx}` : ''}?${p}`);
}

function hashOf(item, type, tag) {
  const m = item.ImageBlurHashes?.[type];
  if (!m) return null;
  return (tag && m[tag]) || Object.values(m)[0] || null;
}

export function posterOf(item, w = 360) {
  const tag = item.ImageTags?.Primary;
  if (tag) return { url: imgUrl(item.Id, 'Primary', { w, tag }), hash: hashOf(item, 'Primary', tag) };
  if (item.SeriesId && item.SeriesPrimaryImageTag) return { url: imgUrl(item.SeriesId, 'Primary', { w, tag: item.SeriesPrimaryImageTag }), hash: null };
  return null;
}

/** 16:9-Bild: bei Episoden zuerst der Screenshot, bei Filmen zuerst Thumb/Backdrop. */
export function landscapeOf(item, w = 640) {
  const tags = item.ImageTags ?? {};
  const candidates = {
    primary: () => tags.Primary && { url: imgUrl(item.Id, 'Primary', { w, tag: tags.Primary }), hash: hashOf(item, 'Primary', tags.Primary) },
    thumb: () => tags.Thumb && { url: imgUrl(item.Id, 'Thumb', { w, tag: tags.Thumb }), hash: hashOf(item, 'Thumb', tags.Thumb) },
    backdrop: () => item.BackdropImageTags?.[0] && { url: imgUrl(item.Id, 'Backdrop', { w, tag: item.BackdropImageTags[0] }), hash: hashOf(item, 'Backdrop', item.BackdropImageTags[0]) },
    parentBackdrop: () => item.ParentBackdropItemId && item.ParentBackdropImageTags?.[0] && { url: imgUrl(item.ParentBackdropItemId, 'Backdrop', { w, tag: item.ParentBackdropImageTags[0] }), hash: hashOf(item, 'Backdrop', item.ParentBackdropImageTags[0]) },
    parentThumb: () => item.ParentThumbItemId && item.ParentThumbImageTag && { url: imgUrl(item.ParentThumbItemId, 'Thumb', { w, tag: item.ParentThumbImageTag }), hash: null }
  };
  const order = item.Type === 'Episode' ? ['primary', 'thumb', 'backdrop', 'parentBackdrop', 'parentThumb'] : ['thumb', 'backdrop', 'parentBackdrop', 'parentThumb', 'primary'];
  for (const k of order) {
    const r = candidates[k]();
    if (r) return r;
  }
  return null;
}

export function backdropOf(item, w = 1920) {
  const own = item.BackdropImageTags?.[0];
  if (own) return { url: imgUrl(item.Id, 'Backdrop', { w, tag: own, q: 82 }), hash: hashOf(item, 'Backdrop', own) };
  if (item.ParentBackdropItemId && item.ParentBackdropImageTags?.[0]) {
    return { url: imgUrl(item.ParentBackdropItemId, 'Backdrop', { w, tag: item.ParentBackdropImageTags[0], q: 82 }), hash: hashOf(item, 'Backdrop', item.ParentBackdropImageTags[0]) };
  }
  return null;
}

export function logoOf(item, w = 640) {
  if (item.ImageTags?.Logo) return { url: imgUrl(item.Id, 'Logo', { w, tag: item.ImageTags.Logo, q: 90 }) };
  if (item.ParentLogoItemId && item.ParentLogoImageTag) return { url: imgUrl(item.ParentLogoItemId, 'Logo', { w, tag: item.ParentLogoImageTag, q: 90 }) };
  return null;
}

export function personImage(person, w = 240) {
  if (!person.PrimaryImageTag) return null;
  return { url: imgUrl(person.Id, 'Primary', { w, tag: person.PrimaryImageTag }) };
}

const FOLDER_TYPES = new Set(['Folder', 'CollectionFolder', 'BoxSet', 'UserView', 'Playlist']);
export const isFolder = (item) => FOLDER_TYPES.has(item.Type);

export function itemHref(item) {
  if (isFolder(item)) return `#/library/${item.Id}`;
  if (item.Type === 'Season') return `#/item/${item.SeriesId ?? item.Id}?season=${item.Id}`;
  return `#/item/${item.Id}`;
}
