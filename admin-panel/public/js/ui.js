// Tiny DOM toolkit. Everything is built with createElement/textContent, so server data can never inject markup.
const SVG_NS = 'http://www.w3.org/2000/svg';

export function h(tag, props, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k === 'class') el.className = v;
    else if (k === 'dataset') Object.assign(el.dataset, v);
    else if (k === 'style' && typeof v === 'object') Object.assign(el.style, v);
    else if (k.startsWith('on') && typeof v === 'function') el.addEventListener(k.slice(2).toLowerCase(), v);
    else if (k === 'value') el.value = v;
    else if (k === 'checked' || k === 'disabled' || k === 'selected' || k === 'required' || k === 'readOnly' || k === 'multiple') el[k] = !!v;
    else el.setAttribute(k, v === true ? '' : String(v));
  }
  append(el, children);
  return el;
}

export function append(el, children) {
  for (const c of children.flat(Infinity)) {
    if (c === null || c === undefined || c === false) continue;
    el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  }
  return el;
}

export const clear = (el) => { while (el.firstChild) el.removeChild(el.firstChild); return el; };
export const mount = (el, ...children) => append(clear(el), children);

export function svg(tag, attrs = {}, ...children) {
  const el = document.createElementNS(SVG_NS, tag);
  for (const [k, v] of Object.entries(attrs)) if (v !== undefined && v !== null) el.setAttribute(k, String(v));
  for (const c of children.flat()) if (c) el.append(c instanceof Node ? c : document.createTextNode(String(c)));
  return el;
}

const ICONS = {
  dashboard: 'M3 3h7v9H3zM14 3h7v5h-7zM14 12h7v9h-7zM3 16h7v5H3z',
  users: 'M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2M9 11a4 4 0 1 0 0-8 4 4 0 0 0 0 8M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75',
  key: 'M21 2l-2 2m-7.6 7.6a5.5 5.5 0 1 1-7.8 7.8 5.5 5.5 0 0 1 7.8-7.8zM21 2l-9.6 9.6M15.5 7.5l3 3L22 7l-3-3',
  card: 'M2 5h20v14H2zM2 10h20',
  heart: 'M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1-1.1a5.5 5.5 0 0 0-7.8 7.8l1 1.1L12 21l7.8-7.5 1-1.1a5.5 5.5 0 0 0 0-7.8z',
  music: 'M9 18V5l12-2v13M9 18a3 3 0 1 1-6 0 3 3 0 0 1 6 0zM21 16a3 3 0 1 1-6 0 3 3 0 0 1 6 0z',
  megaphone: 'M3 11v2a1 1 0 0 0 1 1h3l8 5V5L7 10H4a1 1 0 0 0-1 1zM19 8a5 5 0 0 1 0 8',
  settings: 'M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6zM19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z',
  log: 'M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M8 13h8M8 17h8M8 9h2',
  logout: 'M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4M16 17l5-5-5-5M21 12H9',
  menu: 'M3 6h18M3 12h18M3 18h18',
  refresh: 'M23 4v6h-6M1 20v-6h6M3.5 9a9 9 0 0 1 14.9-3.4L23 10M1 14l4.6 4.4A9 9 0 0 0 20.5 15',
  plus: 'M12 5v14M5 12h14',
  search: 'M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16zM21 21l-4.3-4.3',
  copy: 'M9 9h11v11H9zM5 15H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h10a1 1 0 0 1 1 1v1',
  download: 'M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3',
  trash: 'M3 6h18M8 6V4a1 1 0 0 1 1-1h6a1 1 0 0 1 1 1v2M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6',
  edit: 'M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z',
  close: 'M18 6L6 18M6 6l12 12',
  upload: 'M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12',
  check: 'M20 6L9 17l-5-5',
};
export function icon(name, size = 18) {
  return svg('svg', { viewBox: '0 0 24 24', width: size, height: size, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.8, 'stroke-linecap': 'round', 'stroke-linejoin': 'round', 'aria-hidden': 'true', class: 'icon' },
    svg('path', { d: ICONS[name] || ICONS.dashboard }));
}

// ---- formatting
const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 });
export const fmtMoney = (paise) => inr.format((Number(paise) || 0) / 100);
export const fmtNum = (n) => new Intl.NumberFormat('en-IN').format(Number(n) || 0);
export const fmtDate = (v) => (v ? new Date(v).toLocaleDateString(undefined, { year: 'numeric', month: 'short', day: 'numeric' }) : '—');
export const fmtDateTime = (v) => (v ? new Date(v).toLocaleString(undefined, { year: 'numeric', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit' }) : '—');
export function fmtDuration(sec) {
  sec = Math.round(Number(sec) || 0);
  const hrs = Math.floor(sec / 3600); const m = Math.floor((sec % 3600) / 60);
  return hrs ? `${fmtNum(hrs)}h ${m}m` : `${m}m`;
}
export function toLocalInput(v) {
  const d = v ? new Date(v) : new Date();
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}
export const fromLocalInput = (s) => (s ? new Date(s).toISOString() : null);

// ---- small components
const BADGE_KIND = {
  active: 'ok', paid: 'ok', premium: 'gold', admin: 'purple', free: 'muted', expired: 'warn', used_up: 'warn',
  disabled: 'bad', failed: 'bad', cancelled: 'muted', created: 'blue', refunded: 'warn', partially_refunded: 'warn',
  subscription: 'blue', contribution: 'purple', processed: 'ok', user: 'muted', payment: 'blue', redeem: 'purple',
};
export const badge = (text, kind) => h('span', { class: `badge ${BADGE_KIND[kind || text] || 'muted'}` }, String(text).replace(/_/g, ' '));

export function toast(message, type = 'ok') {
  let root = document.getElementById('toasts');
  if (!root) { root = h('div', { id: 'toasts', role: 'status', 'aria-live': 'polite' }); document.body.append(root); }
  const t = h('div', { class: `toast ${type}` }, message);
  root.append(t);
  setTimeout(() => t.classList.add('out'), type === 'bad' ? 6000 : 3000);
  setTimeout(() => t.remove(), type === 'bad' ? 6400 : 3400);
}

export function copyText(text) {
  const done = () => toast('Copied to clipboard');
  if (navigator.clipboard?.writeText) navigator.clipboard.writeText(text).then(done, () => fallbackCopy(text, done));
  else fallbackCopy(text, done);
}
function fallbackCopy(text, done) {
  const ta = h('textarea', { style: { position: 'fixed', opacity: '0' } }); ta.value = text;
  document.body.append(ta); ta.select();
  try { document.execCommand('copy'); done(); } catch { toast('Copy failed – select the text manually', 'bad'); }
  ta.remove();
}

export function download(filename, text, mime = 'text/plain') {
  const url = URL.createObjectURL(new Blob([text], { type: `${mime};charset=utf-8` }));
  const a = h('a', { href: url, download: filename });
  document.body.append(a); a.click(); a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 2000);
}
export const csvCell = (v) => { let s = String(v ?? ''); if (/^[=+\-@]/.test(s)) s = `'${s}`; return /[",\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s; };

// ---- modal / drawer
let openCount = 0;
export function modal({ title, body, actions = [], wide = false, drawer = false, onClose }) {
  const prev = document.activeElement;
  const close = () => {
    overlay.remove(); openCount -= 1;
    if (!openCount) document.body.classList.remove('noscroll');
    document.removeEventListener('keydown', onKey);
    prev?.focus?.(); onClose?.();
  };
  const onKey = (e) => { if (e.key === 'Escape' && overlay === [...document.querySelectorAll('.overlay')].pop()) close(); };
  const panel = h('div', { class: `panel ${wide ? 'wide' : ''} ${drawer ? 'drawer' : ''}`, role: 'dialog', 'aria-modal': 'true', 'aria-label': title },
    h('div', { class: 'panel-head' }, h('h2', null, title), h('button', { class: 'icon-btn', 'aria-label': 'Close', onClick: close }, icon('close'))),
    h('div', { class: 'panel-body' }, body),
    actions.length ? h('div', { class: 'panel-foot' }, actions) : null);
  const overlay = h('div', { class: 'overlay', onMousedown: (e) => { if (e.target === overlay) close(); } }, panel);
  document.body.append(overlay); document.body.classList.add('noscroll'); openCount += 1;
  document.addEventListener('keydown', onKey);
  panel.querySelector('input,select,textarea,button.primary')?.focus();
  return { close, panel };
}

export function confirmDialog({ title, message, confirmText = 'Confirm', danger = false }) {
  return new Promise((resolve) => {
    let settled = false;
    const done = (v) => { if (!settled) { settled = true; resolve(v); } };
    const m = modal({
      title, body: h('p', { class: 'confirm-text' }, message), onClose: () => done(false),
      actions: [
        h('button', { class: 'btn', onClick: () => { done(false); m.close(); } }, 'Cancel'),
        h('button', { class: `btn ${danger ? 'danger' : 'primary'}`, onClick: () => { done(true); m.close(); } }, confirmText),
      ],
    });
  });
}

// ---- forms
export function field(label, control, hint) {
  return h('label', { class: 'field' }, h('span', { class: 'field-label' }, label), control, hint ? h('span', { class: 'hint' }, hint) : null);
}
export const input = (props = {}) => h('input', { type: 'text', ...props });
export const select = (options, value, props = {}) => {
  const el = h('select', props, options.map(([v, l]) => h('option', { value: v, selected: String(v) === String(value) }, l)));
  el.value = String(value ?? options[0]?.[0] ?? '');
  return el;
};
export function toggle(checked, props = {}) {
  return h('label', { class: 'switch' }, h('input', { type: 'checkbox', checked, ...props }), h('span', { class: 'slider' }));
}
export function busy(btn, fn) {
  return async (...a) => {
    if (btn.disabled) return undefined;
    btn.disabled = true; btn.classList.add('loading');
    try { return await fn(...a); } finally { btn.disabled = false; btn.classList.remove('loading'); }
  };
}

export function pager({ page, pageSize, total }, go) {
  const pages = Math.max(1, Math.ceil(total / pageSize));
  return h('div', { class: 'pager' },
    h('span', { class: 'muted' }, total ? `${fmtNum((page - 1) * pageSize + 1)}–${fmtNum(Math.min(total, page * pageSize))} of ${fmtNum(total)}` : 'No results'),
    h('div', { class: 'pager-btns' },
      h('button', { class: 'btn small', disabled: page <= 1, onClick: () => go(page - 1) }, 'Previous'),
      h('span', { class: 'muted' }, `Page ${page} / ${pages}`),
      h('button', { class: 'btn small', disabled: page >= pages, onClick: () => go(page + 1) }, 'Next')));
}

export function table(columns, rows, { empty = 'Nothing here yet.', onRow } = {}) {
  const head = h('tr', null, columns.map((c) => h('th', { class: c.class }, c.title)));
  const body = rows.map((r) => {
    const tr = h('tr', { class: onRow ? 'clickable' : '', tabindex: onRow ? '0' : null,
      onClick: onRow ? (e) => { if (!e.target.closest('button,a,input,label')) onRow(r); } : null,
      onKeydown: onRow ? (e) => { if (e.key === 'Enter' && e.target === tr) onRow(r); } : null },
    columns.map((c) => h('td', { class: c.class, 'data-label': c.title }, c.render(r))));
    return tr;
  });
  return h('div', { class: 'table-wrap' }, h('table', null, h('thead', null, head),
    h('tbody', null, rows.length ? body : h('tr', null, h('td', { colspan: columns.length, class: 'empty' }, empty)))));
}

export const spinner = (text = 'Loading…') => h('div', { class: 'loading-box' }, h('div', { class: 'spinner' }), h('span', null, text));
export const errorBox = (e, retry) => h('div', { class: 'card error-box' }, h('strong', null, 'Something went wrong'), h('p', null, e?.message || String(e)),
  retry ? h('button', { class: 'btn', onClick: retry }, 'Try again') : null);

export const debounce = (fn, ms = 300) => { let t; return (...a) => { clearTimeout(t); t = setTimeout(() => fn(...a), ms); }; };
