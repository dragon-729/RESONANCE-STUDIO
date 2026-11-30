import { h, mount, badge, table, pager, field, input, select, modal, confirmDialog, toast, spinner, icon, copyText, download, csvCell, fmtDate, fmtDateTime, fromLocalInput, errorBox, busy } from '../ui.js';
import { get, post, patch, del, qs } from '../api.js';

const DURATIONS = [['1', '1 day'], ['3', '3 days'], ['7', '7 days'], ['15', '15 days'], ['30', '30 days (1 month)'], ['custom', 'Custom duration…']];

export default async function render(root) {
  let tab = 'keys';
  const content = h('div');
  const tabs = h('div', { class: 'tabs', role: 'tablist' });
  const setTab = (t) => { tab = t; drawTabs(); (t === 'keys' ? loadKeys : loadRedemptions)(); };
  const drawTabs = () => mount(tabs, [['keys', 'Keys'], ['redemptions', 'Redemption history']].map(([id, label]) =>
    h('button', { class: `tab ${tab === id ? 'active' : ''}`, role: 'tab', 'aria-selected': String(tab === id), onClick: () => setTab(id) }, label)));

  // ---------------------------------------------------------------- generator
  function generator(onDone) {
    const dur = select(DURATIONS, '7', { 'aria-label': 'Duration' });
    const custom = input({ type: 'number', min: 1, max: 3650, value: 60, placeholder: 'Days' });
    const customField = field('Custom days', custom); customField.hidden = true;
    dur.addEventListener('change', () => { customField.hidden = dur.value !== 'custom'; });
    const count = input({ type: 'number', min: 1, max: 500, value: 1 });
    const max = input({ type: 'number', min: 1, max: 100000, value: 1 });
    const exp = input({ type: 'datetime-local' });
    const label = input({ maxlength: 80, placeholder: 'e.g. Giveaway Dec' });
    const prefix = input({ maxlength: 6, placeholder: 'optional, e.g. YT', style: { textTransform: 'uppercase' } });
    const btn = h('button', { class: 'btn primary', type: 'button' }, icon('key', 16), 'Generate keys');
    btn.addEventListener('click', busy(btn, async () => {
      const durationDays = dur.value === 'custom' ? Number(custom.value) : Number(dur.value);
      const body = { durationDays, count: Number(count.value), maxRedemptions: Number(max.value) };
      if (!Number.isInteger(durationDays) || durationDays < 1 || durationDays > 3650) return toast('Duration must be 1–3650 days', 'bad');
      if (!Number.isInteger(body.count) || body.count < 1 || body.count > 500) return toast('Number of keys must be 1–500', 'bad');
      if (!Number.isInteger(body.maxRedemptions) || body.maxRedemptions < 1) return toast('Max redemptions must be at least 1', 'bad');
      if (exp.value) body.expiresAt = fromLocalInput(exp.value);
      if (label.value.trim()) body.label = label.value.trim();
      if (prefix.value.trim()) body.prefix = prefix.value.trim().toUpperCase();
      try { const r = await post('/v1/admin/keys', body); showKeys(r.keys, body); onDone(); } catch (e) { toast(e.message, 'bad'); }
    }));
    return h('div', { class: 'card', style: { marginBottom: '18px' } }, h('h3', null, 'Generate premium keys'),
      h('div', { class: 'form-grid' }, field('Duration', dur), customField, field('How many keys', count, '1 = single key, up to 500 at once'),
        field('Max redemptions per key', max, 'How many different users can use each key'), field('Key expires (optional)', exp, 'After this date the key stops working'),
        field('Label (optional)', label), field('Prefix (optional)', prefix, 'A–Z / 0–9, up to 6')), btn);
  }

  function showKeys(keys, opts) {
    const text = keys.map((k) => k.key).join('\n');
    const csv = ['key,duration_days,max_redemptions,expires_at,label', ...keys.map((k) => [k.key, opts.durationDays, opts.maxRedemptions, opts.expiresAt || '', opts.label || ''].map(csvCell).join(','))].join('\n');
    modal({ title: `${keys.length} key${keys.length > 1 ? 's' : ''} generated`, wide: true,
      body: h('div', null,
        h('div', { class: 'notice' }, h('strong', null, 'Copy these keys now. '), 'For security only a hash is stored, so the keys cannot be shown again.'),
        h('div', { class: 'keybox mono', tabindex: '0' }, keys.map((k) => h('div', null, k.key)))),
      actions: [h('button', { class: 'btn', onClick: () => copyText(text) }, icon('copy', 16), 'Copy all'),
        h('button', { class: 'btn', onClick: () => download(`resonance-keys-${Date.now()}.csv`, csv, 'text/csv') }, icon('download', 16), 'Download CSV')] });
  }

  // ---------------------------------------------------------------- keys list
  const listBox = h('div');
  let page = 1;
  async function loadKeys() {
    mount(content, generator(() => { page = 1; refreshList(); }), listBox);
    await refreshList();
  }
  async function refreshList() {
    mount(listBox, spinner());
    try {
      const r = await get(`/v1/admin/keys${qs({ page, pageSize: 25 })}`);
      const t = table([
        { title: 'Key', render: (k) => h('span', { class: 'mono' }, `••••-••••-••••-${k.keyHint}`) },
        { title: 'Label', render: (k) => k.label || '—' },
        { title: 'Duration', render: (k) => `${k.durationDays} d` },
        { title: 'Used', class: 'num', render: (k) => `${k.redeemedCount} / ${k.maxRedemptions}` },
        { title: 'Expires', render: (k) => fmtDate(k.expiresAt) },
        { title: 'Status', render: (k) => badge(k.status) },
        { title: 'Created', render: (k) => fmtDate(k.createdAt) },
        { title: '', render: (k) => h('div', { class: 'cell-actions' },
          h('button', { class: 'btn small', onClick: () => history(k) }, 'History'),
          h('button', { class: 'btn small', onClick: async () => { try { await patch(`/v1/admin/keys/${k.id}`, { disabled: !k.disabled }); toast(k.disabled ? 'Key enabled' : 'Key disabled'); refreshList(); } catch (e) { toast(e.message, 'bad'); } } }, k.disabled ? 'Enable' : 'Disable'),
          h('button', { class: 'btn small danger', 'aria-label': 'Delete key', onClick: async () => {
            if (!await confirmDialog({ title: 'Delete key', message: `Permanently delete the key ending ${k.keyHint}? Users who already redeemed it keep their premium time.`, confirmText: 'Delete', danger: true })) return;
            try { await del(`/v1/admin/keys/${k.id}`); toast('Key deleted'); refreshList(); } catch (e) { toast(e.message, 'bad'); }
          } }, icon('trash', 14))) },
      ], r.keys, { empty: 'No keys yet. Generate your first key above.' });
      t.querySelector('table').classList.add('stack-mobile');
      mount(listBox, h('h3', { style: { margin: '6px 0 10px' } }, 'All keys'), t, pager(r, (p) => { page = p; refreshList(); }));
    } catch (e) { mount(listBox, errorBox(e, refreshList)); }
  }
  async function history(k) {
    const body = h('div', null, spinner());
    modal({ title: `Redemptions · ••••${k.keyHint}`, wide: true, body });
    try {
      const r = await get(`/v1/admin/keys/${k.id}/redemptions`);
      mount(body, table([{ title: 'User', render: (x) => x.userEmail || x.userId || 'deleted user' }, { title: 'Days granted', render: (x) => x.days }, { title: 'Redeemed', render: (x) => fmtDateTime(x.redeemedAt) }], r.redemptions, { empty: 'This key has not been redeemed yet.' }));
    } catch (e) { mount(body, errorBox(e)); }
  }

  // ---------------------------------------------------------------- all redemptions
  let rpage = 1;
  async function loadRedemptions() {
    mount(content, spinner());
    try {
      const r = await get(`/v1/admin/redemptions${qs({ page: rpage, pageSize: 25 })}`);
      const t = table([{ title: 'User', render: (x) => x.userEmail || 'deleted user' }, { title: 'Key', render: (x) => h('span', { class: 'mono' }, `••••${x.keyHint}`) },
        { title: 'Label', render: (x) => x.keyLabel || '—' }, { title: 'Days', render: (x) => x.days }, { title: 'Redeemed', render: (x) => fmtDateTime(x.redeemedAt) }], r.redemptions, { empty: 'No redemptions yet.' });
      t.querySelector('table').classList.add('stack-mobile');
      mount(content, t, pager(r, (p) => { rpage = p; loadRedemptions(); }));
    } catch (e) { mount(content, errorBox(e, loadRedemptions)); }
  }

  mount(root, h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Premium redeem keys'), h('p', null, 'Generate activation keys users can enter under “Have a Premium Key?” in the app'))), tabs, content);
  drawTabs();
  await loadKeys();
}
