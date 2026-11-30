import { h, mount, table, pager, spinner, fmtDateTime, errorBox, badge } from '../ui.js';
import { get, qs } from '../api.js';

export default async function render(root) {
  let page = 1;
  const box = h('div');
  async function load() {
    mount(box, spinner());
    try {
      const r = await get(`/v1/admin/audit${qs({ page, pageSize: 50 })}`);
      const t = table([
        { title: 'When', render: (l) => fmtDateTime(l.createdAt) }, { title: 'Admin', render: (l) => l.actorEmail || '—' },
        { title: 'Action', render: (l) => badge(l.action, 'blue') }, { title: 'Target', render: (l) => h('span', { class: 'mono' }, [l.targetType, l.targetId].filter(Boolean).join(' · ') || '—') },
        { title: 'Details', render: (l) => h('div', { class: 'json mono', title: JSON.stringify(l.details) }, JSON.stringify(l.details)) }, { title: 'IP', render: (l) => l.ip || '—' },
      ], r.logs, { empty: 'No audit entries yet.' });
      t.querySelector('table').classList.add('stack-mobile');
      mount(box, t, pager(r, (p) => { page = p; load(); }));
    } catch (e) { mount(box, errorBox(e, load)); }
  }
  mount(root, h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Audit log'), h('p', null, 'Every administrative change, with who did it and when'))), box);
  await load();
}
