import { h, mount, badge, table, field, input, toggle, modal, confirmDialog, toast, spinner, icon, fmtDateTime, errorBox, busy } from '../ui.js';
import { get, post, put, del } from '../api.js';

export default async function render(root) {
  const box = h('div');
  async function load() {
    mount(box, spinner());
    try {
      const r = await get('/v1/admin/announcements');
      const t = table([
        { title: 'Title', render: (a) => h('div', null, h('strong', null, a.title), h('div', { class: 'sub' }, a.body.length > 120 ? `${a.body.slice(0, 120)}…` : a.body)) },
        { title: 'Published', render: (a) => fmtDateTime(a.createdAt) },
        { title: 'Visible in app', render: (a) => toggle(a.active, { 'aria-label': `Visible: ${a.title}`, onChange: async (e) => { try { await put(`/v1/admin/announcements/${a.id}`, { active: e.target.checked }); toast('Saved'); } catch (er) { toast(er.message, 'bad'); load(); } } }) },
        { title: '', render: (a) => h('div', { class: 'cell-actions' }, h('button', { class: 'btn small', onClick: () => edit(a) }, icon('edit', 14), 'Edit'),
          h('button', { class: 'btn small danger', 'aria-label': `Delete ${a.title}`, onClick: async () => {
            if (!await confirmDialog({ title: 'Delete announcement', message: `Delete “${a.title}”?`, confirmText: 'Delete', danger: true })) return;
            try { await del(`/v1/admin/announcements/${a.id}`); toast('Deleted'); load(); } catch (e) { toast(e.message, 'bad'); }
          } }, icon('trash', 14))) },
      ], r.announcements, { empty: 'No announcements yet.' });
      t.querySelector('table').classList.add('stack-mobile');
      mount(box, t);
    } catch (e) { mount(box, errorBox(e, load)); }
  }
  function edit(a) {
    const creating = !a;
    const title = input({ value: a?.title || '', maxlength: 120 });
    const body = h('textarea', { maxlength: 2000 }); body.value = a?.body || '';
    const active = toggle(a ? a.active : true);
    const save = h('button', { class: 'btn primary' }, creating ? 'Publish' : 'Save');
    const m = modal({ title: creating ? 'New announcement' : 'Edit announcement', body: h('div', null, field('Title', title), field('Message', body), h('div', { class: 'row' }, h('span', { class: 'field-label' }, 'Visible in the app'), active)),
      actions: [h('button', { class: 'btn', onClick: () => m.close() }, 'Cancel'), save] });
    save.addEventListener('click', busy(save, async () => {
      if (!title.value.trim()) return toast('Title is required', 'bad');
      const payload = { title: title.value.trim(), body: body.value, active: active.querySelector('input').checked };
      try { creating ? await post('/v1/admin/announcements', payload) : await put(`/v1/admin/announcements/${a.id}`, payload); toast('Saved'); m.close(); load(); } catch (e) { toast(e.message, 'bad'); }
    }));
  }
  mount(root, h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Announcements'), h('p', null, 'Messages shown inside the app')),
    h('button', { class: 'btn primary', onClick: () => edit(null) }, icon('plus', 16), 'New announcement')), box);
  await load();
}
