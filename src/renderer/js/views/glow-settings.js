// Einstellungen > Erscheinungsbild > Ambient Glow, in der Reihenfolge der Apple-App: Vorschau, Ein/Aus, Intensitaet, Farbverlauf; dann die
// Zeilen der gewaehlten Art (Verlauf: 14 vorgegebene und zwei eigene Farben; Einzelfarbe: sechs feste und eine eigene); dann die Bereiche
// (je Bereich "Allgemein", "Eigene" oder "Aus", bei "Eigene" dieselben Zeilen fuer den Bereich und "Bereich zuruecksetzen"); zuletzt
// "Ambient Glow zuruecksetzen" mit Rueckfrage. Gelesen und geaendert wird nur ueber src/shared/glow.js (resolve, set.*).
import { h, icon } from '../dom.js';
import { t } from '../i18n.js';
import { state } from '../state.js';
import { confirmDialog, segmented, slider, toggle } from '../ui.js';
import { fmtPercent } from '../utils.js';
import { paintPreview, refreshGlow } from '../glow.js';
import { foot, group, groupWithFoot, setting } from './settings-parts.js';

const Glow = window.JCGlow;
const css = (rgb) => `rgb(${rgb.join(' ')})`;

/**
 * Baut den Abschnitt. save(glow): speichert die ganze Einstellung (Einstellungen-Seite: saveSoon). Gibt { el } zurueck. Nach einer Aenderung folgen
 * die Anzeigen an ihrem Platz (followers): Schalter und Schieber gleiten, der Fokus bleibt. Neu gebaut wird nur beim Zuruecksetzen.
 */
export function glowSection({ save }) {
  // Die Gruppen des Abschnitts stehen wie alle Bloecke der Einstellungen 28 px auseinander (settings-stack)
  const host = h('div', { class: 'glow-settings settings-stack' });
  const now = () => Glow.normalize(state.settings.glow);
  let followers = [];
  const follow = (paint) => {
    followers.push(paint);
    paint(now());
  };
  const apply = (next) => {
    state.settings.glow = next;
    save(next);
    refreshGlow();
    document.dispatchEvent(new CustomEvent('glow-settings')); // Rangziffern der Top 10 nehmen die neue Farbe an (views/top-ten.js)
    const g = now();
    followers.forEach((paint) => paint(g));
  };

  /** Reihe von Farbfeldern. entries: [{ id, name, data, colors: [rgb, rgb?], pick }]; show(id) zeichnet die Wahl aus (null: eine eigene Farbe). */
  function swatchRow(entries) {
    const buttons = entries.map(({ id, name, data, colors, pick }) => {
      const b = h('button', { class: `swatch${colors.length > 1 ? ' two' : ''}`, type: 'button', title: name, 'aria-label': name, dataset: data, onclick: pick });
      b.style.setProperty('--c', css(colors[0]));
      if (colors[1]) b.style.setProperty('--c2', css(colors[1]));
      return { id, b };
    });
    return {
      el: h('div', { class: 'swatches glow-swatches' }, buttons.map(({ b }) => b)),
      show: (current) =>
        buttons.forEach(({ id, b }) => {
          b.classList.toggle('on', id === current);
          b.setAttribute('aria-pressed', String(id === current));
        })
    };
  }

  /** Farbwaehler als Farbfeld in der gewaehlten Farbe (wie das eigene Feld der Akzentfarbe); uebernimmt beim Loslassen (change). */
  function colorField(label, onPick) {
    const input = h('input', { type: 'color', class: 'color-input glow-color', 'aria-label': label, onchange: () => onPick(input.value) });
    const el = h('label', { class: 'swatch custom glow-pick' }, input);
    return {
      row: setting(label, null, el),
      show: (hex) => {
        input.value = hex;
        el.title = hex.toUpperCase();
        el.style.setProperty('--c', hex);
      }
    };
  }

  /** Intensitaet eines Ziels: Vorschau und Ebene folgen sofort, gespeichert wird gebuendelt (saveSoon). */
  const intensityRow = (target) =>
    setting(
      t('set.glowIntensity'),
      t('set.glowIntensityDesc'),
      slider({ min: 0, max: 100, step: 1, value: Glow.fields(now(), target).intensity, format: fmtPercent, onInput: (v) => apply(Glow.set.intensity(now(), target, v)) })
    );

  const gradientRow = (target) =>
    setting(t('set.glowGradient'), t('set.glowGradientDesc'), toggle(Glow.fields(now(), target).gradient, (v) => apply(Glow.set.gradient(now(), target, v)), t('set.glowGradient')));

  /** Farbzeilen eines Ziels ('general' oder ein Bereich): beide Arten stehen bereit, zu sehen ist die gewaehlte (Einzelfarbe und Verlauf bleiben beide gemerkt). */
  function colorRows(target) {
    const gradients = swatchRow(
      Glow.GRADIENTS.map((p) => ({ id: p.id, name: t(`glow.g.${p.id}`), data: { glowGradient: p.id }, colors: [p.from, p.to], pick: () => apply(Glow.set.preset(now(), target, p.id)) }))
    );
    const colors = swatchRow(Glow.COLOR_IDS.map((id) => ({ id, name: t(`glow.c.${id}`), data: { glowColor: id }, colors: [Glow.COLORS[id]], pick: () => apply(Glow.set.color(now(), target, id)) })));
    const gradientName = h('span');
    const colorName = h('span');
    const first = colorField(t('set.glowFirst'), (v) => apply(Glow.set.firstHex(now(), target, v)));
    const second = colorField(t('set.glowSecond'), (v) => apply(Glow.set.secondHex(now(), target, v)));
    const custom = colorField(t('set.glowCustom'), (v) => apply(Glow.set.customHex(now(), target, v)));
    const two = [setting(t('set.glowPresetGradients'), gradientName, gradients.el, { wide: true }), first.row, second.row];
    const one = [setting(t('set.glowPresetColors'), colorName, colors.el, { wide: true }), custom.row];
    follow((g) => {
      const f = Glow.fields(g, target);
      const gradient = Glow.presetGradient(g, target)?.id ?? null;
      const color = Glow.presetColor(g, target);
      gradients.show(gradient);
      gradientName.textContent = t(gradient ? `glow.g.${gradient}` : 'set.glowCustomGradient');
      first.show(f.firstHex);
      second.show(f.secondHex);
      colors.show(color);
      colorName.textContent = t(color ? `glow.c.${color}` : 'set.glowCustom');
      custom.show(f.customHex || Glow.hex(Glow.COLORS[f.color]));
      two.forEach((row) => (row.hidden = !f.gradient));
      one.forEach((row) => (row.hidden = f.gradient));
    });
    return [...two, ...one];
  }

  const resetButton = (onclick) => h('button', { class: 'btn glass sm', type: 'button', onclick }, icon('refresh', 15), h('span', null, t('set.reset')));

  /** Zeile eines Bereichs und darunter, bei "Eigene", seine eigene Einstellung (gebaut, sobald sie das erste Mal gebraucht wird). */
  function areaRows(scope) {
    const a = Glow.area(now(), scope);
    const row = setting(
      t(`glow.s.${scope}`),
      t(`glow.d.${scope}`),
      segmented(
        [
          { value: 'general', label: t('set.glowGeneral') },
          { value: 'own', label: t('set.glowOwn') },
          { value: 'off', label: t('set.glowOff') }
        ],
        !a.enabled ? 'off' : a.own ? 'own' : 'general',
        (v) => {
          const next = Glow.set.areaEnabled(now(), scope, v !== 'off');
          apply(v === 'off' ? next : Glow.set.areaOwn(next, scope, v === 'own'));
        }
      )
    );
    row.dataset.glowScope = scope;
    const own = h('div', { class: 'glow-own', 'data-glow-own': scope });
    const reset = () => {
      apply(Glow.set.resetArea(now(), scope));
      render();
      host.querySelector(`[data-glow-scope="${scope}"] .seg.on`)?.focus({ preventScroll: true });
    };
    follow((g) => {
      const { enabled, own: ownStyle } = Glow.area(g, scope);
      own.hidden = !(enabled && ownStyle);
      if (!own.hidden && !own.firstChild) own.append(intensityRow(scope), gradientRow(scope), ...colorRows(scope), setting(t('set.glowAreaReset'), null, resetButton(reset)));
    });
    return [row, own];
  }

  function render() {
    followers = [];
    const g = now();
    const preview = h('div', { class: 'glow-preview', 'aria-hidden': 'true' });
    follow((v) => paintPreview(preview, Glow.general(v)));

    // Was nur mit Lichtschein wirkt, steht auch nur dann da (wie "Folien im Banner" unter dem Banner)
    const intensity = intensityRow('general');
    const gradient = gradientRow('general');
    const colors = groupWithFoot(t('set.glowColors'), foot(t('set.glowCustomDesc')), ...colorRows('general'));
    const areas = groupWithFoot(t('set.glowAreas'), foot(t('set.glowAreasFoot')), ...Glow.SCOPES.flatMap(areaRows));
    follow((v) => [intensity, gradient, colors, areas].forEach((el) => (el.hidden = !v.enabled)));

    const resetAll = resetButton(async () => {
      if (!(await confirmDialog({ title: t('set.glowResetTitle'), text: t('set.glowResetConfirm'), confirmLabel: t('set.reset'), danger: true }))) return;
      apply(Glow.set.reset());
      render();
    });
    follow((v) => (resetAll.disabled = Glow.isStandard(v)));

    host.replaceChildren(
      group(t('set.glow'), h('div', { class: 'setting wide' }, preview), setting(t('set.glowShow'), t('set.glowDesc'), toggle(g.enabled, (v) => apply(Glow.set.enabled(now(), v)), t('set.glowShow'))), intensity, gradient),
      colors,
      areas,
      group(null, setting(t('set.glowReset'), t('set.glowResetDesc'), resetAll))
    );
  }

  render();
  return { el: host };
}
