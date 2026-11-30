import { createPgliteDb } from './pglite.js';
import { createFakeAuth, createFakeRazorpay, createFakeStorage, signCheckout } from './fakes.js';
import { createApp } from '../../src/app.js';
import { hmacHex } from '../../src/lib/crypto.js';

export const KEY_SECRET = 'test_key_secret_123';
export const WEBHOOK_SECRET = 'test_webhook_secret_456';

export async function createContext(overrides = {}) {
  const db = overrides.db || await createPgliteDb();
  const auth = createFakeAuth(db);
  const razorpay = createFakeRazorpay();
  const storage = createFakeStorage();
  const state = { offsetMs: 0 };
  const config = {
    env: 'test', appEnv: 'development', settingsTtlMs: 0,
    razorpay: { keyId: 'rzp_test_KEYID', keySecret: KEY_SECRET, webhookSecret: WEBHOOK_SECRET },
    keyPepper: 'test-pepper-0123456789abcdef',
    adminEmails: [], corsOrigins: [],
    rateLimit: { global: { windowMs: 60000, max: 100000 }, auth: { windowMs: 60000, max: 100000 }, redeem: { windowMs: 600000, max: 8 } },
    ...overrides.config,
  };
  const clock = () => new Date(Date.now() + state.offsetMs);
  const app = createApp({ db, auth, razorpay, storage, config, clock });
  const server = await new Promise((resolve) => { const s = app.listen(0, '127.0.0.1', () => resolve(s)); });
  const base = `http://127.0.0.1:${server.address().port}`;

  async function api(method, path, { token, body, headers = {}, raw } = {}) {
    const h = { ...headers };
    if (token) h.Authorization = `Bearer ${token}`;
    let payload;
    if (raw !== undefined) payload = raw;
    else if (body !== undefined) { h['Content-Type'] = 'application/json'; payload = JSON.stringify(body); }
    const res = await fetch(base + path, { method, headers: h, body: payload });
    const text = await res.text();
    let json = null;
    try { json = text ? JSON.parse(text) : null; } catch { json = { raw: text }; }
    return { status: res.status, body: json, headers: res.headers };
  }

  let seq = 0;
  async function newUser(email = `user${++seq}_${Date.now() % 100000}@example.test`, password = 'password123') {
    const r = await api('POST', '/v1/auth/signup', { body: { email, password, displayName: email.split('@')[0] } });
    if (r.status !== 201) throw new Error(`signup failed ${r.status} ${JSON.stringify(r.body)}`);
    const token = r.body.session.accessToken;
    await api('GET', '/v1/me', { token }); // creates the profile
    return { id: r.body.user.id, email, password, token, refreshToken: r.body.session.refreshToken };
  }
  async function makeAdmin(user) {
    await db.query(`insert into public.user_roles (user_id, role) values ($1, 'admin') on conflict do nothing`, [user.id]);
    return user;
  }
  const newAdmin = async (email) => makeAdmin(await newUser(email));

  async function buyPlan(user, planId = 'd1', paymentId = `pay_${Math.random().toString(36).slice(2, 12)}`) {
    const o = await api('POST', '/v1/payments/order', { token: user.token, body: { planId } });
    if (o.status !== 200) throw new Error(`order failed ${JSON.stringify(o.body)}`);
    const v = await api('POST', '/v1/payments/verify', { token: user.token, body: {
      razorpay_order_id: o.body.orderId, razorpay_payment_id: paymentId,
      razorpay_signature: signCheckout(KEY_SECRET, o.body.orderId, paymentId) } });
    return { order: o.body, verify: v, paymentId };
  }

  function webhookBody(event, payload, eventId = `evt_${Math.random().toString(36).slice(2, 12)}`) {
    const raw = JSON.stringify({ event, payload });
    return { raw, headers: { 'x-razorpay-signature': hmacHex(WEBHOOK_SECRET, raw), 'x-razorpay-event-id': eventId, 'content-type': 'application/json' } };
  }

  return {
    db, auth, razorpay, storage, app, server, base, api, newUser, newAdmin, makeAdmin, buyPlan, webhookBody, state, clock,
    async close() { await new Promise((r) => server.close(r)); await db.close(); },
  };
}
