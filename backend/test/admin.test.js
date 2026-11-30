import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createContext } from './helpers/context.js';

const DAY = 86400000;
let ctx; let admin;
before(async () => { ctx = await createContext(); admin = await ctx.newAdmin('boss@example.test'); });
after(async () => { await ctx.close(); });

const A = (method, path, body) => ctx.api(method, `/v1/admin${path}`, { token: admin.token, body });
const me = async (u) => (await ctx.api('GET', '/v1/me', { token: u.token })).body;

test('admin endpoints require authentication and the admin role', async () => {
  const user = await ctx.newUser();
  const paths = [['GET', '/stats'], ['GET', '/users'], ['GET', '/keys'], ['POST', '/keys'], ['GET', '/payments'], ['GET', '/tracks'],
    ['GET', '/settings'], ['PUT', '/settings'], ['GET', '/audit'], ['GET', '/announcements'], ['POST', '/uploads/sign']];
  for (const [m, p] of paths) {
    const body = m === 'GET' ? undefined : {};
    assert.equal((await ctx.api(m, `/v1/admin${p}`, { body })).status, 401, `${m} ${p} anon`);
    assert.equal((await ctx.api(m, `/v1/admin${p}`, { token: user.token, body })).status, 403, `${m} ${p} user`);
  }
  assert.equal((await A('GET', '/stats')).status, 200);
});

test('admin / developer account has unlimited premium without any payment', async () => {
  const m = await me(admin);
  assert.equal(m.role, 'admin');
  assert.equal(m.isPremium, true);
  assert.equal(m.unlimited, true);
  assert.equal(m.premiumExpiresAt, null);
  assert.equal(m.remainingSeconds, null);
  assert.equal(m.entitlements.bands, 'all');
  assert.equal(m.entitlements.mixer, true);
  assert.equal(m.entitlements.maxCustomPresets, null);
  // still unlimited long after any date
  ctx.state.offsetMs = 3650 * DAY;
  try { assert.equal((await me(admin)).isPremium, true); } finally { ctx.state.offsetMs = 0; }
});

test('role is read from the database, never from the client', async () => {
  const user = await ctx.newUser();
  const r = await ctx.api('GET', '/v1/admin/stats', { token: user.token, headers: { 'X-Role': 'admin' } });
  assert.equal(r.status, 403);
  assert.equal((await ctx.api('PATCH', '/v1/me', { token: user.token, body: { displayName: 'x', role: 'admin' } })).status, 200);
  assert.equal((await me(user)).role, 'user');
});

test('ADMIN_EMAILS bootstraps the first admin only while no admin exists', async () => {
  const c = await createContext({ config: { adminEmails: ['owner@example.test', 'second@example.test'] } });
  try {
    const stranger = await c.newUser('stranger@example.test');
    assert.equal((await c.api('GET', '/v1/me', { token: stranger.token })).body.role, 'user');
    const owner = await c.newUser('Owner@Example.test'.toLowerCase());
    assert.equal((await c.api('GET', '/v1/me', { token: owner.token })).body.role, 'admin');
    const second = await c.newUser('second@example.test');
    assert.equal((await c.api('GET', '/v1/me', { token: second.token })).body.role, 'user');
    // the owner can then promote the second one from the panel
    const up = await c.api('POST', `/v1/admin/users/${second.id}/role`, { token: owner.token, body: { role: 'admin' } });
    assert.equal(up.status, 200);
    assert.equal((await c.api('GET', '/v1/me', { token: second.token })).body.role, 'admin');
    const log = (await c.db.query(`select 1 from public.audit_logs where action = 'admin.bootstrap'`)).rows;
    assert.equal(log.length, 1);
  } finally { await c.close(); }
});

test('the last administrator cannot be demoted', async () => {
  const c = await createContext();
  try {
    const only = await c.newAdmin();
    const r = await c.api('POST', `/v1/admin/users/${only.id}/role`, { token: only.token, body: { role: 'user' } });
    assert.equal(r.status, 409);
    const other = await c.newUser();
    await c.api('POST', `/v1/admin/users/${other.id}/role`, { token: only.token, body: { role: 'admin' } });
    assert.equal((await c.api('POST', `/v1/admin/users/${only.id}/role`, { token: other.token, body: { role: 'user' } })).status, 200);
    assert.equal((await c.api('GET', '/v1/admin/stats', { token: only.token })).status, 403);
  } finally { await c.close(); }
});

test('stats, user list, search, filters and detail', async () => {
  const u = await ctx.newUser('findme@example.test');
  await ctx.buyPlan(u, 'd30');
  await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [{ id: crypto.randomUUID(), startedAt: new Date().toISOString(), durationSec: 600, kind: 'track', completed: true }] } });
  const s = (await A('GET', '/stats')).body;
  assert.ok(s.users.total >= 2); assert.ok(s.users.premium >= 1); assert.ok(s.users.admins >= 1);
  assert.ok(s.revenue.subscriptionPaise >= 9900);
  assert.ok(s.payments.paid >= 1);
  assert.equal(s.series.days.length, 30);
  assert.equal(s.series.signups.length, 30);
  assert.ok(s.listening.totalSeconds >= 600);
  const found = (await A('GET', '/users?search=findme')).body;
  assert.equal(found.total, 1);
  assert.equal(found.users[0].email, 'findme@example.test');
  assert.equal(found.users[0].isPremium, true);
  assert.equal((await A('GET', '/users?search=%25')).body.total, 0); // wildcard is escaped
  assert.ok((await A('GET', '/users?filter=premium')).body.users.every((x) => x.isPremium && x.role === 'user'));
  assert.ok((await A('GET', '/users?filter=admin')).body.users.every((x) => x.role === 'admin'));
  assert.equal((await A('GET', '/users?pageSize=1&page=2')).body.users.length, 1);
  const d = (await A('GET', `/users/${u.id}`)).body;
  assert.equal(d.user.email, 'findme@example.test');
  assert.equal(d.payments.length, 1); assert.equal(d.subscriptions.length, 1);
  assert.equal(d.sessionsSummary.count, 1);
  assert.equal((await A('GET', '/users/not-a-uuid')).status, 400);
  assert.equal((await A('GET', `/users/${crypto.randomUUID()}`)).status, 404);
});

test('premium management: activate, extend, set expiry, revoke', async () => {
  const u = await ctx.newUser();
  let r = await A('POST', `/users/${u.id}/premium`, { action: 'activate', days: 10 });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.user.isPremium, true);
  const t1 = new Date(r.body.user.premiumUntil).getTime();
  assert.ok(Math.abs(t1 - (Date.now() + 10 * DAY)) < 15000);
  r = await A('POST', `/users/${u.id}/premium`, { action: 'extend', days: 5 });
  assert.equal(new Date(r.body.user.premiumUntil).getTime(), t1 + 5 * DAY);
  const target = new Date(Date.now() + 3 * DAY).toISOString();
  r = await A('POST', `/users/${u.id}/premium`, { action: 'set_expiry', expiresAt: target });
  assert.equal(new Date(r.body.user.premiumUntil).toISOString(), target);
  assert.equal((await me(u)).isPremium, true);
  r = await A('POST', `/users/${u.id}/premium`, { action: 'revoke' });
  assert.equal(r.body.user.isPremium, false);
  assert.equal((await me(u)).isPremium, false);
  assert.equal((await A('POST', `/users/${u.id}/premium`, { action: 'activate', days: 0 })).status, 400);
  assert.equal((await A('POST', `/users/${u.id}/premium`, { action: 'bogus' })).status, 400);
  const detail = (await A('GET', `/users/${u.id}`)).body;
  assert.ok(detail.subscriptions.some((s) => s.revokedAt));
  const actions = (await A('GET', '/audit?pageSize=100')).body.logs.map((l) => l.action);
  for (const a of ['user.premium.activate', 'user.premium.extend', 'user.premium.set_expiry', 'user.premium.revoke']) assert.ok(actions.includes(a), a);
});

test('payments list, totals, filters and admin refund', async () => {
  const u = await ctx.newUser('payer@example.test');
  const { order } = await ctx.buyPlan(u, 'd15');
  const o = (await ctx.api('POST', '/v1/contributions/order', { token: u.token, body: { amountInr: 20 } })).body;
  await ctx.api('POST', '/v1/contributions/verify', { token: u.token, body: { razorpay_order_id: o.orderId, razorpay_payment_id: 'pay_adm00001',
    razorpay_signature: (await import('./helpers/fakes.js')).signCheckout('test_key_secret_123', o.orderId, 'pay_adm00001') } });
  const list = (await A('GET', '/payments?search=payer@example.test')).body;
  assert.equal(list.total, 2);
  assert.equal(list.totals.subscriptionPaise, 8000); assert.equal(list.totals.contributionPaise, 2000);
  assert.equal((await A('GET', '/payments?type=contribution&search=payer@example.test')).body.total, 1);
  assert.equal((await A('GET', '/payments?status=failed&search=payer@example.test')).body.total, 0);
  const pay = list.payments.find((p) => p.razorpayOrderId === order.orderId);
  assert.equal((await me(u)).isPremium, true);
  const rf = await A('POST', `/payments/${pay.id}/refund`, {});
  assert.equal(rf.status, 200, JSON.stringify(rf.body));
  assert.equal(ctx.razorpay.payments.refunds.at(-1).amount, 8000);
  assert.equal(rf.body.payment.status, 'refunded');
  assert.equal((await me(u)).isPremium, false);
  assert.equal((await A('POST', `/payments/${pay.id}/refund`, {})).status, 400); // nothing left
  const refunds = (await A('GET', '/refunds')).body.refunds;
  assert.ok(refunds.some((x) => x.paymentId === pay.id && x.amountPaise === 8000));
  assert.equal((await A('POST', `/payments/${crypto.randomUUID()}/refund`, {})).status, 404);
});

test('content management: tracks, soundscapes, categories, announcements', async () => {
  let r = await A('POST', '/categories', { title: 'Test Cat', kind: 'track' });
  assert.equal(r.status, 201); assert.equal(r.body.category.id, 'test-cat');
  assert.equal((await A('POST', '/categories', { title: 'Test Cat' })).status, 409);

  r = await A('POST', '/tracks', { title: 'My New Track', category: 'test-cat', description: 'Hello', band: 'alpha', durationSec: 600, premium: false, art: ['#112233', '#445566'], recipe: { mode: 'binaural', carrier: 200, beat: 10 } });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  assert.equal(r.body.track.id, 'my-new-track');
  assert.equal((await A('POST', '/tracks', { title: 'X', category: 'nope-cat' })).status, 400);
  r = await A('PUT', '/tracks/my-new-track', { description: 'Edited', premium: true, title: 'Renamed' });
  assert.equal(r.body.track.description, 'Edited'); assert.equal(r.body.track.premium, true);
  let cat = (await ctx.api('GET', '/v1/catalog')).body;
  const t = cat.tracks.find((x) => x.id === 'my-new-track');
  assert.equal(t.title, 'Renamed'); assert.equal(t.locked, true); assert.equal(t.recipe.carrier, 200);
  assert.equal((await A('DELETE', '/categories/test-cat')).status, 409); // in use
  assert.equal((await A('DELETE', '/tracks/my-new-track')).status, 204);
  assert.equal((await A('DELETE', '/tracks/my-new-track')).status, 404);
  assert.equal((await A('DELETE', '/categories/test-cat')).status, 204);

  r = await A('POST', '/soundscapes', { title: 'Cave Drip', group: 'water', premium: true, recipe: { kind: 'stream' } });
  assert.equal(r.status, 201);
  assert.equal((await A('PUT', '/soundscapes/cave-drip', { title: 'Cave Drops' })).body.soundscape.title, 'Cave Drops');
  assert.equal((await A('DELETE', '/soundscapes/cave-drip')).status, 204);

  r = await A('POST', '/announcements', { title: 'Hello', body: 'World' });
  assert.equal(r.status, 201);
  const annId = r.body.announcement.id;
  let cfg = (await ctx.api('GET', '/v1/config')).body;
  assert.ok(cfg.announcements.some((a) => a.id === annId));
  await A('PUT', `/announcements/${annId}`, { active: false });
  cfg = (await ctx.api('GET', '/v1/config')).body;
  assert.equal(cfg.announcements.some((a) => a.id === annId), false);
  assert.equal((await A('DELETE', `/announcements/${annId}`)).status, 204);
  assert.equal((await A('PUT', '/announcements/not-a-uuid', { title: 'x' })).status, 404);
  assert.equal((await A('GET', '/tracks')).body.tracks.length, 29);
});

test('upload signing only accepts expected content types', async () => {
  const ok = await A('POST', '/uploads/sign', { bucket: 'audio', filename: 'My Song.mp3', contentType: 'audio/mpeg' });
  assert.equal(ok.status, 200);
  assert.match(ok.body.uploadUrl, /^https:\/\//);
  assert.ok(ok.body.publicUrl.includes('/audio/'));
  assert.ok(!ok.body.path.includes(' '));
  assert.equal((await A('POST', '/uploads/sign', { bucket: 'audio', filename: 'x.exe', contentType: 'application/x-msdownload' })).status, 400);
  assert.equal((await A('POST', '/uploads/sign', { bucket: 'artwork', filename: 'x.mp3', contentType: 'audio/mpeg' })).status, 400);
});

test('settings: maintenance mode, min version, features and free limits', async () => {
  const cur = (await A('GET', '/settings')).body;
  assert.equal(cur.maintenance, false);
  const user = await ctx.newUser();
  let r = await A('PUT', '/settings', { maintenance: true, maintenanceMessage: 'Back soon', minAppVersionCode: 7,
    features: { ...cur.features, mixer: false }, freeLimits: { ...cur.freeLimits, maxCustomPresets: 1, freeBands: ['delta'] } });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  try {
    const cfg = (await ctx.api('GET', '/v1/config')).body;
    assert.equal(cfg.maintenance, true); assert.equal(cfg.maintenanceMessage, 'Back soon');
    assert.equal(cfg.minAppVersionCode, 7); assert.equal(cfg.features.mixer, false);
    const blocked = await ctx.api('GET', '/v1/me', { token: user.token });
    assert.equal(blocked.status, 503); assert.equal(blocked.body.error.code, 'maintenance');
    assert.equal((await ctx.api('GET', '/v1/catalog')).status, 503);
    assert.equal((await ctx.api('GET', '/health')).status, 200);
    assert.equal((await ctx.api('GET', '/v1/me', { token: admin.token })).status, 200); // admins keep access
    assert.equal((await A('GET', '/stats')).status, 200);
  } finally {
    r = await A('PUT', '/settings', { maintenance: false, features: cur.features, freeLimits: cur.freeLimits, minAppVersionCode: 1 });
    assert.equal(r.status, 200);
  }
  assert.equal((await ctx.api('GET', '/v1/me', { token: user.token })).status, 200);
  assert.equal((await A('PUT', '/settings', { minAppVersionCode: -1 })).status, 400);
  assert.equal((await A('PUT', '/settings', { hax: true })).status, 400);
  assert.equal((await A('PUT', '/settings', { freeLimits: { freeBands: ['bogus'] } })).status, 400);
  // free-limit changes flow into entitlements
  await A('PUT', '/settings', { freeLimits: { ...cur.freeLimits, freeBands: ['delta', 'theta', 'alpha'] } });
  assert.deepEqual((await me(user)).entitlements.bands, ['delta', 'theta', 'alpha']);
  await A('PUT', '/settings', { freeLimits: cur.freeLimits });
});

test('every admin mutation is audit logged with the actor', async () => {
  const logs = (await A('GET', '/audit?pageSize=100')).body;
  assert.ok(logs.total > 5);
  assert.ok(logs.logs.every((l) => l.actorEmail));
  assert.ok(logs.logs.some((l) => l.action === 'settings.update' && l.actorEmail === 'boss@example.test'));
});
