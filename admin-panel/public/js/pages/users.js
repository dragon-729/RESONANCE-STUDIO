import { h, mount, clear, badge, table, pager, field, input, select, modal, confirmDialog, toast, spinner, icon, debounce, fmtDate, fmtDateTime, fmtMoney, fmtDuration, toLocalInput, fromLocalInput, errorBox } from '../ui.js';
import { get, post, qs } from '../api.js';

const statusOf = (u) => (u.role === 'admin' ? 'admin' : u.isPremium ? 'premium' : u.premiumUntil ? 'expired' : 'free');

export default async function render(root, { me }) {
  const state = { search: '', filter: 'all', page: 1 };
  const list = h('div');
  const searchBox = input({ type: 'search', placeholder: 'Search email, name or user id…', 'aria-label': 'Search users', onInput: debounce((e) => { state.search = e.target.value.trim(); state.page = 1; load(); }) });
  const filter = select([['all', 'All users'], ['premium', 'Premium'], ['free', 'Free'], ['expired', 'Expired'], ['admin', 'Administrators']], 'all', { 'aria-label': 'Filter', onChange: (e) => { state.filter = e.target.value; state.page = 1; load(); } });

  async function load() {
    mount(list, spinner());
    try {
      const r = await get(`/v1/admin/users${qs({ search: state.search, filter: state.filter, page: state.page, pageSize: 25 })}`);
      mount(list,
        table([
          { title: 'User', render: (u) => h('div', null, h('strong', null, u.email || '—'), h('div', { class: 'sub' }, u.displayName || '')) },
          { title: 'Status', render: (u) => badge(statusOf(u)) },
          { title: 'Premium until', render: (u) => (u.role === 'admin' ? 'Unlimited' : fmtDate(u.premiumUntil)) },
          { title: 'Joined', render: (u) => fmtDate(u.createdAt) },
          { title: 'Last seen', render: (u) => fmtDateTime(u.lastSeenAt) },
        ], r.users, { onRow: (u) => openUser(u.id), empty: 'No users match.' }),
        pager(r, (p) => { state.page = p; load(); }));
      list.querySelector('table')?.classList.add('stack-mobile');
    } catch (e) { mount(list, errorBox(e, load)); }
  }

  async function openUser(id) {
    const body = h('div', null, spinner());
    const m = modal({ title: 'User details', body, drawer: true });
    async function refresh() {
      let d;
      try { d = await get(`/v1/admin/users/${id}`); } catch (e) { mount(body, errorBox(e)); return; }
      const u = d.user; const isAdmin = u.role === 'admin'; const self = u.id === me.id;
      const days = input({ type: 'number', min: 1, max: 3650, value: 30, 'aria-label': 'Days' });
      const expiry = input({ type: 'datetime-local', value: toLocalInput(u.premiumUntil && new Date(u.premiumUntil) > new Date() ? u.premiumUntil : Date.now() + 30 * 86400000) });
      const act = async (payload, ok) => {
        try { await post(`/v1/admin/users/${id}/premium`, payload); toast(ok); await refresh(); load(); } catch (e) { toast(e.message, 'bad'); }
      };
      const d1 = () => { const n = Number(days.value); if (!Number.isInteger(n) || n < 1 || n > 3650) { toast('Enter whole days between 1 and 3650', 'bad'); return null; } return n; };
      mount(body,
        h('div', { class: 'row', style: { justifyContent: 'space-between' } }, h('div', null, h('h2', null, u.email || 'Unknown'), h('div', { class: 'muted' }, u.displayName || 'No display name')), badge(statusOf(u))),
        h('dl', { class: 'kv section' },
          h('dt', null, 'User ID'), h('dd', { class: 'mono' }, u.id),
          h('dt', null, 'Role'), h('dd', null, isAdmin ? 'Administrator (unlimited premium, no expiry)' : 'User'),
          h('dt', null, 'Premium until'), h('dd', null, isAdmin ? 'Unlimited' : fmtDateTime(u.premiumUntil)),
          h('dt', null, 'Joined'), h('dd', null, fmtDateTime(u.createdAt)),
          h('dt', null, 'Last seen'), h('dd', null, fmtDateTime(u.lastSeenAt)),
          h('dt', null, 'Listening'), h('dd', null, `${d.sessionsSummary.count} sessions · ${fmtDuration(d.sessionsSummary.totalSeconds)}`)),
        h('div', { class: 'section' }, h('h3', null, 'Premium management'),
          isAdmin ? h('div', { class: 'notice info' }, 'Administrators already have unlimited premium. Remove the admin role first to manage a time-limited membership.') : null,
          h('div', { class: 'form-grid' }, field('Days', days)),
          h('div', { class: 'row' },
            h('button', { class: 'btn primary', onClick: () => { const n = d1(); if (n) act({ action: 'activate', days: n }, `Activated ${n} day(s)`); } }, 'Activate / add days'),
            h('button', { class: 'btn', onClick: () => { const n = d1(); if (n) act({ action: 'extend', days: n }, `Extended by ${n} day(s)`); } }, 'Extend'),
            h('button', { class: 'btn danger', onClick: async () => { if (await confirmDialog({ title: 'Revoke premium', message: `Remove premium access from ${u.email}?`, confirmText: 'Revoke', danger: true })) act({ action: 'revoke' }, 'Premium revoked'); } }, 'Revoke')),
          h('div', { class: 'row', style: { marginTop: '14px', alignItems: 'flex-end' } }, field('Set exact expiry', expiry),
            h('button', { class: 'btn', style: { marginBottom: '14px' }, onClick: () => act({ action: 'set_expiry', expiresAt: fromLocalInput(expiry.value) }, 'Expiry updated') }, 'Set expiry'))),
        h('div', { class: 'section' }, h('h3', null, 'Developer / administrator access'),
          h('p', { class: 'muted' }, 'Administrators get unlimited premium without payment. The role is stored on the server and verified on every request.'),
          h('button', { class: isAdmin ? 'btn danger' : 'btn purple', disabled: self && isAdmin, title: self && isAdmin ? 'You cannot remove your own admin role' : '',
            onClick: async () => {
              const role = isAdmin ? 'user' : 'admin';
              if (!await confirmDialog({ title: isAdmin ? 'Remove administrator' : 'Make administrator', message: isAdmin ? `Remove admin access from ${u.email}?` : `Give ${u.email} full administrator access and unlimited premium?`, confirmText: 'Confirm', danger: isAdmin })) return;
              try { await post(`/v1/admin/users/${id}/role`, { role }); toast('Role updated'); await refresh(); load(); } catch (e) { toast(e.message, 'bad'); }
            } }, isAdmin ? 'Remove administrator role' : 'Make administrator')),
        h('div', { class: 'section' }, h('h3', null, 'Subscription history'),
          table([
            { title: 'Source', render: (s) => badge(s.source) }, { title: 'Days', render: (s) => s.days ?? '—' },
            { title: 'Starts', render: (s) => fmtDate(s.startsAt) }, { title: 'Expires', render: (s) => fmtDate(s.expiresAt) },
            { title: 'Note', render: (s) => (s.revokedAt ? 'revoked' : s.note || '') }], d.subscriptions, { empty: 'No subscriptions.' })),
        h('div', { class: 'section' }, h('h3', null, 'Payments'),
          table([
            { title: 'Date', render: (p) => fmtDate(p.createdAt) }, { title: 'Type', render: (p) => badge(p.type) }, { title: 'Status', render: (p) => badge(p.status) },
            { title: 'Amount', class: 'num', render: (p) => fmtMoney(p.amountPaise) }, { title: 'Payment ID', render: (p) => h('span', { class: 'mono' }, p.razorpayPaymentId || '—') }], d.payments, { empty: 'No payments.' })),
        h('div', { class: 'section' }, h('h3', null, 'Redeemed keys'),
          table([{ title: 'Key', render: (r) => h('span', { class: 'mono' }, `••••-${r.keyHint}`) }, { title: 'Label', render: (r) => r.keyLabel || '' },
            { title: 'Days', render: (r) => r.days }, { title: 'When', render: (r) => fmtDateTime(r.redeemedAt) }], d.redemptions, { empty: 'No keys redeemed.' })));
    }
    await refresh();
    return m;
  }

  mount(root,
    h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Users'), h('p', null, 'Search accounts, manage premium access and administrator roles'))),
    h('div', { class: 'toolbar' }, h('div', { class: 'search' }, icon('search', 16), searchBox), filter), list);
  await load();
}
