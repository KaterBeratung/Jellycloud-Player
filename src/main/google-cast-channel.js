'use strict';

/**
 * Verbindung zu einem Google-Cast-Geraet (CASTV2, Plan-Chromecast Abschnitt 6): TLS, darin Rahmen aus vier Byte Laenge und einer Protobuf-Nachricht (CastMessage)
 * mit JSON-Text. Ein Objekt ist genau eine Verbindung: nach dem Ende macht der Benutzer ein neues.
 * - Geantwortet wird erst jemandem, der sich mit CONNECT gemeldet hat: open() meldet uns beim Geraet, join() bei einer App dort (transportId).
 * - Das Zertifikat des Geraets ist immer selbst ausgestellt; ob es echt ist, prueft google-cast-auth.js auf der fertigen Verbindung, bevor irgendetwas anderes
 *   hinausgeht.
 * - Nach 5 s Stille fragt PING, ob es noch da ist, nach weiteren 10 s gilt es als weg. Ein Fernseher, der vom Strom geht, beendet die Verbindung naemlich nie.
 */
const tls = require('node:tls');
const crypto = require('node:crypto');
const { EventEmitter } = require('node:events');
const { CastError, encode, decode } = require('./google-cast-proto');
const auth = require('./google-cast-auth');

const MAX_BODY = 65536; // mehr nimmt kein Geraet an, und mehr schickt auch keins
const TIMINGS = { connect: 10_000, auth: 5000, quiet: 5000, dead: 10_000 };
const PLATFORM = 'receiver-0'; // das Geraet selbst, im Unterschied zu einer App dort
const SENDER = `sender-${crypto.randomUUID()}`; // je Programmlauf gleich: nach einem Abriss sind wir fuer den Empfaenger noch dieselben
const NS = {
  connection: 'urn:x-cast:com.google.cast.tp.connection',
  heartbeat: 'urn:x-cast:com.google.cast.tp.heartbeat',
  auth: 'urn:x-cast:com.google.cast.tp.deviceauth',
  receiver: 'urn:x-cast:com.google.cast.receiver',
  media: 'urn:x-cast:com.google.cast.media'
};

/** Ein Rahmen, fertig zum Senden. `payload`: ein Objekt geht als JSON-Text hinaus, ein Buffer unveraendert. */
function encodeFrame({ source, destination, namespace, payload }) {
  const binary = Buffer.isBuffer(payload);
  // Die ersten fuenf Felder sind Pflicht, auch mit dem Wert 0
  const body = encode([[1, 0], [2, source], [3, destination], [4, namespace], [5, binary ? 1 : 0], [binary ? 7 : 6, binary ? payload : JSON.stringify(payload)]]);
  if (body.length > MAX_BODY) throw new CastError('REFUSED', 'Die Nachricht ist zu gross fuer ein Google-Cast-Geraet');
  const head = Buffer.alloc(4);
  head.writeUInt32BE(body.length);
  return Buffer.concat([head, body]);
}

/** Setzt Nachrichten aus beliebig zerstueckelten Datenbloecken zusammen. */
class FrameParser {
  constructor() {
    this.buf = Buffer.alloc(0);
  }

  /** @returns {{source:string, destination:string, namespace:string, payload:object|Buffer}[]} die vollstaendigen Nachrichten; unlesbare fehlen, ein zu langer Rahmen wirft */
  push(chunk) {
    this.buf = this.buf.length ? Buffer.concat([this.buf, chunk]) : chunk;
    const out = [];
    while (this.buf.length >= 4) {
      const size = this.buf.readUInt32BE(0);
      if (size > MAX_BODY) throw new CastError('CLOSED', 'Unerwartet grosse Nachricht des Geraets');
      if (this.buf.length < 4 + size) break;
      const body = this.buf.subarray(4, 4 + size);
      this.buf = this.buf.subarray(4 + size);
      try {
        const fields = decode(body);
        const last = (number) => fields.get(number)?.at(-1);
        const payload = last(5) === 1 ? last(7) : JSON.parse(String(last(6)));
        if (payload && typeof payload === 'object') out.push({ source: String(last(2)), destination: String(last(3)), namespace: String(last(4)), payload });
      } catch {
        /* unlesbar: die naechste Nachricht faengt trotzdem an der richtigen Stelle an */
      }
    }
    return out;
  }
}

class CastChannel extends EventEmitter {
  /**
   * @param {object} o
   * @param {string} o.address
   * @param {number} o.port
   * @param {typeof tls.connect} [o.connect]
   * @param {typeof auth.authenticate} [o.authenticate]
   * @param {{connect?:number, auth?:number, quiet?:number, dead?:number}} [o.timings] Fristen in ms (Tests kuerzer)
   */
  constructor({ address, port, connect = tls.connect, authenticate = auth.authenticate, timings } = {}) {
    super();
    this.address = address;
    this.port = port;
    this.connect = connect;
    this.authenticate = authenticate;
    this.timings = { ...TIMINGS, ...timings };
    this.socket = null;
    this.opened = false;
    this.reason = null; // warum die Verbindung zu Ende ist (CastError); null, solange sie es nicht ist
    this.waiting = new Map(); // worauf gewartet wird ('tls', 'auth', requestId) -> { resolve, reject, timer }
    this.nextRequest = crypto.randomInt(1, 1_000_000_000);
    this.silence = null;
  }

  /** Verbindet, laesst das Geraet sich ausweisen (ausser `trust`) und meldet uns bei ihm an. Wirft CastError. */
  async open({ trust = false } = {}) {
    try {
      this._dial();
      await this._wait('tls', this.timings.connect, 'UNREACHABLE');
      if (!trust) {
        await this.authenticate((challenge) => {
          this._write('sender-0', PLATFORM, NS.auth, challenge);
          return this._wait('auth', this.timings.auth, 'UNTRUSTED');
        }, this.socket.getPeerX509Certificate().raw);
      }
      this.join(PLATFORM);
    } catch (e) {
      const error = this.reason ?? (e instanceof CastError ? e : new CastError('UNREACHABLE', e.message));
      this._end(error);
      throw error;
    }
    this.opened = true;
    this._listen();
  }

  _dial() {
    if (this.reason) throw this.reason;
    const parser = new FrameParser();
    const broken = (error) => this._end(new CastError(this.opened ? 'CLOSED' : 'UNREACHABLE', error?.message));
    this.socket = this.connect({ host: this.address, port: this.port, rejectUnauthorized: false });
    this.socket.setNoDelay(true);
    this.socket.on('secureConnect', () => this._take('tls')?.resolve());
    this.socket.on('error', broken);
    this.socket.on('close', () => broken());
    this.socket.on('data', (chunk) => {
      if (this.opened) this._listen();
      let messages = [];
      try {
        messages = parser.push(chunk);
      } catch (e) {
        broken(e);
      }
      for (const message of messages) if (!this.reason) this._receive(message); // ein Zuhoerer darf mittendrin schliessen
    });
  }

  /** Eigene Adresse auf dieser Verbindung: unter ihr erreicht das Geraet diesen Rechner. */
  get localAddress() {
    return this.socket?.localAddress ?? null;
  }

  /** Meldet uns bei einer App auf dem Geraet an; erst dann hoert sie zu und schickt uns ihre Meldungen. */
  join(destination) {
    this.send(NS.connection, { type: 'CONNECT' }, destination);
  }

  /** Schickt eine Nachricht ohne Antwort. Wirft CastError: CLOSED nach dem Ende, REFUSED, wenn sie zu gross ist. */
  send(namespace, payload, destination = PLATFORM) {
    this._write(SENDER, destination, namespace, payload);
  }

  /**
   * Schickt eine Anfrage und liefert die erste Antwort darauf (auch eine Ablehnung wie LAUNCH_ERROR: was sie heisst, weiss der Aufrufer). Jede Antwort kommt
   * ausserdem, und zwar vorher, als Ereignis "message", denn sie sagt auch etwas ueber den Stand.
   */
  async request(namespace, payload, destination, { timeout = 5000 } = {}) {
    const requestId = this.nextRequest++;
    this.send(namespace, { ...payload, requestId }, destination);
    return this._wait(requestId, timeout, 'TIMEOUT');
  }

  /** Beendet die Verbindung sofort, auch mitten im Verbinden. */
  close() {
    this._end(null);
  }

  _write(source, destination, namespace, payload) {
    if (this.reason || !this.socket) throw new CastError('CLOSED');
    this.socket.write(encodeFrame({ source, destination, namespace, payload }));
  }

  _wait(key, ms, code) {
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => this._take(key).reject(new CastError(code)), ms).unref();
      this.waiting.set(key, { resolve, reject, timer });
    });
  }

  _take(key) {
    const waiting = this.waiting.get(key);
    if (waiting) clearTimeout(waiting.timer);
    this.waiting.delete(key);
    return waiting;
  }

  _receive({ source, destination, namespace, payload }) {
    if (namespace === NS.auth) this._take('auth')?.resolve(payload);
    else if (namespace === NS.heartbeat) {
      if (payload.type === 'PING') this._write('sender-0', PLATFORM, NS.heartbeat, { type: 'PONG' });
    } else if (namespace === NS.connection && payload.type === 'CLOSE' && source === PLATFORM) this._end(new CastError('REFUSED', 'Das Geraet hat die Verbindung beendet'));
    else if (this.opened) {
      this._take(payload.requestId || payload.launchRequestId)?.resolve(payload); // LAUNCH_STATUS nennt die Anfrage anders
      this.emit('message', { namespace, source, destination, payload });
    }
  }

  /** Das Geraet hat sich geregt: die Uhr fuer die Stille beginnt von vorn. */
  _listen() {
    clearTimeout(this.silence);
    this.silence = setTimeout(() => {
      this._write('sender-0', PLATFORM, NS.heartbeat, { type: 'PING' });
      this.silence = setTimeout(() => this._end(new CastError('TIMEOUT', 'Das Geraet antwortet nicht mehr')), this.timings.dead).unref();
    }, this.timings.quiet).unref();
  }

  _end(error) {
    if (this.reason) return;
    this.reason = error ?? new CastError('CLOSED');
    clearTimeout(this.silence);
    this.socket?.destroy();
    for (const key of [...this.waiting.keys()]) this._take(key).reject(this.reason);
    if (this.opened) this.emit('closed', error);
  }
}

module.exports = { CastChannel, CastError, FrameParser, encodeFrame, NS };
