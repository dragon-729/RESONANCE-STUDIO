// LOCAL SANDBOX ONLY (npm run dev:sandbox).
// Real Postgres (PGlite, in memory) + the real app code, with FAKE Supabase Auth, Storage and Razorpay,
// so the admin panel can be tried in a browser without any cloud account. It refuses to run in production
// and is never imported from src/.
import { randomUUID } from 'node:crypto';

const prod = (v) => String(v || '').toLowerCase() === 'production';
if (prod(process.env.NODE_ENV) || prod(process.env.APP_ENV)) {
  console.error('Refusing to start the sandbox: NODE_ENV/APP_ENV is "production". The sandbox uses fake payments and fake auth.');
  process.exit(1);
}

const { createPgliteDb } = await import('../test/helpers/pglite.js');
const { createFakeAuth, createFakeRazorpay, createFakeStorage, signCheckout } = await import('../test/helpers/fakes.js');
const { createApp } = await import('../src/app.js');
const { createLogger } = await import('../src/log.js');

const KEY_SECRET = 'sandbox_key_secret';
const port = Number(process.env.PORT || 8787);
const db = await createPgliteDb();
const auth = createFakeAuth(db);
const razorpay = createFakeRazorpay();
const config = {
  env: 'development', appEnv: 'development', version: '1.0.0-sandbox', settingsTtlMs: 0,
  razorpay: { keyId: 'rzp_test_SANDBOX', keySecret: KEY_SECRET, webhookSecret: 'sandbox_webhook_secret' },
  keyPepper: 'sandbox-pepper-0123456789', adminEmails: [], corsOrigins: ['http://localhost:5173', 'http://127.0.0.1:5173'],
  rateLimit: { global: { windowMs: 60000, max: 100000 }, auth: { windowMs: 60000, max: 1000 }, redeem: { windowMs: 600000, max: 50 } },
  logger: createLogger(),
};
const app = createApp({ db, auth, razorpay, storage: createFakeStorage(), config });
const server = await new Promise((resolve) => { const s = app.listen(port, '127.0.0.1', () => resolve(s)); });
const base = `http://127.0.0.1:${server.address().port}`;

async function call(method, path, token, body) {
  const res = await fetch(base + path, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const t = await res.text();
  return t ? JSON.parse(t) : null;
}
async function account(email, password, name) {
  const r = await call('POST', '/v1/auth/signup', null, { email, password, displayName: name });
  await call('GET', '/v1/me', r.session.accessToken);
  return { id: r.user.id, token: r.session.accessToken };
}
async function buy(u, planId, n) {
  const o = await call('POST', '/v1/payments/order', u.token, { planId });
  const pay = `pay_sandbox${String(n).padStart(4, '0')}`;
  await call('POST', '/v1/payments/verify', u.token, { razorpay_order_id: o.orderId, razorpay_payment_id: pay, razorpay_signature: signCheckout(KEY_SECRET, o.orderId, pay) });
}

// demo data
const admin = await account('admin@example.test', 'password123', 'Yogesh (admin)');
await db.query(`insert into public.user_roles (user_id, role) values ($1, 'admin') on conflict do nothing`, [admin.id]);
const user = await account('user@example.test', 'password123', 'Demo User');
const extra = [];
for (const [i, n] of ['asha', 'ravi', 'meera', 'kiran'].entries()) extra.push(await account(`${n}@example.test`, 'password123', n[0].toUpperCase() + n.slice(1)));
await buy(extra[0], 'd30', 1); await buy(extra[1], 'd7', 2); await buy(extra[2], 'd1', 3);
const o = await call('POST', '/v1/contributions/order', extra[3].token, { amountInr: 100, message: 'Love the app' });
await call('POST', '/v1/contributions/verify', extra[3].token, { razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_sandbox0099', razorpay_signature: signCheckout(KEY_SECRET, o.orderId, 'pay_sandbox0099') });
const failed = await call('POST', '/v1/payments/order', extra[1].token, { planId: 'd3' });
await call('POST', '/v1/payments/failed', extra[1].token, { razorpay_order_id: failed.orderId, code: 'BAD_REQUEST_ERROR', description: 'Payment declined by bank' });
for (const [i, u] of [extra[0], extra[1], user].entries()) {
  await call('POST', '/v1/sessions', u.token, { sessions: Array.from({ length: 6 }, (_, k) => ({
    id: randomUUID(), startedAt: new Date(Date.now() - (k * 3 + i) * 86400000).toISOString(), durationSec: 600 + k * 240, kind: 'track', refId: 'deep-work', category: 'focus', completed: k % 2 === 0 })) });
}
const k = await call('POST', '/v1/admin/keys', admin.token, { durationDays: 7, count: 2, maxRedemptions: 5, label: 'sandbox demo' });

console.log(`
Resonance Studio SANDBOX API  ->  ${base}
  admin : admin@example.test / password123
  user  : user@example.test  / password123
  demo redeem keys: ${k.keys.map((x) => x.key).join('  ')}
FAKE auth + FAKE Razorpay + in-memory database. Never use in production.
`);
const stop = () => server.close(() => process.exit(0));
process.on('SIGINT', stop); process.on('SIGTERM', stop);
