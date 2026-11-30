import { h, mount, badge, table, pager, field, input, select, modal, toast, spinner, icon, debounce, fmtMoney, fmtDateTime, errorBox, busy } from '../ui.js';
import { get, post, qs } from '../api.js';

export function paymentsView({ title, subtitle, fixed = {}, showRefund = true, showMessage = false }) {
  return async function render(root) {
    const state = { type: fixed.type || '', status: fixed.status || '', search: '', page: 1 };
    let tab = 'payments';
    const content = h('div');
    const tabs = h('div', { class: 'tabs', role: 'tablist' });
    const drawTabs = () => mount(tabs, showRefund ? [['payments', 'Transactions'], ['refunds', 'Refund records']].map(([id, l]) =>
      h('button', { class: `tab ${tab === id ? 'active' : ''}`, role: 'tab', onClick: () => { tab = id; drawTabs(); tab === 'payments' ? loadPayments() : loadRefunds(); } }, l)) : []);

    const totals = h('div', { class: 'grid stats' });
    const list = h('div');

    async function loadPayments() {
      const filters = h('div', { class: 'toolbar' },
        h('div', { class: 'search' }, icon('search', 16), input({ type: 'search', placeholder: 'Search email, order or payment id…', value: state.search, 'aria-label': 'Search', onInput: debounce((e) => { state.search = e.target.value.trim(); state.page = 1; refresh(); }) })),
        fixed.type ? null : select([['', 'All types'], ['subscription', 'Subscriptions'], ['contribution', 'Contributions']], state.type, { 'aria-label': 'Type', onChange: (e) => { state.type = e.target.value; state.page = 1; refresh(); } }),
        fixed.status ? null : select([['', 'All statuses'], ['paid', 'Paid'], ['failed', 'Failed'], ['cancelled', 'Cancelled'], ['created', 'Pending'], ['refunded', 'Refunded'], ['partially_refunded', 'Partially refunded']], state.status, { 'aria-label': 'Status', onChange: (e) => { state.status = e.target.value; state.page = 1; refresh(); } }));
      mount(content, totals, filters, list);
      await refresh();
    }

    async function refresh() {
      mount(list, spinner());
      try {
        const r = await get(`/v1/admin/payments${qs({ ...state, pageSize: 25 })}`);
        mount(totals,
          ...[['Gross revenue', r.totals.grossPaise, 'gold'], ['Subscriptions', r.totals.subscriptionPaise, ''], ['Contributions', r.totals.contributionPaise, 'purple'], ['Refunded', r.totals.refundedPaise, '']]
            .map(([l, v, t]) => h('div', { class: `card stat ${t}` }, h('div', { class: 'label' }, l), h('div', { class: 'value' }, fmtMoney(v)))));
        const cols = [
          { title: 'Date', render: (p) => fmtDateTime(p.createdAt) },
          { title: 'User', render: (p) => p.userEmail || h('span', { class: 'muted' }, 'deleted user') },
          fixed.type ? null : { title: 'Type', render: (p) => badge(p.type) },
          { title: 'Status', render: (p) => h('div', null, badge(p.status), p.failureDescription ? h('div', { class: 'sub' }, p.failureDescription) : null) },
          { title: 'Amount', class: 'num', render: (p) => h('div', null, fmtMoney(p.amountPaise), p.refundedPaise ? h('div', { class: 'sub' }, `refunded ${fmtMoney(p.refundedPaise)}`) : null) },
          showMessage ? { title: 'Message', render: (p) => p.message || h('span', { class: 'muted' }, '—') } : { title: 'Plan', render: (p) => p.planId || '—' },
          { title: 'Razorpay IDs', render: (p) => h('div', { class: 'mono' }, p.razorpayOrderId || '—', h('div', { class: 'sub' }, p.razorpayPaymentId || '')) },
          showRefund ? { title: '', render: (p) => (['paid', 'partially_refunded'].includes(p.status) && p.razorpayPaymentId
            ? h('button', { class: 'btn small danger', onClick: () => refundDialog(p) }, 'Refund') : null) } : null,
        ].filter(Boolean);
        const t = table(cols, r.payments, { empty: 'No transactions match.' });
        t.querySelector('table').classList.add('stack-mobile');
        mount(list, t, pager(r, (p) => { state.page = p; refresh(); }));
      } catch (e) { mount(list, errorBox(e, refresh)); }
    }

    function refundDialog(p) {
      const remaining = p.amountPaise - (p.refundedPaise || 0);
      const amount = input({ type: 'number', min: 1, step: '0.01', max: remaining / 100, value: remaining / 100 });
      const btn = h('button', { class: 'btn danger' }, 'Refund via Razorpay');
      const m = modal({ title: 'Refund payment', body: h('div', null,
        h('p', { class: 'muted' }, `${p.userEmail || 'User'} · ${fmtMoney(p.amountPaise)} · ${p.razorpayPaymentId}`),
        h('div', { class: 'notice' }, 'The money is returned to the customer through Razorpay. A full refund of a subscription also removes the premium days it granted.'),
        field(`Amount in ₹ (max ${remaining / 100})`, amount)), actions: [h('button', { class: 'btn', onClick: () => m.close() }, 'Cancel'), btn] });
      btn.addEventListener('click', busy(btn, async () => {
        const paise = Math.round(Number(amount.value) * 100);
        if (!Number.isInteger(paise) || paise < 1 || paise > remaining) return toast('Enter a valid refund amount', 'bad');
        try { await post(`/v1/admin/payments/${p.id}/refund`, { amountPaise: paise }); toast('Refund submitted'); m.close(); refresh(); } catch (e) { toast(e.message, 'bad'); }
      }));
    }

    let rpage = 1;
    async function loadRefunds() {
      mount(content, spinner());
      try {
        const r = await get(`/v1/admin/refunds${qs({ page: rpage, pageSize: 25 })}`);
        const t = table([{ title: 'Date', render: (x) => fmtDateTime(x.createdAt) }, { title: 'User', render: (x) => x.userEmail || '—' }, { title: 'Type', render: (x) => badge(x.type) },
          { title: 'Amount', class: 'num', render: (x) => fmtMoney(x.amountPaise) }, { title: 'Status', render: (x) => badge(x.status) },
          { title: 'Refund ID', render: (x) => h('span', { class: 'mono' }, x.razorpayRefundId || '—') }], r.refunds, { empty: 'No refunds recorded.' });
        t.querySelector('table').classList.add('stack-mobile');
        mount(content, t, pager(r, (p) => { rpage = p; loadRefunds(); }));
      } catch (e) { mount(content, errorBox(e, loadRefunds)); }
    }

    mount(root, h('div', { class: 'page-head' }, h('div', null, h('h1', null, title), h('p', null, subtitle))), tabs, content);
    drawTabs();
    await loadPayments();
  };
}

export default paymentsView({ title: 'Payments', subtitle: 'Razorpay transactions, revenue and refunds' });
