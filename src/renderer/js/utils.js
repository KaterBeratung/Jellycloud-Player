import { getLocale } from './i18n.js';

const TICKS = 10_000_000;
export const ticksToSec = (ticks) => (ticks || 0) / TICKS;

export function debounce(fn, ms) {
  let timer;
  const wrapped = (...args) => {
    clearTimeout(timer);
    timer = setTimeout(() => fn(...args), ms);
  };
  wrapped.cancel = () => clearTimeout(timer);
  return wrapped;
}

// Laufzeit und Uhrzeit schreibt allein src/shared/format.js (window.JCFormat), wie in der Apple-App eine Stelle fuer alle Ansichten
const Format = window.JCFormat;

/** 6720 s -> "1 Std. 52 Min.", 2700 s -> "45 Min." (leer ohne Laufzeit) */
export const fmtDuration = (sec) => Format.runtime(sec, getLocale()) ?? '';

function clockTime(date) {
  return new Intl.DateTimeFormat(getLocale(), { hour: '2-digit', minute: '2-digit' }).format(date);
}

export function endsAt(remainingSec) {
  return clockTime(new Date(Date.now() + remainingSec * 1000));
}

/** 80 -> "80 %" (deutsch, mit geschuetztem Leerzeichen), "80%" (englisch) */
export const fmtPercent = (value) => new Intl.NumberFormat(getLocale(), { style: 'percent', maximumFractionDigits: 0 }).format(value / 100);

/** Datenrate ("12,5 Mbit/s", "640 kbit/s"; leer ohne Angabe) */
export function fmtBitrate(bps) {
  if (!bps) return '';
  return bps >= 1e6 ? `${new Intl.NumberFormat(getLocale(), { maximumFractionDigits: 1 }).format(bps / 1e6)} Mbit/s` : `${Math.round(bps / 1e3)} kbit/s`;
}

/** Groesse einer Datei ("4,27 GB"; dieselbe Schreibweise wie im Informationsblock der Detailseite, src/shared/detail-facts.js). */
export const fmtSize = (bytes) => window.JCDetailFacts.size(bytes, getLocale()) ?? '';

export function langName(code) {
  if (!code || code === 'und') return '';
  try {
    return new Intl.DisplayNames([getLocale()], { type: 'language' }).of(code) ?? code;
  } catch {
    return code;
  }
}

/** Lokale Persistenz fuer kleine UI-Praeferenzen (Sortierung etc.). Faellt still auf Speicher zurueck. */
const memory = new Map();
export const store = {
  get(key, fallback) {
    try {
      const v = localStorage.getItem(`jc:${key}`);
      return v === null ? fallback : JSON.parse(v);
    } catch {
      return memory.has(key) ? memory.get(key) : fallback;
    }
  },
  set(key, value) {
    memory.set(key, value);
    try {
      localStorage.setItem(`jc:${key}`, JSON.stringify(value));
    } catch {
      /* z.B. Speicher gesperrt */
    }
  },
  remove(key) {
    memory.delete(key);
    try {
      localStorage.removeItem(`jc:${key}`);
    } catch {
      /* z.B. Speicher gesperrt */
    }
  },
  /** Der Wert zieht unter einen anderen Schluessel um; ohne Wert bleibt alles, wie es ist. */
  move(from, to) {
    const value = store.get(from, null);
    if (value === null) return;
    store.set(to, value);
    store.remove(from);
  },
  /** Alle Schluessel mit diesem Anfang (ohne "jc:"). */
  keys(prefix) {
    try {
      return Object.keys(localStorage)
        .filter((k) => k.startsWith(`jc:${prefix}`))
        .map((k) => k.slice(3));
    } catch {
      return [...memory.keys()].filter((k) => k.startsWith(prefix));
    }
  }
};
