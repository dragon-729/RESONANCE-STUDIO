import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createContext, KEY_SECRET } from './helpers/context.js';
import { signCheckout } from './helpers/fakes.js';

const DAY = 86400000;
let ctx;
before(async () => { ctx = await createContext(); });
after(async () => { await ctx.close(); });

const me = async (u) => (await ctx.api('GET', '/v1/me', { token: u.token })).body;
const subCount = async (u) => (await ctx.db.query('select count(*)::int n from public.subscriptions where user_id = $1', [u.id])).rows[0].n;

test('orders are created server-side with the fixed plan prices', async () => {
  const u = await ctx.newUser();
  const expected = { d1: 200, d3: 1000, d7: 4000, d15: 8000, d30: 9900 };
  for (const [planId, paise] of Object.entries(expected)) {
    const r = await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId } });
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.equal(r.body.amountPaise, paise);
    assert.equal(r.body.currency, 'INR');
    assert.equal(r.body.keyId, 'rzp_test_KEYID');
    assert.match(r.body.orderId, /^order_/);
    assert.equal(ctx.razorpay.orders_map.get(r.body.orderId).amount, paise);
    assert.equal(r.body.keySecret, undefined);
  }
  const bad = await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd999' } });
  assert.equal(bad.status, 400);
  // a client-supplied amount is ignored
  const sneaky = await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd30', amountPaise: 1 } });
  assert.equal(sneaky.body.amountPaise, 9900);
  assert.equal((await ctx.api('POST', '/v1/payments/order', { body: { planId: 'd1' } })).status, 401);
});

test('verified payment activates premium with the right expiry', async () => {
  const u = await ctx.newUser();
  assert.equal((await me(u)).isPremium, false);
  const before = Date.now();
  const { verify } = await ctx.buyPlan(u, 'd7');
  assert.equal(verify.status, 200, JSON.stringify(verify.body));
  assert.equal(verify.body.status, 'paid');
  assert.equal(verify.body.me.isPremium, true);
  const exp = new Date(verify.body.subscription.expiresAt).getTime();
  assert.ok(Math.abs(exp - (before + 7 * DAY)) < 15000);
  const m = await me(u);
  assert.equal(m.isPremium, true);
  assert.equal(m.entitlements.bands, 'all');
  assert.ok(m.remainingSeconds > 6.9 * 86400);
  assert.equal(m.unlimited, false);
  const h = await ctx.api('GET', '/v1/payments/history', { token: u.token });
  assert.equal(h.body.payments[0].status, 'paid');
  assert.equal(h.body.payments[0].amountPaise, 4000);
  assert.equal(h.body.subscriptions.length, 1);
});

test('invalid signature never activates premium', async () => {
  const u = await ctx.newUser();
  const o = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd30' } })).body;
  const v = await ctx.api('POST', '/v1/payments/verify', { token: u.token, body: {
    razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_forged1', razorpay_signature: 'a'.repeat(64) } });
  assert.equal(v.status, 400);
  assert.equal(v.body.error.code, 'payment_failed');
  // signature computed with the wrong secret
  const v2 = await ctx.api('POST', '/v1/payments/verify', { token: u.token, body: {
    razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_forged2', razorpay_signature: signCheckout('wrong_secret', o.orderId, 'pay_forged2') } });
  assert.equal(v2.status, 400);
  // signature for a different payment id
  const v3 = await ctx.api('POST', '/v1/payments/verify', { token: u.token, body: {
    razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_forged3', razorpay_signature: signCheckout(KEY_SECRET, o.orderId, 'pay_other') } });
  assert.equal(v3.status, 400);
  assert.equal((await me(u)).isPremium, false);
  assert.equal(await subCount(u), 0);
});

test("one user cannot verify another user's order", async () => {
  const a = await ctx.newUser(); const b = await ctx.newUser();
  const o = (await ctx.api('POST', '/v1/payments/order', { token: a.token, body: { planId: 'd1' } })).body;
  const v = await ctx.api('POST', '/v1/payments/verify', { token: b.token, body: {
    razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_steal001', razorpay_signature: signCheckout(KEY_SECRET, o.orderId, 'pay_steal001') } });
  assert.equal(v.status, 404);
  assert.equal((await me(b)).isPremium, false);
});

test('verifying the same payment twice activates only once', async () => {
  const u = await ctx.newUser();
  const { order, paymentId, verify } = await ctx.buyPlan(u, 'd3');
  const first = verify.body.subscription.expiresAt;
  const again = await ctx.api('POST', '/v1/payments/verify', { token: u.token, body: {
    razorpay_order_id: order.orderId, razorpay_payment_id: paymentId, razorpay_signature: signCheckout(KEY_SECRET, order.orderId, paymentId) } });
  assert.equal(again.status, 200);
  assert.equal(again.body.subscription.expiresAt, first);
  // concurrent verifies
  await Promise.all([1, 2, 3].map(() => ctx.api('POST', '/v1/payments/verify', { token: u.token, body: {
    razorpay_order_id: order.orderId, razorpay_payment_id: paymentId, razorpay_signature: signCheckout(KEY_SECRET, order.orderId, paymentId) } })));
  assert.equal(await subCount(u), 1);
});

test('webhook + client verify together activate once', async () => {
  const u = await ctx.newUser();
  const o = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd15' } })).body;
  const wh = ctx.webhookBody('payment.captured', { payment: { entity: { id: 'pay_wh000001', order_id: o.orderId, amount: 8000, status: 'captured' } } });
  const r1 = await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: wh.headers });
  assert.equal(r1.status, 200);
  assert.equal((await me(u)).isPremium, true);
  const r2 = await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: wh.headers });
  assert.equal(r2.body.duplicate, true);
  // same payment via a different event id (order.paid) + client verify
  const wh2 = ctx.webhookBody('order.paid', { payment: { entity: { id: 'pay_wh000001', order_id: o.orderId, amount: 8000 } } });
  await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh2.raw, headers: wh2.headers });
  const v = await ctx.api('POST', '/v1/payments/verify', { token: u.token, body: {
    razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_wh000001', razorpay_signature: signCheckout(KEY_SECRET, o.orderId, 'pay_wh000001') } });
  assert.equal(v.status, 200);
  assert.equal(await subCount(u), 1);
});

test('webhook rejects bad or missing signatures and mismatching amounts', async () => {
  const u = await ctx.newUser();
  const o = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd7' } })).body;
  const wh = ctx.webhookBody('payment.captured', { payment: { entity: { id: 'pay_bad00001', order_id: o.orderId, amount: 4000 } } });
  const bad = await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: { ...wh.headers, 'x-razorpay-signature': 'f'.repeat(64) } });
  assert.equal(bad.status, 400);
  const none = await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: { 'content-type': 'application/json' } });
  assert.equal(none.status, 400);
  const tampered = await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw.replace('4000', '1'), headers: wh.headers });
  assert.equal(tampered.status, 400);
  assert.equal((await me(u)).isPremium, false);
  // signed, but amount differs from our order -> ignored
  const wrongAmt = ctx.webhookBody('payment.captured', { payment: { entity: { id: 'pay_amt00001', order_id: o.orderId, amount: 100 } } });
  const ok = await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wrongAmt.raw, headers: wrongAmt.headers });
  assert.equal(ok.status, 200);
  assert.equal((await me(u)).isPremium, false);
});

test('failed and cancelled payments are recorded and can never downgrade a paid one', async () => {
  const u = await ctx.newUser();
  const a = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd1' } })).body;
  const f = await ctx.api('POST', '/v1/payments/failed', { token: u.token, body: { razorpay_order_id: a.orderId, code: 'BAD_REQUEST_ERROR', description: 'declined' } });
  assert.equal(f.body.status, 'failed');
  const b = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd1' } })).body;
  const c = await ctx.api('POST', '/v1/payments/failed', { token: u.token, body: { razorpay_order_id: b.orderId, cancelled: true } });
  assert.equal(c.body.status, 'cancelled');
  assert.equal((await me(u)).isPremium, false);
  const { order, verify } = await ctx.buyPlan(u, 'd1');
  assert.equal(verify.status, 200);
  const after = await ctx.api('POST', '/v1/payments/failed', { token: u.token, body: { razorpay_order_id: order.orderId, code: 'X' } });
  assert.equal(after.body.status, 'paid');
  assert.equal((await me(u)).isPremium, true);
  const hist = (await ctx.api('GET', '/v1/payments/history', { token: u.token })).body.payments.map((p) => p.status).sort();
  assert.deepEqual(hist, ['cancelled', 'failed', 'paid']);
  // webhook payment.failed
  const d = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd3' } })).body;
  const wh = ctx.webhookBody('payment.failed', { payment: { entity: { id: 'pay_f0000001', order_id: d.orderId, error_code: 'E1', error_description: 'bank declined' } } });
  await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: wh.headers });
  const row = (await ctx.db.query('select status, failure_code from public.payments where razorpay_order_id = $1', [d.orderId])).rows[0];
  assert.equal(row.status, 'failed'); assert.equal(row.failure_code, 'E1');
});

test('extending an active membership continues from its current expiry', async () => {
  const u = await ctx.newUser();
  const first = (await ctx.buyPlan(u, 'd3')).verify.body.subscription.expiresAt;
  const second = (await ctx.buyPlan(u, 'd7')).verify.body.subscription;
  assert.equal(new Date(second.startsAt).getTime(), new Date(first).getTime());
  assert.equal(new Date(second.expiresAt).getTime(), new Date(first).getTime() + 7 * DAY);
  assert.equal(await subCount(u), 2);
});

test('premium expires and renewing starts from now', async () => {
  const u = await ctx.newUser();
  await ctx.buyPlan(u, 'd1');
  ctx.state.offsetMs = 2 * DAY;
  try {
    const m = await me(u);
    assert.equal(m.isPremium, false);
    assert.equal(m.remainingSeconds, null);
    assert.ok(m.premiumExpiresAt);
    assert.deepEqual(m.entitlements.bands, ['delta', 'alpha']);
    const sub = (await ctx.buyPlan(u, 'd1')).verify.body.subscription;
    assert.ok(Math.abs(new Date(sub.expiresAt).getTime() - (Date.now() + 3 * DAY)) < 20000);
  } finally { ctx.state.offsetMs = 0; }
});

test('contributions work but never grant premium', async () => {
  const u = await ctx.newUser();
  const o = await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr: 50, message: 'Great app!' } });
  assert.equal(o.status, 200, JSON.stringify(o.body));
  assert.equal(o.body.amountPaise, 5000);
  const v = await ctx.api('POST', '/v1/contributions/verify', { token: u.token, body: {
    razorpay_order_id: o.body.orderId, razorpay_payment_id: 'pay_contrib01', razorpay_signature: signCheckout(KEY_SECRET, o.body.orderId, 'pay_contrib01') } });
  assert.equal(v.status, 200);
  assert.equal(v.body.status, 'paid');
  assert.equal(v.body.contribution.amountPaise, 5000);
  const m = await me(u);
  assert.equal(m.isPremium, false);
  assert.equal(await subCount(u), 0);
  const h = await ctx.api('GET', '/v1/contributions/history', { token: u.token });
  assert.equal(h.body.contributions.length, 1);
  assert.equal(h.body.contributions[0].message, 'Great app!');
  // a subscription order can't be verified through the contribution endpoint (and vice versa)
  const sub = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd1' } })).body;
  const cross = await ctx.api('POST', '/v1/contributions/verify', { token: u.token, body: {
    razorpay_order_id: sub.orderId, razorpay_payment_id: 'pay_cross0001', razorpay_signature: signCheckout(KEY_SECRET, sub.orderId, 'pay_cross0001') } });
  assert.equal(cross.status, 404);
  // webhook capture of a contribution also never grants premium
  const o2 = (await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr: 5 } })).body;
  const wh = ctx.webhookBody('payment.captured', { payment: { entity: { id: 'pay_contrib02', order_id: o2.orderId, amount: 500 } } });
  await ctx.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: wh.headers });
  assert.equal((await me(u)).isPremium, false);
  assert.equal((await ctx.api('GET', '/v1/contributions/history', { token: u.token })).body.contributions.length, 2);
});

test('contribution amounts are validated', async () => {
  const u = await ctx.newUser();
  for (const amountInr of [0, -5, 50001, 12.5, '10']) {
    const r = await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr } });
    assert.equal(r.status, 400, `amount ${amountInr}`);
  }
  assert.equal((await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr: 5, message: 'x'.repeat(281) } })).status, 400);
  assert.equal((await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr: 1 } })).status, 200);
  assert.equal((await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr: 50000 } })).status, 200);
});

test('restore membership: a captured but unverified payment is activated from /me', async () => {
  const u = await ctx.newUser();
  const o = (await ctx.api('POST', '/v1/payments/order', { token: u.token, body: { planId: 'd7' } })).body;
  ctx.razorpay.capture(o.orderId, 'pay_restore01');
  const m = await me(u);
  assert.equal(m.isPremium, true);
  assert.equal(await subCount(u), 1);
});

test('refund webhooks: partial keeps premium, full refund revokes the days', async () => {
  const u = await ctx.newUser();
  const { order, paymentId } = await ctx.buyPlan(u, 'd7');
  const part = ctx.webhookBody('refund.processed', { refund: { entity: { id: 'rfnd_p1', payment_id: paymentId, amount: 1000 } } });
  await ctx.api('POST', '/v1/webhooks/razorpay', { raw: part.raw, headers: part.headers });
  let p = (await ctx.db.query('select status, refunded_paise from public.payments where razorpay_order_id = $1', [order.orderId])).rows[0];
  assert.equal(p.status, 'partially_refunded'); assert.equal(p.refunded_paise, 1000);
  assert.equal((await me(u)).isPremium, true);
  const full = ctx.webhookBody('refund.processed', { refund: { entity: { id: 'rfnd_p2', payment_id: paymentId, amount: 3000 } } });
  await ctx.api('POST', '/v1/webhooks/razorpay', { raw: full.raw, headers: full.headers });
  p = (await ctx.db.query('select status, refunded_paise from public.payments where razorpay_order_id = $1', [order.orderId])).rows[0];
  assert.equal(p.status, 'refunded'); assert.equal(p.refunded_paise, 4000);
  assert.equal((await me(u)).isPremium, false);
  assert.equal((await ctx.db.query('select count(*)::int n from public.refunds')).rows[0].n >= 2, true);
});

test('webhook with REVOKE_ON_REFUND=false keeps premium', async () => {
  const c2 = await createContext({ config: { revokeOnRefund: false } });
  try {
    const u = await c2.newUser();
    const { paymentId } = await c2.buyPlan(u, 'd7');
    const wh = c2.webhookBody('refund.processed', { refund: { entity: { id: 'rfnd_k1', payment_id: paymentId, amount: 4000 } } });
    await c2.api('POST', '/v1/webhooks/razorpay', { raw: wh.raw, headers: wh.headers });
    assert.equal((await c2.api('GET', '/v1/me', { token: u.token })).body.isPremium, true);
  } finally { await c2.close(); }
});
