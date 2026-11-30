import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { createContext } from './helpers/context.js';

let ctx;
before(async () => { ctx = await createContext(); });
after(async () => { await ctx.close(); });

const sess = (over = {}) => ({ id: randomUUID(), startedAt: new Date().toISOString(), durationSec: 300, kind: 'track', refId: 'deep-work', category: 'focus', completed: true, ...over });

test('/me for a new free user', async () => {
  const u = await ctx.newUser();
  const m = (await ctx.api('GET', '/v1/me', { token: u.token })).body;
  assert.equal(m.email, u.email); assert.equal(m.role, 'user');
  assert.equal(m.isPremium, false); assert.equal(m.premiumExpiresAt, null);
  assert.equal(m.entitlements.precisionHz, 0.5); assert.equal(m.entitlements.maxCustomPresets, 3);
  assert.equal(m.entitlements.mixer, false);
  assert.ok(m.serverTime);
  const p = await ctx.api('PATCH', '/v1/me', { token: u.token, body: { displayName: 'New Name' } });
  assert.equal(p.body.displayName, 'New Name');
  assert.equal((await ctx.api('PATCH', '/v1/me', { token: u.token, body: { displayName: '' } })).status, 400);
});

test('listening sessions: upload, idempotent upsert, list, delete', async () => {
  const u = await ctx.newUser(); const other = await ctx.newUser();
  const a = sess(); const b = sess({ kind: 'frequency', frequencyHz: 10.5, refId: null, category: null });
  let r = await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [a, b] } });
  assert.equal(r.body.saved, 2);
  r = await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [{ ...a, durationSec: 400 }] } });
  assert.equal(r.body.saved, 1);
  const list = (await ctx.api('GET', '/v1/sessions', { token: u.token })).body.sessions;
  assert.equal(list.length, 2);
  assert.equal(list.find((x) => x.id === a.id).durationSec, 400);
  assert.equal(list.find((x) => x.id === b.id).frequencyHz, 10.5);
  // another user cannot overwrite my session by reusing its id
  r = await ctx.api('POST', '/v1/sessions', { token: other.token, body: { sessions: [{ ...a, durationSec: 1 }] } });
  assert.equal(r.body.saved, 0);
  assert.equal((await ctx.api('GET', '/v1/sessions', { token: u.token })).body.sessions.find((x) => x.id === a.id).durationSec, 400);
  assert.equal((await ctx.api('GET', '/v1/sessions', { token: other.token })).body.sessions.length, 0);
  // validation
  assert.equal((await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [] } })).status, 400);
  assert.equal((await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [sess({ kind: 'bogus' })] } })).status, 400);
  assert.equal((await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [sess({ id: 'x' })] } })).status, 400);
  assert.equal((await ctx.api('DELETE', '/v1/sessions', { token: u.token })).status, 204);
  assert.equal((await ctx.api('GET', '/v1/sessions', { token: u.token })).body.sessions.length, 0);
});

test('data backup and restore, with free-account limits enforced server-side', async () => {
  const free = await ctx.newUser();
  const presets = [1, 2, 3].map((i) => ({ id: `p${i}`, name: `Preset ${i}`, hz: 8 + i }));
  const ok = await ctx.api('PUT', '/v1/me/data', { token: free.token, body: { presets, favourites: [{ kind: 'track', itemId: 'deep-work' }], settings: { theme: 'dark' } } });
  assert.equal(ok.status, 200, JSON.stringify(ok.body));
  const got = (await ctx.api('GET', '/v1/me/data', { token: free.token })).body;
  assert.equal(got.presets.length, 3); assert.equal(got.presets[0].name, 'Preset 1');
  assert.deepEqual(got.favourites, [{ kind: 'track', itemId: 'deep-work' }]);
  assert.deepEqual(got.settings, { theme: 'dark' });
  const tooMany = await ctx.api('PUT', '/v1/me/data', { token: free.token, body: { presets: [...presets, { id: 'p4', name: 'x' }] } });
  assert.equal(tooMany.status, 403);
  assert.equal((await ctx.api('PUT', '/v1/me/data', { token: free.token, body: { journeys: [{ id: 'j1', name: 'J' }] } })).status, 403);
  assert.equal((await ctx.api('PUT', '/v1/me/data', { token: free.token, body: { mixes: [{ id: 'm1', name: 'M' }] } })).status, 403);
  assert.equal((await ctx.api('GET', '/v1/me/data', { token: free.token })).body.presets.length, 3); // unchanged after rejection

  await ctx.buyPlan(free, 'd7');
  const full = await ctx.api('PUT', '/v1/me/data', { token: free.token, body: {
    presets: [...presets, { id: 'p4', name: 'x' }], journeys: [{ id: 'j1', name: 'J', stages: [] }], mixes: [{ id: 'm1', name: 'M', layers: [] }],
    favourites: [{ kind: 'soundscape', itemId: 'rain' }, { kind: 'track', itemId: 'deep-work' }] } });
  assert.equal(full.status, 200);
  const back = (await ctx.api('GET', '/v1/me/data', { token: free.token })).body;
  assert.equal(back.presets.length, 4); assert.equal(back.journeys.length, 1); assert.equal(back.mixes.length, 1); assert.equal(back.favourites.length, 2);
  // replace semantics
  await ctx.api('PUT', '/v1/me/data', { token: free.token, body: { presets: [] } });
  assert.equal((await ctx.api('GET', '/v1/me/data', { token: free.token })).body.presets.length, 0);
  // validation
  assert.equal((await ctx.api('PUT', '/v1/me/data', { token: free.token, body: { presets: [{ name: 'no id' }] } })).status, 400);
});

test('account deletion removes personal data but keeps anonymised payment records', async () => {
  const u = await ctx.newUser();
  await ctx.buyPlan(u, 'd1');
  await ctx.api('POST', '/v1/sessions', { token: u.token, body: { sessions: [sess()] } });
  const del = await ctx.api('DELETE', '/v1/me', { token: u.token });
  assert.equal(del.status, 204);
  const left = async (t) => (await ctx.db.query(`select count(*)::int n from public.${t} where user_id = $1`, [u.id])).rows[0].n;
  assert.equal(await left('listening_sessions'), 0);
  assert.equal(await left('subscriptions'), 0);
  assert.equal((await ctx.db.query('select count(*)::int n from public.profiles where id = $1', [u.id])).rows[0].n, 0);
  const pay = (await ctx.db.query('select user_id, status from public.payments where razorpay_payment_id is not null and user_id is null')).rows;
  assert.ok(pay.length >= 1);
  assert.equal((await ctx.api('GET', '/v1/me', { token: u.token })).status, 401);
});
