'use strict';

// Die Web-/Handy-Fassung (src/web/index.html) laedt die gemeinsamen Module selbst als Skripte, getrennt von der Seite des Desktop-Programms
// (src/renderer/index.html). Fehlte dort ein Modul, lief die Detailseite nur im Browser auf einen Fehler (1.2.47: external-links.js und
// library-match.js). Jedes Modul der Desktop-Seite muss also auch in der Web-Seite stehen, und zwar vor ihren Nutzern (app.js).

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, '..');
const sharedScripts = (file) => [...fs.readFileSync(path.join(ROOT, file), 'utf8').matchAll(/<script src="\.\.\/shared\/([\w-]+\.js)"><\/script>/g)].map((m) => m[1]);

test('Web-Fassung laedt jedes gemeinsame Modul der Desktop-Seite', () => {
  const desktop = sharedScripts('src/renderer/index.html');
  const web = sharedScripts('src/web/index.html');
  assert.ok(desktop.length > 10, 'Skriptliste der Desktop-Seite gefunden');
  assert.deepEqual(desktop.filter((f) => !web.includes(f)), [], 'fehlt in src/web/index.html');
});

test('Gemeinsame Module stehen in beiden Seiten vor app.js, library-match.js nach external-links.js', () => {
  for (const file of ['src/renderer/index.html', 'src/web/index.html']) {
    const html = fs.readFileSync(path.join(ROOT, file), 'utf8');
    const app = html.indexOf('js/app.js');
    assert.ok(app > 0, `${file}: app.js eingebunden`);
    for (const name of sharedScripts(file)) assert.ok(html.indexOf(`shared/${name}`) < app, `${file}: ${name} vor app.js`);
    assert.ok(html.indexOf('shared/external-links.js') < html.indexOf('shared/library-match.js'), `${file}: library-match.js braucht external-links.js`);
    // Neuerungen der App (N4): notifications.js (und backend.js in der Web-Fassung) brauchen window.JCAppNews schon beim Laden
    const news = html.indexOf('shared/app-news.js');
    assert.ok(news > 0 && news < html.indexOf('shared/notifications.js'), `${file}: app-news.js vor notifications.js`);
  }
});
