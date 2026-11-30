import { h, mount, fmtMoney, fmtNum, fmtDuration, spinner, icon, errorBox } from '../ui.js';
import { get } from '../api.js';
import { barChart, lineChart, donut } from '../charts.js';

const stat = (label, value, sub, tone = '') => h('div', { class: `card stat ${tone}` }, h('div', { class: 'label' }, label), h('div', { class: 'value' }, value), sub ? h('div', { class: 'sub' }, sub) : null);

export default async function render(root) {
  const load = async () => {
    mount(root, spinner());
    let s;
    try { s = await get('/v1/admin/stats'); } catch (e) { mount(root, errorBox(e, load)); return; }
    const labels = s.series.days;
    mount(root,
      h('div', { class: 'page-head' }, h('div', null, h('h1', null, 'Dashboard'), h('p', null, 'Users, revenue and listening activity')),
        h('button', { class: 'btn', onClick: load }, icon('refresh', 16), 'Refresh')),
      h('div', { class: 'grid stats' },
        stat('Registered users', fmtNum(s.users.total), `${fmtNum(s.users.active30d)} active in 30 days`),
        stat('Premium users', fmtNum(s.users.premium), 'paid, redeemed or admin-granted', 'gold'),
        stat('Free users', fmtNum(s.users.free)),
        stat('Expired memberships', fmtNum(s.users.expired)),
        stat('Administrators', fmtNum(s.users.admins), 'unlimited premium', 'purple')),
      h('div', { class: 'grid stats' },
        stat('Total revenue', fmtMoney(s.revenue.totalPaise), 'all successful payments', 'gold'),
        stat('Subscriptions', fmtMoney(s.revenue.subscriptionPaise)),
        stat('Developer contributions', fmtMoney(s.revenue.contributionPaise), 'voluntary, no premium', 'purple'),
        stat('Refunded', fmtMoney(s.revenue.refundedPaise)),
        stat('Redeem keys', fmtNum(s.keys.total), `${fmtNum(s.keys.active)} active · ${fmtNum(s.keys.redemptions)} redemptions`, 'blue'),
        stat('Listening time', fmtDuration(s.listening.totalSeconds), `${fmtNum(s.listening.sessions)} sessions`)),
      h('div', { class: 'grid charts' },
        h('div', { class: 'card' }, h('h3', null, 'New users · last 30 days'), barChart({ labels, values: s.series.signups, color: 'var(--blue)', title: 'New users per day' })),
        h('div', { class: 'card' }, h('h3', null, 'Revenue (₹) · last 30 days'), lineChart({ labels, values: s.series.revenuePaise.map((p) => p / 100), color: 'var(--gold)', format: (v) => (v >= 1000 ? `${(v / 1000).toFixed(1)}k` : String(Math.round(v))), title: 'Revenue per day' })),
        h('div', { class: 'card' }, h('h3', null, 'Listening minutes · last 30 days'), barChart({ labels, values: s.series.listeningMinutes, color: 'var(--purple)', title: 'Listening minutes per day' })),
        h('div', { class: 'card' }, h('h3', null, 'Payments by outcome'),
          h('div', { class: 'split' },
            donut({ parts: [
              { label: 'Paid', value: s.payments.paid, color: '#4ade80' }, { label: 'Failed / cancelled', value: s.payments.failed, color: '#f87171' },
              { label: 'Pending', value: s.payments.pending, color: '#647CFF' }, { label: 'Refunded', value: s.payments.refunded, color: '#E9A93F' }] }),
            h('div', { class: 'legend' },
              h('div', null, h('i', { style: { background: '#4ade80' } }), `Paid · ${fmtNum(s.payments.paid)}`),
              h('div', null, h('i', { style: { background: '#f87171' } }), `Failed / cancelled · ${fmtNum(s.payments.failed)}`),
              h('div', null, h('i', { style: { background: '#647CFF' } }), `Pending · ${fmtNum(s.payments.pending)}`),
              h('div', null, h('i', { style: { background: '#E9A93F' } }), `Refunded · ${fmtNum(s.payments.refunded)}`))))));
  };
  await load();
}
