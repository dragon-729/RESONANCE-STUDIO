import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createContext } from './helpers/context.js';
import { canonicalKey } from '../src/lib/crypto.js';

const DAY = 86400000;
let ctx; let admin;
before(async () => { ctx = await createContext(); admin = await ctx.newAdmin(); });
after(async () => { await ctx.close(); });

const gen = async (body) => {
  const r = await ctx.api('POST', '/v1/admin/keys', { token: admin.token, body });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  return r.body.keys;
};
const redeem = (u, key) => ctx.api('POST', '/v1/redeem', { token: u.token, body: { key } });

test('admin generates single and multiple keys; format is secure and only hashes are stored', async () => {
  const [one] = await gen({ durationDays: 7 });
  assert.match(one.key, /^[0-9A-HJKMNP-TV-Z]{4}(-[0-9A-HJKMNP-TV-Z]{4}){3}$/);
  const many = await gen({ durationDays: 30, count: 25, maxRedemptions: 3, label: 'batch', prefix: 'RS' });
  assert.equal(many.length, 25);
  assert.equal(new Set(many.map((k) => k.key)).size, 25);
  assert.ok(many.every((k) => /^RS-/.test(k.key)));
  const rows = (await ctx.db.query('select * from public.redeem_keys')).rows;
  const dump = JSON.stringify(rows);
  for (const k of [one, ...many]) {
    assert.equal(dump.includes(k.key), false);
    assert.equal(dump.includes(canonicalKey(k.key)), false);
  }
  assert.ok(rows.every((r) => /^[0-9a-f]{64}$/.test(r.key_hash)));
  const bad = await ctx.api('POST', '/v1/admin/keys', { token: admin.token, body: { durationDays: 0 } });
  assert.equal(bad.status, 400);
  assert.equal((await ctx.api('POST', '/v1/admin/keys', { token: admin.token, body: { durationDays: 1, count: 501 } })).status, 400);
  assert.equal((await ctx.api('POST', '/v1/admin/keys', { token: admin.token, body: { durationDays: 1, expiresAt: new Date(Date.now() - 1000).toISOString() } })).status, 400);
});

test('every standard duration redeems for exactly that many days', async () => {
  for (const days of [1, 3, 7, 15, 30, 45]) {
    const u = await ctx.newUser();
    const [k] = await gen({ durationDays: days });
    const r = await redeem(u, k.key);
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.equal(r.body.me.isPremium, true);
    const exp = new Date(r.body.subscription.expiresAt).getTime();
    assert.ok(Math.abs(exp - (Date.now() + days * DAY)) < 15000, `days=${days}`);
  }
});

test('keys are forgiving about case and separators', async () => {
  const u = await ctx.newUser();
  const [k] = await gen({ durationDays: 1 });
  const r = await redeem(u, k.key.toLowerCase().replace(/-/g, ' '));
  assert.equal(r.status, 200);
});

test('a single-use key works once, then fails for everyone', async () => {
  const a = await ctx.newUser(); const b = await ctx.newUser();
  const [k] = await gen({ durationDays: 3 });
  assert.equal((await redeem(a, k.key)).status, 200);
  const second = await redeem(b, k.key);
  assert.equal(second.status, 400);
  assert.equal(second.body.error.code, 'invalid_key');
  assert.equal((await ctx.api('GET', '/v1/me', { token: b.token })).body.isPremium, false);
});

test('max redemptions and the same user twice are enforced', async () => {
  const [k] = await gen({ durationDays: 2, maxRedemptions: 2 });
  const [a, b, c] = [await ctx.newUser(), await ctx.newUser(), await ctx.newUser()];
  assert.equal((await redeem(a, k.key)).status, 200);
  assert.equal((await redeem(a, k.key)).body.error.code, 'invalid_key'); // same user again
  assert.equal((await redeem(b, k.key)).status, 200);
  assert.equal((await redeem(c, k.key)).body.error.code, 'invalid_key'); // used up
  const used = (await ctx.db.query('select redeemed_count from public.redeem_keys where id = $1', [k.id])).rows[0].redeemed_count;
  assert.equal(used, 2);
});

test('concurrent redemption of a single-use key succeeds exactly once', async () => {
  const [k] = await gen({ durationDays: 2 });
  const users = [await ctx.newUser(), await ctx.newUser(), await ctx.newUser(), await ctx.newUser()];
  const res = await Promise.all(users.map((u) => redeem(u, k.key)));
  assert.equal(res.filter((r) => r.status === 200).length, 1);
});

test('expired, disabled and deleted keys are rejected', async () => {
  const u = await ctx.newUser();
  const [expiring] = await gen({ durationDays: 5, expiresAt: new Date(Date.now() + 60 * 60000).toISOString() });
  ctx.state.offsetMs = 2 * 3600000;
  try { assert.equal((await redeem(u, expiring.key)).body.error.code, 'invalid_key'); } finally { ctx.state.offsetMs = 0; }
  assert.equal((await redeem(u, expiring.key)).status, 200); // still valid before expiry

  const [dis] = await gen({ durationDays: 5 });
  const p = await ctx.api('PATCH', `/v1/admin/keys/${dis.id}`, { token: admin.token, body: { disabled: true } });
  assert.equal(p.body.key.status, 'disabled');
  const u2 = await ctx.newUser();
  assert.equal((await redeem(u2, dis.key)).body.error.code, 'invalid_key');
  await ctx.api('PATCH', `/v1/admin/keys/${dis.id}`, { token: admin.token, body: { disabled: false } });
  assert.equal((await redeem(u2, dis.key)).status, 200);

  const [del] = await gen({ durationDays: 5 });
  assert.equal((await ctx.api('DELETE', `/v1/admin/keys/${del.id}`, { token: admin.token })).status, 204);
  assert.equal((await redeem(await ctx.newUser(), del.key)).body.error.code, 'invalid_key');
});

test('unknown keys give the same generic error', async () => {
  const u = await ctx.newUser();
  const r = await redeem(u, 'ABCD-EFGH-JKMN-PQRS');
  assert.equal(r.status, 400);
  assert.equal(r.body.error.code, 'invalid_key');
  assert.equal((await redeem(u, 'x')).status, 400);
  assert.equal((await ctx.api('POST', '/v1/redeem', { body: { key: 'ABCD-EFGH-JKMN-PQRS' } })).status, 401);
});

test('redeeming extends an active membership from its expiry', async () => {
  const u = await ctx.newUser();
  const first = (await ctx.buyPlan(u, 'd7')).verify.body.subscription.expiresAt;
  const [k] = await gen({ durationDays: 30 });
  const r = await redeem(u, k.key);
  assert.equal(new Date(r.body.subscription.expiresAt).getTime(), new Date(first).getTime() + 30 * DAY);
});

test('redemptions are recorded and visible to admins with the redeeming user', async () => {
  const u = await ctx.newUser();
  const [k] = await gen({ durationDays: 4, label: 'giveaway' });
  await redeem(u, k.key);
  const h = await ctx.api('GET', `/v1/admin/keys/${k.id}/redemptions`, { token: admin.token });
  assert.equal(h.body.redemptions.length, 1);
  assert.equal(h.body.redemptions[0].userEmail, u.email);
  assert.equal(h.body.redemptions[0].userId, u.id);
  const all = await ctx.api('GET', '/v1/admin/redemptions', { token: admin.token });
  assert.ok(all.body.total >= 1);
  const list = await ctx.api('GET', '/v1/admin/keys', { token: admin.token });
  const row = list.body.keys.find((x) => x.id === k.id);
  assert.equal(row.redeemedCount, 1); assert.equal(row.status, 'used_up'); assert.equal(row.label, 'giveaway');
  assert.equal(row.key, undefined);
  const detail = await ctx.api('GET', `/v1/admin/users/${u.id}`, { token: admin.token });
  assert.equal(detail.body.redemptions.length, 1);
});

test('wrong-key attempts are rate limited per user', async () => {
  const u = await ctx.newUser();
  const codes = [];
  for (let i = 0; i < 10; i++) codes.push((await redeem(u, `ZZZZ-ZZZZ-ZZZZ-ZZ${i}${i}`)).status);
  assert.deepEqual(codes.slice(0, 8), Array(8).fill(400));
  assert.equal(codes[8], 429);
  // a different user is not affected
  const other = await ctx.newUser();
  assert.equal((await redeem(other, 'ZZZZ-ZZZZ-ZZZZ-ZZZZ')).status, 400);
  // and the rate-limited user cannot redeem a valid key either while blocked
  const [k] = await gen({ durationDays: 1 });
  assert.equal((await redeem(u, k.key)).status, 429);
});
