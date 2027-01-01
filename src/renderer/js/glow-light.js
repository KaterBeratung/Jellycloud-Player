// Der Lichtschein selbst, gezeichnet auf der Grafikkarte. CSS-Verlaeufe rechnen in 256 Stufen, und den Verlauf aus zwei Farben (Farben quer, Lichtfleck als
// Maske) rundet Chromium ohne Rauschen: auf dem dunklen Grund standen sichtbare Ringe (Meldung vom 1.1.2027). Hier entstehen Farbe und Form je Bildpunkt
// genau und werden erst zuletzt gerundet, mit einem halben Schritt festem Rauschen (es flimmert nicht). EIN WebGL-Zusammenhang fuer alle Scheine
// (Chromium erlaubt nur wenige), jede Flaeche bekommt nur das fertige Bild. Neu gezeichnet wird nur, wenn sich Groesse oder Licht aendern.
const Glow = window.JCGlow;

const VERTEX = `#version 300 es
void main() { gl_Position = vec4(gl_VertexID == 1 ? 3.0 : -1.0, gl_VertexID == 2 ? 3.0 : -1.0, 0.0, 1.0); }`;
// Wie Glow.css: elliptischer Lichtfleck, waagerecht mittig, knapp ausserhalb des Randes, Radien so breit und so hoch wie die Flaeche; Glockenabfall
const FRAGMENT = `#version 300 es
precision highp float;
uniform vec2 size;
uniform vec3 from;
uniform vec3 to;
uniform float peak;
uniform float bell;
uniform float center;
out vec4 color;
void main() {
  vec2 pixel = vec2(gl_FragCoord.x, size.y - gl_FragCoord.y);
  vec2 uv = pixel / size;
  float t = length(uv - vec2(0.5, center));
  float low = exp(-bell);
  float alpha = peak * max(exp(-bell * t * t) - low, 0.0) / (1.0 - low);
  float noise = fract(52.9829189 * fract(dot(pixel, vec2(0.06711056, 0.00583715)))) - 0.5;
  vec4 light = vec4(mix(from, to, uv.x) * alpha, alpha) + noise * min(alpha * 255.0, 1.0) / 255.0;
  color = vec4(min(light.rgb, light.a), light.a);
}`;

let gl = null;
let uniforms = null;

/** Den Zusammenhang anlegen (beim ersten Mal und nach einem Verlust der Grafikkarte). Ohne WebGL: false, dann zeichnet CSS. */
function ready() {
  if (gl && !gl.isContextLost()) return true;
  if (!('devicePixelContentBoxSize' in ResizeObserverEntry.prototype)) return false; // Safari (Browser-Fassung): keine Groesse in echten Bildpunkten
  const context = new OffscreenCanvas(1, 1).getContext('webgl2', { antialias: false, depth: false });
  if (!context) return false;
  const program = context.createProgram();
  for (const [type, source] of [[context.VERTEX_SHADER, VERTEX], [context.FRAGMENT_SHADER, FRAGMENT]]) {
    const shader = context.createShader(type);
    context.shaderSource(shader, source);
    context.compileShader(shader);
    context.attachShader(program, shader);
  }
  context.linkProgram(program);
  if (!context.getProgramParameter(program, context.LINK_STATUS)) return false;
  context.useProgram(program);
  uniforms = Object.fromEntries(['size', 'from', 'to', 'peak', 'bell', 'center'].map((name) => [name, context.getUniformLocation(program, name)]));
  gl = context;
  return true;
}

function draw(el) {
  const { lightStyle: style, lightEdge: edge, lightSize: size } = el;
  const canvas = el.firstElementChild;
  if (!size?.[0] || !size[1] || !canvas || !ready()) return;
  const key = [...size, edge, style.rgb, style.rgb2, style.intensity].join(' ');
  if (canvas.dataset.light === key) return;
  const [width, height] = size;
  gl.canvas.width = width;
  gl.canvas.height = height;
  gl.viewport(0, 0, width, height);
  gl.uniform2f(uniforms.size, width, height);
  gl.uniform3fv(uniforms.from, style.rgb.map((v) => v / 255));
  gl.uniform3fv(uniforms.to, (style.rgb2 ?? style.rgb).map((v) => v / 255));
  gl.uniform1f(uniforms.peak, Glow.peak(style.intensity / 100));
  gl.uniform1f(uniforms.bell, Glow.BELL);
  gl.uniform1f(uniforms.center, edge === 'bottom' ? 1 + Glow.SPILL : -Glow.SPILL);
  gl.drawArrays(gl.TRIANGLES, 0, 3);
  canvas.width = width; // sonst meldet die Flaeche weiter 300 x 150
  canvas.height = height;
  canvas.getContext('bitmaprenderer').transferFromImageBitmap(gl.canvas.transferToImageBitmap());
  canvas.dataset.light = key;
}

// Die Groesse in echten Bildpunkten; meldet sich beim Beobachten, bei neuer Hoehe und beim Aendern des Fensters, vor dem naechsten Bild
const sizes = new ResizeObserver((entries) => {
  for (const entry of entries) {
    const box = entry.devicePixelContentBoxSize[0];
    entry.target.lightSize = [box.inlineSize, box.blockSize];
    draw(entry.target);
  }
});

/** Zeichnet den Schein in die Flaeche (edge 'top' | 'bottom'). false: ohne WebGL, der Aufrufer nimmt den CSS-Verlauf. */
export function drawLight(el, style, edge) {
  if (!ready()) {
    el.replaceChildren();
    return false;
  }
  el.lightStyle = style;
  el.lightEdge = edge;
  if (!el.firstElementChild) {
    el.append(document.createElement('canvas'));
    sizes.observe(el, { box: 'device-pixel-content-box' });
  }
  draw(el);
  return true;
}
