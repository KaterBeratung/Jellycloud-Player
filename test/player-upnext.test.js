'use strict';
/**
 * Der Countdown am Ende einer Folge (seit 1.2.130, Apple 150.27): "Pause" haelt die naechste auf, "Weiter" beginnt sie, ein Sprung zurueck nimmt das Ende zurueck.
 * Danach steht der Bildschirm bis zum ersten Bild der neuen Folge (seit 1.2.140, Apple 151.120).
 * Ablauf im Player selbst, siehe player-rig.js; die Regeln stehen in player-rules.js und haben eigene Tests, die Oberflaeche prueft das Szenario player-countdown.
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const rig = require('./player-rig');

const { create, debug, until, sleep, stops, pick, loaded, state, items } = rig;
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

test('Im Abspann ebenso: die Seite bleibt mit dem kleinen Bild, zaehlt nach dem Wiederherstellen ihre 10 s von vorn, und die Folge laeuft weiter', async (t) => {
  const p = await from(t, 5345, { player: { pauseOnMinimize: true } });
  await until(() => p.state.upnext?.inCredits, 'Countdown im Abspann');
  const { rect } = p.state.upnext;
  p.host.emit('minimize');
  await held(p);
  await sleep(1000);
  assert.deepEqual([p.state.upnext.inCredits, p.state.upnext.rect, p.cur.ended], [true, rect, false], 'solange es weg ist');
  p.host.emit('restore');
  assert.ok(p.state.upnext.ends > Date.now() + 9000);
  const { position } = p.state;
  await until(() => !p.state.paused && p.state.position > position, 'laeuft weiter');
  assert.deepEqual([p.state.upnext.inCredits, p.state.upnext.rect, p.loads.length], [true, rect, 1]);
  press(p, true);
  await until(() => !p.state.upnext, 'wer selbst anhaelt, blendet ihn aus');
  for (const what of ['minimize', 'restore']) p.host.emit(what);
  press(p, false);
  await until(() => !p.state.paused, 'laeuft weiter');
  await sleep(700);
  assert.equal(p.state.upnext, null, 'im Abspann kommt er dann nicht wieder');
});

test('Aus dem Vollbild minimiert, meldet das Fenster bei der Rueckkehr das Vollbild statt "restore": auch dann geht es weiter', async (t) => {
  const p = await atEnd(t, { player: { pauseOnMinimize: true } });
  p.host.emit('minimize');
  await held(p);
  p.host.emit('enter-full-screen');
  assert.ok((await counting(p)).ends > Date.now() + 4500);
  await until(() => !p.state.paused, 'laeuft wieder');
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

/**
 * Was ab jetzt geschieht. seen: der Bildschirm bei jeder Aenderung, mit der Zahl der ersten Bilder, die mpv bis dahin gemeldet hat. sent: der Reihe nach, was an
 * mpv ging, soweit man es sieht (anhalten, das kleine Bild wieder gross, laden).
 */
const watch = (p) => {
  const seen = [];
  const sent = [];
  let pictures = 0;
  p.mpv.prependListener('playback-restart', () => (pictures += 1));
  const push = p._push.bind(p);
  p._push = (patch) => {
    push(patch);
    if (!('upnext' in patch)) return;
    const u = patch.upnext;
    const now = JSON.stringify(u ? [u.loading ? 'wartet' : 'zaehlt', u.next.id, pictures] : ['weg', pictures]);
    if (now !== seen.at(-1)) seen.push(now);
  };
  const write = p.mpv._write.bind(p.mpv);
  p.mpv._write = (command, options) => {
    const what = command[1] === 'video-margin-ratio-right' ? 'gross' : command[0];
    if (['stop', 'gross', 'loadfile'].includes(what)) sent.push(what);
    return write(command, options);
  };
  return { seen: () => seen.map((s) => JSON.parse(s)), sent };
};
const next = (p, id = second.Id) => pick(p, { type: 'next', id });

test('Der Bildschirm steht bis zum ersten Bild der neuen Folge und nennt durchgehend sie, was sie auch beginnt', async (t) => {
  const env = { FAKE_PICTURE_MS: '600' };
  const credits = async () => {
    const p = await from(t, 5345, { env, player: { skipOutro: 'auto' } }); // zaehlt 5 s, der Abspann dauert laenger
    await until(() => p.state.upnext?.inCredits, 'Countdown im Abspann');
    return p;
  };
  const end = () => atEnd(t, { env });
  const paused = async () => {
    const p = await end();
    await hold(p);
    return p;
  };
  const nothing = () => {};
  await debug('delay?plan=0.4');
  await Promise.all(
    Object.entries({
      'im Abspann abgelaufen': [credits, nothing],
      'im Abspann gedrueckt': [credits, next],
      'am Ende abgelaufen': [end, nothing],
      'am Ende gedrueckt': [end, next],
      'am Ende "Weiter"': [paused, (p) => press(p, false)]
    }).map(async ([way, [prepare, begin]]) => {
      const p = await prepare();
      const { seen, sent } = watch(p);
      begin(p);
      await until(() => p.cur?.item.Id === second.Id, `${way}: Folge 2 ist geplant`);
      const { loading, ends, inCredits, rect } = p.state.upnext ?? {};
      assert.deepEqual([loading, ends, inCredits, rect, p.state.next.id], [true, null, false, null, third.Id], `${way}: er wartet, und danach kaeme schon die dritte`);
      await starts(p, second);
      assert.deepEqual(seen(), [['wartet', second.Id, 0], ['weg', 1]], way);
      assert.deepEqual(sent, prepare === credits ? ['stop', 'gross', 'loadfile'] : ['stop', 'loadfile'], `${way}: das letzte Bild der alten ist weg, bevor es gross wuerde`);
    })
  );
  await debug('delay?plan=0');
});

test('Er wartet auch den zweiten Versuch ab, wenn sich die Datei nicht oeffnen laesst und der Server sie umwandelt', async (t) => {
  const p = await atEnd(t, { env: { FAKE_FAIL_DIRECT: '1', FAKE_PICTURE_MS: '300' } });
  const { seen } = watch(p);
  next(p);
  await starts(p, second);
  assert.deepEqual(p.loads.slice(-2), [{ id: second.Id, hls: false }, { id: second.Id, hls: true }]);
  assert.deepEqual(seen(), [['wartet', second.Id, 0], ['weg', 1]]);
});

test('Scheitert die neue Folge, steht der Fehler da statt des Bildschirms, und der Kopf nennt sie', async (t) => {
  const fails = async (p) => {
    next(p);
    assert.equal(p.state.upnext.loading, true);
    await until(() => p.state.phase === 'error', 'Fehlerbild');
    assert.deepEqual([p.state.upnext, p.cur], [null, null]);
    assert.match(p.state.subtitle, /^S1 · E2 · /);
  };
  const opening = await atEnd(t, { env: { FAKE_FAIL_DIRECT: '1' } }); // die erste lief ueber den Server
  opening.getSettings().player.allowTranscode = false;
  await fails(opening);
  const planning = await atEnd(t);
  await debug('fault?plan=400');
  await fails(planning);
  await debug('fault?clear=1');
  assert.deepEqual([planning.loads.length, planning.state.tags], [1, []], 'Tags der alten Folge gehoeren nicht zu ihr');
});

test('Waehrend er wartet, ueberspringt kein weiterer Druck eine Folge; in der Pause geht er auch mit dem ersten Bild', async (t) => {
  const p = await atEnd(t, { env: { FAKE_PICTURE_MS: '500' } });
  const { seen } = watch(p);
  for (const id of [second.Id, second.Id, undefined]) pick(p, { type: 'next', id });
  await until(() => p.cur?.next, 'Folge 2 ist geplant und kennt die dritte');
  for (const id of [second.Id, third.Id, undefined]) pick(p, { type: 'next', id });
  p.remote('Pause');
  await until(() => p.cur.shown, 'das erste Bild');
  await sleep(300);
  assert.deepEqual([p.cur.item.Id, p.loads.length, p.state.paused], [second.Id, 2, true]);
  assert.deepEqual(seen(), [['wartet', second.Id, 0], ['weg', 1]]);
});

test('Laeuft schon ein anderer Wechsel, geht der Bildschirm, statt auf eine Folge zu warten, die nicht kommt', async (t) => {
  const p = await atEnd(t);
  await debug('delay?plan=0.5');
  pick(p, { type: 'quality', mbps: 8 });
  next(p);
  assert.equal(p.state.upnext, null);
  await loaded(p, 2);
  await debug('delay?plan=0');
  assert.deepEqual(p.loads.map((l) => l.id), [first.Id, first.Id]);
});

test('"Schliessen" gilt vom Ende an bis zum ersten Bild: die alte Folge ist einmal als zu Ende gemeldet, die neue gar nicht', async (t) => {
  const env = { FAKE_LOAD_MS: '700', FAKE_LAST_PICTURE: String(END - 40) }; // danach nennt mpv nur noch die Zeit des letzten Bildes
  for (const [when, reached] of Object.entries({
    'im Countdown': null,
    'beim Planen': (p) => !p.cur,
    'beim Laden': (p) => p.cur?.item.Id === second.Id && !p.cur.started
  })) {
    state.log.length = 0;
    const p = await atEnd(t, { env });
    if (reached) {
      next(p);
      await until(() => reached(p), when);
    }
    const { upnext } = p.state;
    pick(p, { type: 'upnext-cancel' }); // ein Klick auf "Ausblenden" aus dem Abspann, der erst jetzt ankommt
    assert.deepEqual([p.stopping, p.state.upnext], [false, upnext], `${when}: er gilt nicht mehr`);
    pick(p, { type: 'close' });
    await until(() => !p.mpv && stops().length, `${when}: zu`);
    await p.flushReports();
    assert.deepEqual(stops(), [{ id: first.Id, sec: END }], when);
  }
});

test('Zwischen zwei Teilen eines Films bleibt das letzte Bild stehen, und kein Bildschirm kommt dazwischen', async (t) => {
  await debug('variants?on=1');
  const p = await create(t);
  await p.play({ itemId: [...items.values()].find((i) => i.Type === 'Movie' && i.Name === 'Paper Moons').Id, startTicks: at(600) });
  await p.running();
  await until(() => p.state.parts, 'die Teile sind bekannt');
  const { seen, sent } = watch(p);
  seek(p, { to: END });
  await starts(p, { Id: p.state.parts[1].id, Name: 'Teil 2' });
  assert.deepEqual([sent, seen()], [['loadfile'], []]);
});
