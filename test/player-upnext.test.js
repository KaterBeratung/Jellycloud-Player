'use strict';
/**
 * Der Countdown am Ende einer Folge (seit 1.2.130, Apple 150.27): "Pause" haelt die naechste auf, "Weiter" beginnt sie, ein Sprung zurueck nimmt das Ende zurueck.
 * Ablauf im Player selbst, siehe player-rig.js; die Regeln stehen in player-rules.js und haben eigene Tests, die Oberflaeche prueft das Szenario player-countdown.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const rig = require('./player-rig');

const { create, debug, until, sleep, stops, pick, loaded, state } = rig;
const at = (sec) => sec * 1e7;
const [first, second, third] = rig.episodes('Harbor Lights');
const END = 5400; // so lang spielt der Simulator; der Abspann beginnt bei 5340 s

test.before(rig.listen);
test.after(() => {
  rig.server.closeAllConnections();
  rig.server.close();
});
test.beforeEach(async () => {
  await debug('reset?all=1');
  state.log.length = 0;
  state.progress.clear();
});

const press = (p, value) => pick(p, { type: 'pause', value });
const seek = (p, where) => pick(p, { type: 'seek', ...where });
/** Der Countdown laeuft: { ends, ... }. */
const counting = (p) => until(() => p.cur?.ended && p.state.upnext?.ends && p.state.upnext, 'Countdown am Ende');
const held = (p) => until(() => p.state.paused && p.state.upnext?.ends === null, 'der Countdown steht');
const hold = (p) => (press(p, true), held(p));
const starts = (p, item) => until(() => p.cur?.item.Id === item.Id && p.cur.started && !p.busy && !p.state.paused && p.state.position > 0, `${item.Name} laeuft`);

/** Folge 1 laeuft ab dieser Stelle, und die zweite ist bekannt. */
const from = async (t, sec, o) => {
  const p = await create(t, o);
  await p.play({ itemId: first.Id, startTicks: at(sec), resume: false });
  await p.running();
  await until(() => p.cur.next, 'die Folgenliste ist da');
  return p;
};
/** Folge 1 ist zu Ende, der Countdown zur zweiten laeuft. */
const atEnd = async (t, o) => {
  const p = await create(t, o);
  await p.play({ itemId: first.Id, startTicks: at(END + 5) });
  await counting(p);
  return p;
};

/** Was "Pause" und "Weiter" ausloest. Das Medienfenster von Windows bedient mpv selbst: es stellt dessen Eigenschaft, am Player vorbei. */
const WAYS = {
  Overlay: press,
  Steuerkanal: (p, value) => p.remote(value ? 'Pause' : 'Unpause'),
  'eine Taste fuer beides': (p) => p.remote('PlayPause'),
  Medienfenster: (p, value) => p.mpv.setProperty('pause', value)
};

test('"Pause" im Countdown haelt die naechste Folge auf, "Weiter" beginnt sie sofort', async (t) => {
  await Promise.all(
    Object.entries(WAYS).map(async ([way, set]) => {
      const p = await atEnd(t);
      const changes = [];
      p.mpv.on('property', (name, value) => name === 'pause' && value !== (changes.at(-1) ?? false) && changes.push(value));
      set(p, true);
      await held(p);
      await sleep(5500); // so lange haette er gezaehlt
      assert.deepEqual([p.cur.item.Id, p.loads.length, p.state.upnext?.ends, p.state.upnext?.next.id], [first.Id, 1, null, second.Id], way);
      set(p, false);
      await until(() => p.loads.length === 2, `${way}: Folge 2 laedt`, 1500);
      await starts(p, second);
      assert.deepEqual([changes, p.state.upnext], [[true, false], null], way);
    })
  );
  // Der Server erfaehrt die Pause und dann das Ende der alten Folge, nicht dass sie weiterliefe
  const told = state.log.filter((l) => l.ItemId === first.Id && /ause$/.test(l.EventName ?? '')).map((l) => l.EventName);
  assert.deepEqual([told, stops()], [Array(4).fill('Pause'), Array(4).fill({ id: first.Id, sec: END })]);
});

test('Der Halt gilt nur dieser Folge: ein neues Laden und eine andere Folge nehmen ihn mit', async (t) => {
  const p = await atEnd(t);
  await hold(p);
  pick(p, { type: 'quality', mbps: 8 });
  await loaded(p, 2);
  assert.deepEqual([p.cur.ended, p.state.paused, p.state.upnext], [false, true, null]);
  press(p, false);
  assert.ok((await counting(p)).ends > Date.now() + 4000, 'am erneuten Ende zaehlt ein neuer');
  await hold(p);
  pick(p, { type: 'next' });
  await starts(p, second);
  press(p, true);
  await until(() => p.state.paused, 'haelt an');
  press(p, false);
  await until(() => !p.state.paused, 'laeuft weiter');
  assert.deepEqual([p.cur.item.Id, p.loads.length], [second.Id, 3], 'dort ist "Weiter" wieder nur "Weiter"');
  await until(() => p.cur.next, 'die Folgenliste ist da');
  seek(p, { to: END });
  await counting(p);
  await hold(p);
  pick(p, { type: 'play-episode', id: third.Id });
  await starts(p, third);
  assert.equal(p.state.upnext, null);
});

test('Ein Sprung vor das Ende nimmt Countdown und Halt zurueck, einer in die letzte Sekunde nicht', async (t) => {
  const paused = async () => {
    const p = await atEnd(t);
    await hold(p);
    for (const jump of [{ by: 30 }, { to: END - 0.5 }]) {
      seek(p, jump);
      await sleep(400);
      assert.deepEqual([p.cur.ended, p.state.upnext?.ends], [true, null], JSON.stringify(jump));
    }
    seek(p, { to: 5300 });
    await until(() => !p.state.upnext && p.state.position === 5300, 'die Seite geht');
    assert.deepEqual([p.cur.ended, p.state.paused], [false, true]);
    press(p, false);
    await until(() => p.state.position > 5300, '"Weiter" spielt von dort');
    assert.equal(p.loads.length, 1);
    seek(p, { to: END });
    await counting(p);
    await hold(p);
    // In den Abspann zurueck: in der Pause bleibt es beim Bild, erst mit "Weiter" beginnt dort der Countdown
    for (const by of [5, -5]) seek(p, { by });
    await until(() => p.state.position === END - 5 && !p.state.upnext, 'zurueck im Abspann');
    await sleep(700);
    assert.equal(p.state.upnext, null);
    press(p, false);
    await until(() => p.state.upnext?.inCredits, 'Countdown im Abspann');
  };
  const running = async () => {
    const p = await atEnd(t);
    const { ends } = p.state.upnext;
    seek(p, { to: END - 0.5 });
    await sleep(900);
    assert.deepEqual([p.cur.ended, p.state.upnext?.ends], [true, ends], 'er zaehlt weiter');
    p.mpv.command('seek', 5300, 'absolute').catch(() => {}); // so springt das Medienfenster von Windows
    await until(() => !p.state.upnext, 'die Seite geht');
    await until(() => p.state.position > 5300, 'der Film laeuft von dort');
    await sleep(5000);
    assert.deepEqual([p.cur.item.Id, p.cur.ended, p.state.paused, p.loads.length], [first.Id, false, false, 1]);
  };
  await Promise.all([paused(), running()]);
});

test('Zurueck und gleich "Weiter": die Folge spielt von dort, auch im Strom des Umwandlers', async (t) => {
  await Promise.all(
    [false, true].map(async (converted) => {
      const p = await from(t, 5300);
      if (converted) {
        pick(p, { type: 'quality', mbps: 8 });
        await loaded(p, 2);
      }
      seek(p, { to: END });
      await counting(p);
      await hold(p);
      const loads = p.loads.length;
      seek(p, { by: -100 });
      press(p, false);
      await until(() => !p.state.paused && p.state.position > END - 100 && p.state.position < END - 90, 'laeuft von dort');
      await sleep(400);
      assert.deepEqual([p.loads.at(-1).hls, p.cur.item.Id, p.cur.ended, !!p.state.upnext, p.loads.length], [converted, first.Id, false, false, loads]);
    })
  );
});

test('Reicht der Ton weiter als das Bild, bleibt die Folge nach einem Sprung ans Ende zu Ende, und zurueck geht es von dort', async (t) => {
  const p = await from(t, 5300, { env: { FAKE_LAST_PICTURE: String(END - 40) } });
  seek(p, { to: END });
  const { ends } = await counting(p);
  await until(() => p.state.position === END - 40, 'mpv nennt danach die Zeit des letzten Bildes');
  p.mpv.command('seek', END, 'absolute').catch(() => {}); // im Medienfenster von Windows noch einmal ganz nach rechts
  await sleep(700);
  assert.deepEqual([p.cur.ended, p.state.upnext?.ends], [true, ends], 'der Countdown zaehlt weiter');
  await hold(p);
  seek(p, { by: 10 });
  await sleep(400);
  assert.deepEqual([p.cur.ended, p.state.upnext?.ends], [true, null], 'vorwaerts bleibt sie zu Ende');
  seek(p, { by: -100 });
  await until(() => p.state.position === END - 100 && !p.state.upnext, 'die Seite geht');
});

test('Minimieren haelt den Countdown an, das Wiederherstellen zaehlt von vorn; ein Halt des Nutzers bleibt', async (t) => {
  const p = await atEnd(t, { player: { pauseOnMinimize: true } });
  p.host.emit('minimize');
  await held(p);
  await sleep(1000);
  p.host.emit('restore');
  assert.ok((await counting(p)).ends > Date.now() + 4500);
  await until(() => !p.state.paused, 'laeuft wieder');
  await hold(p);
  for (const what of ['minimize', 'restore']) p.host.emit(what);
  await sleep(300);
  assert.deepEqual([p.state.paused, p.state.upnext?.ends], [true, null]);
});

test('Wer im minimierten Fenster die Medientaste drueckt, bekommt die naechste Folge, wer auch immer den Countdown aufgehalten hat', async (t) => {
  const [byUser, byWindow] = await Promise.all([atEnd(t, { player: { pauseOnMinimize: true } }), atEnd(t, { player: { pauseOnMinimize: true } })]);
  await hold(byUser);
  for (const p of [byUser, byWindow]) {
    p.host.emit('minimize');
    await held(p);
    p.mpv.setProperty('pause', false);
    await starts(p, second);
    p.host.emit('restore');
    await sleep(300);
    assert.deepEqual([p.cur.item.Id, p.loads.length, p.state.paused], [second.Id, 2, false], 'das Wiederherstellen aendert daran nichts');
  }
});

test('Kommt die Pause mit dem letzten Bild, steht der Countdown gleich', async (t) => {
  const p = await from(t, 5300);
  await p.mpv.setProperty('pause', true);
  await until(() => p.state.paused, 'mpv meldet erst die Pause');
  for (const [name, value] of [['time-pos', END], ['eof-reached', true]]) p.mpv.emit('property', name, value); // und dann das Ende
  assert.deepEqual([p.cur.ended, p.state.upnext?.ends], [true, null]);
});

test('Springt in der Pause das Medienfenster, gilt seine Stelle, auch nach einem eigenen Sprung', async (t) => {
  const p = await from(t, 600);
  press(p, true);
  await until(() => p.state.paused, 'haelt an');
  seek(p, { to: 1000 });
  await until(() => p.state.position === 1000, 'eigener Sprung');
  p.mpv.command('seek', 4000, 'absolute').catch(() => {});
  await until(() => p.state.position === 4000, 'Sprung des Medienfensters', 1500);
  seek(p, { by: 10 });
  await until(() => p.state.position === 4010, 'der naechste zaehlt von dort', 1500);
  p.mpv.command('seek', END, 'absolute').catch(() => {});
  await until(() => p.state.position === END, 'ans Ende', 1500);
  press(p, false);
  await counting(p);
  assert.equal(p.loads.length, 1, 'die Folge ist zu Ende, nicht der Strom gerissen');
});

test('Ist der Server bei einem Sprung weg, laedt die Folge am Ziel neu, auch aus dem Medienfenster und vom Ende aus, statt zu Ende zu sein', async (t) => {
  const env = { FAKE_LOST_SEEK: '1' };
  const own = (p) => seek(p, { to: 1000 });
  const window = (p) => p.mpv.command('seek', 1000, 'absolute').catch(() => {});
  await Promise.all(
    [[own], [window], [own, true], [window, true]].map(async ([jump, over], i) => {
      const p = over ? await atEnd(t, { env }) : await from(t, 600, { env });
      if (over) await hold(p);
      jump(p);
      await loaded(p, 2);
      assert.ok(Math.abs(p.state.position - 1000) < 3, `Ablauf ${i + 1}: bei ${p.state.position}`);
      assert.deepEqual([p.cur.item.Id, p.cur.ended, !!p.state.upnext, p.state.paused], [first.Id, false, false, !!over], `Ablauf ${i + 1}`);
    })
  );
  assert.ok(stops().every(({ id, sec }) => id === first.Id && sec === 1000), JSON.stringify(stops()));
});

test('"Naechste Folge" gilt der Folge, die dort stand: ein zweiter Druck waehrend des Wechsels ueberspringt keine', async (t) => {
  const p = await atEnd(t);
  const next = () => pick(p, { type: 'next', id: second.Id });
  next();
  await until(() => p.cur?.item.Id === second.Id && p.cur.next, 'Folge 2 ist geplant und kennt die dritte');
  next();
  await starts(p, second);
  assert.deepEqual(p.loads.map((l) => l.id), [first.Id, second.Id]);
  pick(p, { type: 'next', id: third.Id });
  await starts(p, third);
});

test('Solange die naechste Folge geplant wird, bewegt ein Sprung die alte nicht mehr', async (t) => {
  const p = await atEnd(t);
  await hold(p);
  const jumps = [];
  for (const name of ['seek', 'seekBy']) {
    const real = p.mpv[name].bind(p.mpv);
    p.mpv[name] = (sec) => (jumps.push(sec), real(sec));
  }
  await debug('delay?plan=0.6');
  press(p, false);
  await until(() => !p.cur, 'sie wird geplant');
  for (const jump of [{ by: -10 }, { to: 0 }]) seek(p, jump);
  await starts(p, second);
  await debug('delay?plan=0');
  assert.deepEqual([jumps, p.loads.length], [[], 2]);
});
