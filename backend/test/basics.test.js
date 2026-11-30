import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createContext } from './helpers/context.js';

let ctx;
before(async () => { ctx = await createContext(); });
after(async () => { await ctx.close(); });

test('health reports ok with database status', async () => {
  const r = await ctx.api('GET', '/health');
  assert.equal(r.status, 200);
  assert.equal(r.body.status, 'ok');
  assert.equal(r.body.db, 'ok');
});

test('health reports 503 when the database is down', async () => {
  const bad = await createContext({ db: { ...ctx.db, query: async () => { throw new Error('down'); } } });
  try {
    const r = await bad.api('GET', '/health');
    assert.equal(r.status, 503);
    assert.equal(r.body.db, 'down');
  } finally { await new Promise((res) => bad.server.close(res)); }
});

test('signup / login / refresh proxy behaviours', async () => {
  const s = await ctx.api('POST', '/v1/auth/signup', { body: { email: 'Sign@Example.test', password: 'password123', displayName: 'Sig' } });
  assert.equal(s.status, 201);
  assert.equal(s.body.user.email, 'sign@example.test');
  assert.ok(s.body.session.accessToken && s.body.session.refreshToken && s.body.session.expiresAt);

  const dup = await ctx.api('POST', '/v1/auth/signup', { body: { email: 'sign@example.test', password: 'password123' } });
  assert.equal(dup.status, 409);
  assert.equal(dup.body.error.code, 'conflict');

  const short = await ctx.api('POST', '/v1/auth/signup', { body: { email: 'x@example.test', password: 'short' } });
  assert.equal(short.status, 400);
  assert.equal(short.body.error.code, 'bad_request');

  const bademail = await ctx.api('POST', '/v1/auth/login', { body: { email: 'nope', password: 'password123' } });
  assert.equal(bademail.status, 400);

  const wrong = await ctx.api('POST', '/v1/auth/login', { body: { email: 'sign@example.test', password: 'wrongpass1' } });
  assert.equal(wrong.status, 401);

  const ok = await ctx.api('POST', '/v1/auth/login', { body: { email: 'sign@example.test', password: 'password123' } });
  assert.equal(ok.status, 200);

  const rf = await ctx.api('POST', '/v1/auth/refresh', { body: { refreshToken: ok.body.session.refreshToken } });
  assert.equal(rf.status, 200);
  assert.notEqual(rf.body.session.accessToken, ok.body.session.accessToken);
  const reuse = await ctx.api('POST', '/v1/auth/refresh', { body: { refreshToken: ok.body.session.refreshToken } });
  assert.equal(reuse.status, 401);
});

test('auth endpoints are rate limited', async () => {
  const limited = await createContext({ config: { rateLimit: { auth: { windowMs: 60000, max: 3 }, global: { windowMs: 60000, max: 1000 } } } });
  try {
    const codes = [];
    for (let i = 0; i < 5; i++) codes.push((await limited.api('POST', '/v1/auth/login', { body: { email: 'a@example.test', password: 'x' } })).status);
    assert.deepEqual(codes.slice(0, 3), [401, 401, 401]);
    assert.equal(codes[4], 429);
  } finally { await limited.close(); }
});

test('protected routes require a valid token', async () => {
  assert.equal((await ctx.api('GET', '/v1/me')).status, 401);
  assert.equal((await ctx.api('GET', '/v1/me', { token: 'garbage' })).status, 401);
  assert.equal((await ctx.api('GET', '/v1/me', { headers: { Authorization: 'Basic abc' } })).status, 401);
  const u = await ctx.newUser();
  ctx.auth.expire(u.token);
  assert.equal((await ctx.api('GET', '/v1/me', { token: u.token })).status, 401);
});

test('config exposes the final plan prices in paise', async () => {
  const r = await ctx.api('GET', '/v1/config');
  assert.equal(r.status, 200);
  assert.deepEqual(r.body.plans.map((p) => [p.id, p.days, p.amountPaise]),
    [['d1', 1, 200], ['d3', 3, 1000], ['d7', 7, 4000], ['d15', 15, 8000], ['d30', 30, 9900]]);
  assert.deepEqual(r.body.contribution.suggestedInr, [5, 10, 20, 50, 100, 200]);
  assert.equal(r.body.maintenance, false);
  assert.equal(r.body.minAppVersionCode, 1);
  assert.deepEqual(r.body.freeLimits.freeBands, ['delta', 'alpha']);
});

test('catalog hides audio of locked premium content and flags locked', async () => {
  const admin = await ctx.newAdmin();
  const user = await ctx.newUser();
  // give a premium track and a free track an uploaded audio file
  await ctx.api('PUT', '/v1/admin/tracks/deep-space', { token: admin.token, body: { audioUrl: 'https://cdn.example.test/deep-space.mp3' } });
  await ctx.api('PUT', '/v1/admin/tracks/deep-work', { token: admin.token, body: { audioUrl: 'https://cdn.example.test/deep-work.mp3' } });

  const anon = await ctx.api('GET', '/v1/catalog');
  assert.equal(anon.status, 200);
  assert.equal(anon.body.tracks.length, 29);
  assert.equal(anon.body.soundscapes.length, 17);
  assert.ok(anon.body.categories.length >= 7);
  const locked = anon.body.tracks.find((t) => t.id === 'deep-space');
  assert.equal(locked.locked, true);
  assert.equal(locked.audioUrl, undefined);
  const free = anon.body.tracks.find((t) => t.id === 'deep-work');
  assert.equal(free.locked, false);
  assert.equal(free.audioUrl, 'https://cdn.example.test/deep-work.mp3');

  const asFree = await ctx.api('GET', '/v1/catalog', { token: user.token });
  assert.equal(asFree.body.tracks.find((t) => t.id === 'deep-space').locked, true);

  await ctx.buyPlan(user, 'd1');
  const asPremium = await ctx.api('GET', '/v1/catalog', { token: user.token });
  const t = asPremium.body.tracks.find((x) => x.id === 'deep-space');
  assert.equal(t.locked, false);
  assert.equal(t.audioUrl, 'https://cdn.example.test/deep-space.mp3');

  const asAdmin = await ctx.api('GET', '/v1/catalog', { token: admin.token });
  assert.equal(asAdmin.body.tracks.find((x) => x.id === 'deep-space').locked, false);
});

test('inactive catalog entries are not served', async () => {
  const admin = await ctx.newAdmin();
  await ctx.api('PUT', '/v1/admin/soundscapes/rain', { token: admin.token, body: { active: false } });
  const c = await ctx.api('GET', '/v1/catalog');
  assert.equal(c.body.soundscapes.some((s) => s.id === 'rain'), false);
  await ctx.api('PUT', '/v1/admin/soundscapes/rain', { token: admin.token, body: { active: true } });
});

test('unknown routes return 404 json and bad JSON returns 400', async () => {
  const r = await ctx.api('GET', '/nope');
  assert.equal(r.status, 404);
  assert.equal(r.body.error.code, 'not_found');
  const bad = await ctx.api('POST', '/v1/auth/login', { raw: '{oops', headers: { 'Content-Type': 'application/json' } });
  assert.equal(bad.status, 400);
});
