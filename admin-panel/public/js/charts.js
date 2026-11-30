// Hand-drawn SVG charts (no libraries). Each chart is responsive via viewBox and has hover tooltips.
import { svg, h } from './ui.js';

const W = 640; const H = 220; const PAD = { l: 44, r: 12, t: 12, b: 26 };

function niceMax(v) {
  if (v <= 0) return 1;
  const p = 10 ** Math.floor(Math.log10(v));
  const n = v / p;
  return (n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10) * p;
}

function frame(labels, max, fmt) {
  const g = svg('g');
  for (let i = 0; i <= 4; i += 1) {
    const y = PAD.t + ((H - PAD.t - PAD.b) * i) / 4;
    g.append(svg('line', { x1: PAD.l, x2: W - PAD.r, y1: y, y2: y, class: 'grid' }));
    g.append(svg('text', { x: PAD.l - 6, y: y + 4, class: 'axis', 'text-anchor': 'end' }, fmt(max - (max * i) / 4)));
  }
  const step = Math.ceil(labels.length / 6);
  labels.forEach((l, i) => {
    if (i % step === 0 || i === labels.length - 1) {
      const x = PAD.l + ((W - PAD.l - PAD.r) * (i + 0.5)) / labels.length;
      g.append(svg('text', { x, y: H - 6, class: 'axis', 'text-anchor': 'middle' }, l.slice(5)));
    }
  });
  return g;
}

export function barChart({ labels, values, color = 'var(--gold)', format = (v) => String(Math.round(v)), title }) {
  const max = niceMax(Math.max(0, ...values));
  const root = svg('svg', { viewBox: `0 0 ${W} ${H}`, class: 'chart', role: 'img', 'aria-label': title });
  root.append(frame(labels, max, format));
  const bw = (W - PAD.l - PAD.r) / labels.length;
  values.forEach((v, i) => {
    const bh = ((H - PAD.t - PAD.b) * v) / max;
    const r = svg('rect', { x: PAD.l + i * bw + bw * 0.18, y: H - PAD.b - bh, width: bw * 0.64, height: Math.max(bh, v > 0 ? 1.5 : 0), rx: 2, fill: color, class: 'bar' });
    r.append(svg('title', {}, `${labels[i]}: ${format(v)}`));
    root.append(r);
  });
  return h('div', { class: 'chart-wrap' }, root);
}

export function lineChart({ labels, values, color = 'var(--purple)', format = (v) => String(Math.round(v)), title }) {
  const max = niceMax(Math.max(0, ...values));
  const root = svg('svg', { viewBox: `0 0 ${W} ${H}`, class: 'chart', role: 'img', 'aria-label': title });
  root.append(frame(labels, max, format));
  const n = labels.length;
  const px = (i) => PAD.l + ((W - PAD.l - PAD.r) * (i + 0.5)) / n;
  const py = (v) => H - PAD.b - ((H - PAD.t - PAD.b) * v) / max;
  const pts = values.map((v, i) => [px(i), py(v)]);
  const line = pts.map((p, i) => `${i ? 'L' : 'M'}${p[0].toFixed(1)} ${p[1].toFixed(1)}`).join(' ');
  const gid = `g${Math.random().toString(36).slice(2, 8)}`;
  root.append(svg('defs', {}, svg('linearGradient', { id: gid, x1: 0, y1: 0, x2: 0, y2: 1 },
    svg('stop', { offset: '0%', 'stop-color': color, 'stop-opacity': 0.35 }), svg('stop', { offset: '100%', 'stop-color': color, 'stop-opacity': 0 }))));
  root.append(svg('path', { d: `${line} L${px(n - 1).toFixed(1)} ${H - PAD.b} L${px(0).toFixed(1)} ${H - PAD.b} Z`, fill: `url(#${gid})` }));
  root.append(svg('path', { d: line, fill: 'none', stroke: color, 'stroke-width': 2.2, 'stroke-linejoin': 'round', 'stroke-linecap': 'round' }));
  pts.forEach((p, i) => {
    const c = svg('circle', { cx: p[0], cy: p[1], r: 3.4, fill: color, class: 'dot' });
    c.append(svg('title', {}, `${labels[i]}: ${format(values[i])}`));
    root.append(c);
  });
  return h('div', { class: 'chart-wrap' }, root);
}

export function donut({ parts, size = 150 }) {
  const total = parts.reduce((s, p) => s + p.value, 0);
  const r = 52; const c = 2 * Math.PI * r;
  const root = svg('svg', { viewBox: '0 0 140 140', width: size, height: size, role: 'img', 'aria-label': 'Payment status breakdown' });
  root.append(svg('circle', { cx: 70, cy: 70, r, fill: 'none', stroke: 'var(--line)', 'stroke-width': 16 }));
  let off = 0;
  if (total > 0) {
    for (const p of parts) {
      if (!p.value) continue;
      const len = (p.value / total) * c;
      const seg = svg('circle', { cx: 70, cy: 70, r, fill: 'none', stroke: p.color, 'stroke-width': 16, 'stroke-dasharray': `${len} ${c - len}`, 'stroke-dashoffset': -off, transform: 'rotate(-90 70 70)' });
      seg.append(svg('title', {}, `${p.label}: ${p.value}`));
      root.append(seg); off += len;
    }
  }
  root.append(svg('text', { x: 70, y: 76, 'text-anchor': 'middle', class: 'donut-num' }, String(total)));
  return root;
}
