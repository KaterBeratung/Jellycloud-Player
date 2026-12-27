'use strict';

/**
 * Sucht Google-Cast-Geraete im eigenen Netz (mDNS, Dienst _googlecast._tcp.local; Plan-Chromecast Abschnitt 6). Gesucht wird nur zwischen start() und stop().
 * - Je Netzwerkkarte ein Socket auf deren Adresse und einem freien Port, nie 5353 oder 0.0.0.0: das wuerde als Server gelten, und Windows fragte mit seinem
 *   Firewall-Fenster. An einen solchen Port antworten die Geraete direkt (RFC 6762, 6.7).
 * - Eine Karte, die nicht sendet (VPN, Adapter ohne Netz), stoert die anderen nicht und bekommt in der naechsten Runde eine neue Gelegenheit.
 * - Die Antworten eines Geraets kommen in Stuecken und in beliebiger Reihenfolge; was fehlt, wird einmal je Runde nachgefragt.
 */
const dgram = require('node:dgram');
const os = require('node:os');
const { EventEmitter } = require('node:events');

const SERVICE = ['_googlecast', '_tcp', 'local'];
const TYPE = { A: 1, PTR: 12, TXT: 16, SRV: 33 };
const TIMINGS = { rounds: [0, 250, 1000, 3000, 7000], every: 15_000, gone: 50_000 }; // Fragen seit dem Start, danach regelmaessig; so lange gilt eine Antwort
const VIDEO = 1; // Bit in "ca": hat ein Bild (Lautsprecher haben keins)
const GROUP = 'Google Cast Group'; // mehrere Lautsprecher als ein Geraet
const MOST = 200; // mehr Geraete gibt es in keinem Haus: wer das Netz mit erfundenen fuellt, soll die Suche nicht lahmlegen

// Namen sind Listen ihrer Teile (ein Teil darf Punkte enthalten), je Byte ein Zeichen: so geht ein Name genau so zurueck, wie er kam
const keyOf = (labels) => labels.join('.').toLowerCase(); // Gross und Klein zaehlt im DNS nicht

/** Eine Frage nach mehreren Namen. `unicast`: Bitte um eine direkte Antwort; manche Geraete antworten nur mit, manche nur ohne diese Bitte. */
function encodeQuery(questions, unicast = false) {
  const head = Buffer.alloc(12);
  head.writeUInt16BE(questions.length, 4);
  const parts = [head];
  for (const { name, type } of questions) {
    for (const label of name) parts.push(Buffer.from([label.length]), Buffer.from(label, 'latin1'));
    parts.push(Buffer.from([0, 0, type, unicast ? 0x80 : 0, 1]));
  }
  return Buffer.concat(parts);
}

/**
 * Liest die Eintraege einer Antwort; unbekannte Arten fehlen, ein kaputtes Paket wirft.
 * @returns {{name:string[], type:number, ttl:number, data:any}[]} data: A Adresse, PTR Name, SRV { host, port }, TXT Objekt mit kleinen Schluesseln
 */
function decodeAnswer(buf) {
  if (!(buf.readUInt8(2) & 0x80)) return []; // eine Frage, keine Antwort
  let at = 12;
  const need = (end) => {
    if (end > buf.length) throw new Error('Paket zu kurz');
    return end;
  };
  // Liest einen Namen ab `at`. Ein Zeiger darf nur auf eine Stelle vor dem gerade gelesenen Stueck zeigen: so endet jede Kette, auch eine boeswillige. Laenger als
  // 255 Byte ist im DNS kein Name; ohne diese Grenze liesse sich ein einziges Paket bauen, an dem der Rechner sekundenlang liest.
  const readName = () => {
    const labels = [];
    let pos = at;
    let start = at;
    let after = 0;
    let length = 1;
    for (;;) {
      const size = buf.readUInt8(pos);
      if (size >= 0xc0) {
        after ||= pos + 2;
        pos = buf.readUInt16BE(pos) & 0x3fff;
        if (pos >= start) throw new Error('Zeiger im Kreis');
        start = pos;
        continue;
      }
      if (size > 63) throw new Error('Unbekannte Art von Name');
      const end = need(pos + 1 + size);
      if (!size) {
        at = after || end;
        return labels;
      }
      if ((length += 1 + size) > 255) throw new Error('Name zu lang');
      labels.push(buf.toString('latin1', pos + 1, end));
      pos = end;
    }
  };
  const readText = (end) => {
    const values = {};
    while (at < end) {
      const size = buf[at];
      const entry = buf.toString('utf8', at + 1, Math.min(end, at + 1 + size));
      const sign = entry.indexOf('=');
      if (sign > 0) values[entry.slice(0, sign).toLowerCase()] ??= entry.slice(sign + 1);
      at += 1 + size;
    }
    return values;
  };
  for (let n = buf.readUInt16BE(4); n > 0; n--) {
    readName();
    at += 4;
  }
  const records = [];
  for (let n = buf.readUInt16BE(6) + buf.readUInt16BE(8) + buf.readUInt16BE(10); n > 0; n--) {
    const name = readName();
    const type = buf.readUInt16BE(at);
    const ttl = buf.readUInt32BE(at + 4);
    const size = buf.readUInt16BE(at + 8);
    at += 10;
    const end = need(at + size);
    let data;
    if (type === TYPE.A && size === 4) data = buf.subarray(at, end).join('.');
    else if (type === TYPE.PTR) data = readName();
    else if (type === TYPE.TXT) data = readText(end);
    else if (type === TYPE.SRV) {
      const port = buf.readUInt16BE(at + 4);
      at += 6;
      data = { host: readName(), port };
    }
    if (data) records.push({ name, type, ttl, data });
    at = end;
  }
  return records;
}

class CastDiscovery extends EventEmitter {
  /**
   * @param {object} [options]
   * @param {typeof os.networkInterfaces} [options.interfaces]
   * @param {() => dgram.Socket} [options.createSocket]
   * @param {{address:string, port:number}} [options.target] wohin die Fragen gehen (Tests: ein nachgebautes Geraet auf 127.0.0.1, nie ins Netz)
   * @param {{rounds?:number[], every?:number, gone?:number}} [options.timings] in ms (Tests kuerzer)
   */
  constructor(options = {}) {
    super();
    const { interfaces = os.networkInterfaces, createSocket = () => dgram.createSocket('udp4'), target = { address: '224.0.0.251', port: 5353 }, timings } = options;
    this.options = options;
    this.interfaces = interfaces;
    this.createSocket = createSocket;
    this.target = target;
    this.timings = { ...TIMINGS, ...timings };
    this.sockets = new Map(); // Adresse der Karte -> Socket
    this.instances = new Map(); // Name -> { labels, seen, sender, host, port, txt }: was von einem Geraet bisher ankam
    this.hosts = new Map(); // Rechnername -> Adresse
    this.asked = new Set(); // in dieser Runde schon nachgefragt: zwei Geraete duerfen sich nicht hochschaukeln
    this.found = [];
    this.running = false;
    this.timer = null;
  }

  /** Die gefundenen Geraete mit Bild, nach Namen sortiert; nach stop() der letzte Stand. @returns {{id:string, name:string, model:string, address:string, port:number, app:string|null}[]} */
  get devices() {
    return this.found;
  }

  /** Haengt dieser Rechner an gar keinem Netz? */
  get noNetwork() {
    return this._cards().length === 0;
  }

  start() {
    if (this.running) return;
    this.running = true;
    this._round(0);
  }

  stop() {
    this.running = false;
    clearTimeout(this.timer);
    for (const address of [...this.sockets.keys()]) this._drop(address);
  }

  /** Sucht ein bestimmtes Geraet, hoechstens `ms` lang, mit eigenen Sockets: eine laufende Suche merkt davon nichts. @returns das Geraet oder null */
  find(id, ms = 5000) {
    const search = new CastDiscovery(this.options);
    return new Promise((resolve) => {
      const finish = (device) => {
        clearTimeout(timer);
        search.stop();
        resolve(device ?? null);
      };
      const timer = setTimeout(finish, ms).unref();
      search.on('devices', (devices) => {
        const device = devices.find((d) => d.id === id);
        if (device) finish(device);
      });
      search.start();
    });
  }

  _cards() {
    const all = Object.values(this.interfaces()).flat();
    return all.filter((card) => card.family === 'IPv4' && !card.internal).map((card) => card.address);
  }

  _round(number) {
    const { rounds, every, gone } = this.timings;
    for (const [key, entry] of this.instances) if (performance.now() - entry.seen > gone) this.instances.delete(key);
    const used = new Set([...this.instances.values()].map(({ host }) => host && keyOf(host)));
    for (const host of this.hosts.keys()) if (!used.has(host)) this.hosts.delete(host);
    const cards = this._cards();
    for (const address of this.sockets.keys()) if (!cards.includes(address)) this._drop(address);
    for (const address of cards) if (!this.sockets.has(address)) this._bind(address);
    this.asked.clear();
    this._ask([{ name: SERVICE, type: TYPE.PTR }], number % 2 === 0);
    this.timer = setTimeout(() => this._round(number + 1), number + 1 < rounds.length ? rounds[number + 1] - rounds[number] : every).unref();
    this._publish(); // zuletzt: ein Zuhoerer darf dabei stop() rufen
  }

  _bind(address) {
    const socket = this.createSocket();
    this.sockets.set(address, socket);
    const failed = () => {
      if (this.sockets.get(address) === socket) this._drop(address);
    };
    socket.on('error', failed);
    socket.on('message', (data, { address: sender }) => this._read(data, sender));
    socket.bind({ address, port: 0 }, () => {
      try {
        socket.setMulticastInterface(address); // sonst gingen die Fragen aller Karten ueber dieselbe hinaus
      } catch {
        failed();
      }
    });
  }

  _drop(address) {
    const socket = this.sockets.get(address);
    this.sockets.delete(address);
    try {
      socket.close();
    } catch {
      /* schon zu */
    }
  }

  _ask(questions, unicast) {
    const query = encodeQuery(questions, unicast);
    // Mit Rueckruf wirft ein misslungenes Senden nicht; die naechste Runde versucht es wieder
    for (const socket of this.sockets.values()) socket.send(query, this.target.port, this.target.address, () => {});
  }

  _read(data, sender) {
    let records;
    try {
      records = decodeAnswer(data);
    } catch {
      return; // fremder oder kaputter Verkehr
    }
    const service = keyOf(SERVICE);
    for (const { name, type, ttl, data: value } of records) {
      const key = keyOf(name);
      if (type === TYPE.A) this.hosts.set(key, value);
      else if (type === TYPE.PTR && key === service) {
        if (ttl) this._entry(value, sender);
        else this.instances.delete(keyOf(value)); // das Geraet verabschiedet sich
      } else if (type !== TYPE.PTR && key.endsWith(`.${service}`)) Object.assign(this._entry(name, sender), type === TYPE.TXT ? { txt: value } : value);
    }
    const missing = [];
    for (const { labels, host, port, txt } of this.instances.values()) {
      if (!port) missing.push({ name: labels, type: TYPE.SRV });
      if (!txt) missing.push({ name: labels, type: TYPE.TXT });
      if (host && !this.hosts.has(keyOf(host))) missing.push({ name: host, type: TYPE.A });
    }
    const fresh = missing.filter(({ name, type }) => {
      const key = `${type} ${keyOf(name)}`;
      return !this.asked.has(key) && this.asked.add(key);
    });
    if (fresh.length) this._ask(fresh, true);
    this._publish();
  }

  _entry(labels, sender) {
    const key = keyOf(labels);
    const entry = this.instances.get(key) ?? {};
    if (this.instances.size < MOST) this.instances.set(key, entry);
    return Object.assign(entry, { labels, sender, seen: performance.now() });
  }

  _publish() {
    const byId = new Map(); // ein umbenanntes Geraet meldet sich eine Weile unter zwei Namen: der zuletzt gehoerte gilt
    for (const { txt, host, port, sender } of [...this.instances.values()].sort((a, b) => a.seen - b.seen)) {
      const { id, fn, md = '', ca, st, rs } = txt ?? {};
      if (!id || !fn || !port || md === GROUP || (ca && !(ca & VIDEO))) continue;
      const address = (host && this.hosts.get(keyOf(host))) || sender;
      byId.set(id, { id, name: fn, model: md, address, port, app: st === '1' && rs ? rs : null });
    }
    const devices = [...byId.values()].sort((a, b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id));
    if (JSON.stringify(devices) === JSON.stringify(this.found)) return;
    this.found = devices;
    this.emit('devices', devices);
  }
}

module.exports = { CastDiscovery, encodeQuery, decodeAnswer };
