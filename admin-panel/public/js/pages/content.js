import { h, mount, badge, table, field, input, select, toggle, modal, confirmDialog, toast, spinner, icon, debounce, fmtNum, errorBox, busy } from '../ui.js';
import { get, post, put, del, uploadFile } from '../api.js';

const BANDS = [['', 'None / mixed'], ['delta', 'Delta (0.5–4 Hz)'], ['theta', 'Theta (4–8 Hz)'], ['alpha', 'Alpha (8–13 Hz)'], ['beta', 'Beta (13–30 Hz)'], ['gamma', 'Gamma (30–100 Hz)']];
const ID_RE = /^[a-z0-9][a-z0-9_-]{1,63}$/;

export default async function render(root) {
  let tab = 'tracks';
  let cats = [];
  const content = h('div');
  const tabs = h('div', { class: 'tabs', role: 'tablist' });
  const drawTabs = () => mount(tabs, [['tracks', 'Music tracks'], ['soundscapes', 'Soundscapes'], ['categories', 'Categories']].map(([id, l]) =>
    h('button', { class: `tab ${tab === id ? 'active' : ''}`, role: 'tab', onClick: () => { tab = id; drawTabs(); load(); } }, l)));

  async function load() {
    mount(content, spinner());
    try {
      cats = (await get('/v1/admin/categories')).categories;
      if (tab === 'categories') await categoriesView();
      else await mediaView(tab);
    } catch (e) { mount(content, errorBox(e, load)); }
  }

  // ------------------------------------------------------------ tracks & soundscapes
  async function mediaView(kind) {
    const isTrack = kind === 'tracks';
    const r = await get(`/v1/admin/${kind}`);
    const rows = r[kind];
    let q = '';
    const box = h('div');
    const catTitle = (id) => cats.find((c) => c.id === id)?.title || id;
    const quick = async (row, patchBody) => {
      try { await put(`/v1/admin/${kind}/${row.id}`, patchBody); toast('Saved'); await load(); } catch (e) { toast(e.message, 'bad'); await load(); }
    };
    const draw = () => {
      const f = rows.filter((x) => !q || `${x.title} ${x.id}`.toLowerCase().includes(q));
      const t = table([
        { title: 'Art', render: (x) => (x.artworkUrl ? h('img', { class: 'preview', src: x.artworkUrl, alt: '', loading: 'lazy', style: { width: '38px', height: '38px' } })
          : h('span', { class: 'swatch', style: { background: `linear-gradient(135deg, ${x.art?.[0] || '#222'}, ${x.art?.[1] || '#444'})` } })) },
        { title: 'Title', render: (x) => h('div', null, h('strong', null, x.title), h('div', { class: 'sub mono' }, x.id)) },
        { title: isTrack ? 'Category' : 'Group', render: (x) => catTitle(isTrack ? x.category : x.group) },
        isTrack ? { title: 'Band', render: (x) => x.band || '—' } : null,
        isTrack ? { title: 'Length', render: (x) => `${Math.round(x.durationSec / 60)} min` } : null,
        { title: 'Audio', render: (x) => (x.audioUrl ? badge('file', 'blue') : h('span', { class: 'muted' }, 'generated')) },
        { title: 'Premium', render: (x) => toggle(x.premium, { 'aria-label': `Premium: ${x.title}`, onChange: (e) => quick(x, { premium: e.target.checked }) }) },
        { title: 'Active', render: (x) => toggle(x.active, { 'aria-label': `Active: ${x.title}`, onChange: (e) => quick(x, { active: e.target.checked }) }) },
        { title: '', render: (x) => h('div', { class: 'cell-actions' },
          h('button', { class: 'btn small', onClick: () => editor(x) }, icon('edit', 14), 'Edit'),
          h('button', { class: 'btn small danger', 'aria-label': `Delete ${x.title}`, onClick: async () => {
            if (!await confirmDialog({ title: 'Delete item', message: `Delete “${x.title}” permanently? Consider switching it to inactive instead.`, confirmText: 'Delete', danger: true })) return;
            try { await del(`/v1/admin/${kind}/${x.id}`); toast('Deleted'); load(); } catch (e) { toast(e.message, 'bad'); }
          } }, icon('trash', 14))) },
      ].filter(Boolean), f, { empty: 'Nothing matches.' });
      t.querySelector('table').classList.add('stack-mobile');
      mount(box, t);
    };
    mount(content,
      h('div', { class: 'toolbar' },
        h('div', { class: 'search' }, icon('search', 16), input({ type: 'search', placeholder: `Search ${kind}…`, 'aria-label': 'Search', onInput: debounce((e) => { q = e.target.value.trim().toLowerCase(); draw(); }, 150) })),
        h('span', { class: 'muted' }, `${fmtNum(rows.length)} items`), h('div', { style: { flex: 1 } }),
        h('button', { class: 'btn primary', onClick: () => editor(null) }, icon('plus', 16), isTrack ? 'Add track' : 'Add soundscape')),
      box);
    draw();

    function editor(row) {
      const creating = !row;
      const groupCats = cats.filter((c) => (isTrack ? c.kind === 'track' : c.kind === 'soundscape'));
      const id = input({ value: row?.id || '', disabled: !creating, placeholder: 'auto from title', maxlength: 64 });
      const title = input({ value: row?.title || '', maxlength: 100, required: true });
      const category = select(groupCats.map((c) => [c.id, c.title]), isTrack ? row?.category : row?.group);
      const description = h('textarea', { maxlength: 600 }); description.value = row?.description || '';
      const band = select(BANDS, row?.band || '');
      const minutes = input({ type: 'number', min: 1, max: 1440, value: Math.round((row?.durationSec || 1800) / 60) });
      const sort = input({ type: 'number', min: 0, max: 100000, value: row?.sort ?? 0 });
      const premium = toggle(row ? row.premium : true); const active = toggle(row ? row.active : true);
      const c1 = input({ type: 'color', value: row?.art?.[0] || '#2a1b5e' }); const c2 = input({ type: 'color', value: row?.art?.[1] || '#e9a93f' });
      const artUrl = input({ type: 'url', value: row?.artworkUrl || '', placeholder: 'https://…' });
      const audioUrl = input({ type: 'url', value: row?.audioUrl || '', placeholder: 'Leave empty to use the built-in synthesised audio' });
      const recipe = h('textarea', { class: 'code', spellcheck: 'false' });
      recipe.value = JSON.stringify(row?.recipe || (isTrack ? { mode: 'binaural', carrier: 200, beat: 10, toneGain: 0.3, pad: { root: 110, chord: [1, 1.25, 1.5, 2], gain: 0.25, lfo: 0.04 }, noise: { color: 'pink', gain: 0.05, cutoff: 900 }, scapes: [], bells: 0 } : { kind: 'rain', intensity: 0.6, tone: 0.5 }), null, 2);

      const uploader = (bucket, accept, target, label) => {
        const file = h('input', { type: 'file', accept, 'aria-label': label });
        const status = h('span', { class: 'hint' });
        const btn = h('button', { class: 'btn small', type: 'button' }, icon('upload', 14), `Upload ${bucket === 'audio' ? 'audio' : 'image'}`);
        btn.addEventListener('click', busy(btn, async () => {
          const f = file.files[0];
          if (!f) return toast('Choose a file first', 'bad');
          status.textContent = 'Uploading…';
          try { target.value = await uploadFile(bucket, f); status.textContent = 'Uploaded ✓ – remember to Save'; } catch (e) { status.textContent = ''; toast(e.message, 'bad'); }
        }));
        return h('div', { class: 'row' }, file, btn, status);
      };

      const save = h('button', { class: 'btn primary' }, creating ? 'Create' : 'Save changes');
      const m = modal({ title: creating ? (isTrack ? 'Add track' : 'Add soundscape') : `Edit “${row.title}”`, wide: true,
        body: h('div', null,
          h('div', { class: 'form-grid' }, field('Title', title), creating ? field('ID (slug)', id, 'lowercase, a–z 0–9 - _') : field('ID', id), field(isTrack ? 'Category' : 'Group', category),
            isTrack ? field('Frequency band', band) : null, isTrack ? field('Length (minutes)', minutes) : null, field('Sort order', sort)),
          field('Description', description),
          h('div', { class: 'row', style: { gap: '28px', marginBottom: '14px' } }, h('div', { class: 'row' }, h('span', { class: 'field-label' }, 'Premium'), premium), h('div', { class: 'row' }, h('span', { class: 'field-label' }, 'Active (visible in app)'), active),
            h('div', { class: 'row' }, h('span', { class: 'field-label' }, 'Artwork colours'), c1, c2)),
          field('Artwork image URL', artUrl), uploader('artwork', 'image/png,image/jpeg,image/webp', artUrl, 'Artwork file'),
          h('div', { style: { height: '14px' } }),
          field('Audio file URL (optional)', audioUrl, 'Only hand out to entitled users; premium items hide it from free users'), uploader('audio', 'audio/mpeg,audio/mp4,audio/aac,audio/ogg,audio/wav,audio/flac,audio/webm', audioUrl, 'Audio file'),
          h('div', { style: { height: '14px' } }),
          field('Synthesis recipe (JSON)', recipe, 'Used by the app audio engine. Edit carefully.')),
        actions: [h('button', { class: 'btn', onClick: () => m.close() }, 'Cancel'), save] });

      save.addEventListener('click', busy(save, async () => {
        let rec;
        try { rec = JSON.parse(recipe.value); if (!rec || typeof rec !== 'object' || Array.isArray(rec)) throw new Error('not an object'); } catch { return toast('Recipe must be a valid JSON object', 'bad'); }
        if (!title.value.trim()) return toast('Title is required', 'bad');
        if (creating && id.value.trim() && !ID_RE.test(id.value.trim())) return toast('ID must be a lowercase slug', 'bad');
        if (!category.value) return toast('Choose a category first (create one in the Categories tab)', 'bad');
        const body = {
          title: title.value.trim(), description: description.value, premium: premium.querySelector('input').checked, active: active.querySelector('input').checked,
          sort: Number(sort.value) || 0, art: [c1.value, c2.value], recipe: rec, artworkUrl: artUrl.value.trim() || null, audioUrl: audioUrl.value.trim() || null,
          ...(isTrack ? { category: category.value, band: band.value || null, durationSec: Math.max(1, Math.round(Number(minutes.value) * 60)) } : { group: category.value }),
        };
        try {
          if (creating) await post(`/v1/admin/${kind}`, { ...body, ...(id.value.trim() ? { id: id.value.trim() } : {}) });
          else await put(`/v1/admin/${kind}/${row.id}`, body);
          toast(creating ? 'Created' : 'Saved'); m.close(); load();
        } catch (e) { toast(e.message, 'bad'); }
      }));
    }
  }

  // ------------------------------------------------------------ categories
  async function categoriesView() {
    const t = table([
      { title: 'ID', render: (c) => h('span', { class: 'mono' }, c.id) }, { title: 'Title', render: (c) => h('strong', null, c.title) },
      { title: 'For', render: (c) => badge(c.kind === 'soundscape' ? 'soundscape' : 'track', c.kind === 'soundscape' ? 'purple' : 'blue') },
      { title: 'Sort', class: 'num', render: (c) => c.sort }, { title: 'Active', render: (c) => (c.active ? badge('active') : badge('disabled')) },
      { title: '', render: (c) => h('div', { class: 'cell-actions' }, h('button', { class: 'btn small', onClick: () => catEditor(c) }, icon('edit', 14), 'Edit'),
        h('button', { class: 'btn small danger', 'aria-label': `Delete ${c.title}`, onClick: async () => {
          if (!await confirmDialog({ title: 'Delete category', message: `Delete category “${c.title}”? It must not contain any items.`, confirmText: 'Delete', danger: true })) return;
          try { await del(`/v1/admin/categories/${c.id}`); toast('Deleted'); load(); } catch (e) { toast(e.message, 'bad'); }
        } }, icon('trash', 14))) },
    ], cats, { empty: 'No categories.' });
    t.querySelector('table').classList.add('stack-mobile');
    mount(content, h('div', { class: 'toolbar' }, h('div', { style: { flex: 1 } }), h('button', { class: 'btn primary', onClick: () => catEditor(null) }, icon('plus', 16), 'Add category')), t);
  }
  function catEditor(c) {
    const creating = !c;
    const id = input({ value: c?.id || '', disabled: !creating, placeholder: 'auto from title' });
    const title = input({ value: c?.title || '', maxlength: 60 });
    const kind = select([['track', 'Music tracks'], ['soundscape', 'Soundscapes']], c?.kind || 'track', { disabled: !creating });
    const sort = input({ type: 'number', min: 0, max: 1000, value: c?.sort ?? 0 });
    const active = toggle(c ? c.active : true);
    const save = h('button', { class: 'btn primary' }, creating ? 'Create' : 'Save');
    const m = modal({ title: creating ? 'Add category' : `Edit “${c.title}”`,
      body: h('div', null, field('Title', title), creating ? field('ID (slug)', id) : null, creating ? field('Used for', kind) : null, field('Sort order', sort), h('div', { class: 'row' }, h('span', { class: 'field-label' }, 'Active'), active)),
      actions: [h('button', { class: 'btn', onClick: () => m.close() }, 'Cancel'), save] });
    save.addEventListener('click', busy(save, async () => {
      if (!title.value.trim()) return toast('Title is required', 'bad');
      const body = { title: title.value.trim(), sort: Number(sort.value) || 0, active: active.querySelector('input').checked };
      try {
        if (creating) await post('/v1/admin/categories', { ...body, kind: kind.value, ...(id.value.trim() ? { id: id.value.trim() } : {}) });
        else await put(`/v1/admin/categories/${c.id}`, body);
        toast('Saved'); m.close(); load();
      } catch (e) { toast(e.message, 'bad'); }
    }));
  }

  mount(root, h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Content'), h('p', null, 'Manage tracks, soundscapes, artwork, categories and free / premium access'))), tabs, content);
  drawTabs();
  await load();
}
