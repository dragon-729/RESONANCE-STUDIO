import { test } from 'node:test';
import assert from 'node:assert/strict';
import http from 'node:http';
import fs from 'node:fs';
import { createPgliteDb } from './helpers/pglite.js';
import { runMigrations } from '../src/migrate.js';
import { loadConfig, REQUIRED_ENV } from '../src/config.js';
import { buildSeedSql, loadCatalog, SEED_PATH } from '../scripts/gen-seed.mjs';
import { generateKey, hashKey, canonicalKey, verifyPaymentSignature, hmacHex } from '../src/lib/crypto.js';
import { createSupabaseAuth, createSupabaseStorage } from '../src/auth/supabase.js';

test('migrations are idempotent and tracked', async () => {
  const db = await createPgliteDb({ migrate: false });
  const first = await runMigrations(db);
  assert.ok(first.length >= 5);
  assert.deepEqual(await runMigrations(db), []);
  const n = (await db.query('select count(*)::int n from public.schema_migrations')).rows[0].n;
  assert.equal(n, first.length);
  await db.close();
});

test('seed migration is in sync with shared/catalog.json and is re-runnable', async () => {
  assert.equal(fs.readFileSync(SEED_PATH, 'utf8'), buildSeedSql(loadCatalog()), 'run `npm run gen-seed`');
  const db = await createPgliteDb();
  await db.exec(buildSeedSql(loadCatalog()));
  assert.equal((await db.query('select count(*)::int n from public.audio_tracks')).rows[0].n, 29);
  await db.query(`update public.audio_tracks set title = 'Edited' where id = 'deep-work'`);
  await db.exec(buildSeedSql(loadCatalog())); // never overwrites admin edits
  assert.equal((await db.query(`select title from public.audio_tracks where id = 'deep-work'`)).rows[0].title, 'Edited');
  await db.close();
});

test('production config refuses to start with missing secrets', () => {
  assert.throws(() => loadConfig({ NODE_ENV: 'production' }), /Missing required environment variables/);
  const env = Object.fromEntries(REQUIRED_ENV.map((k) => [k, 'x'.repeat(20)]));
  env.SUPABASE_URL = 'https://abc.supabase.co/';
  const cfg = loadConfig({ ...env, NODE_ENV: 'production', ADMIN_EMAILS: 'A@b.com, c@d.com', CORS_ORIGINS: 'https://admin.example.com' });
  assert.equal(cfg.appEnv, 'production');
  assert.deepEqual(cfg.adminEmails, ['a@b.com', 'c@d.com']);
  assert.equal(cfg.supabaseUrl, 'https://abc.supabase.co');
  assert.throws(() => loadConfig({ ...env, KEY_PEPPER: 'short' }), /KEY_PEPPER/);
});

test('crypto helpers', () => {
  const k = generateKey();
  assert.match(k, /^[0-9A-Z]{4}(-[0-9A-Z]{4}){3}$/);
  assert.equal(hashKey(k, 'pepperpepperpepper'), hashKey(k.toLowerCase().replace(/-/g, ''), 'pepperpepperpepper'));
  assert.notEqual(hashKey(k, 'pepperpepperpepper'), hashKey(k, 'otherotherotherxx'));
  assert.equal(canonicalKey('ab-cD o1l'), 'ABCD011');
  const sig = hmacHex('s3cret', 'order_1|pay_1');
  assert.equal(verifyPaymentSignature('order_1', 'pay_1', sig, 's3cret'), true);
  assert.equal(verifyPaymentSignature('order_1', 'pay_2', sig, 's3cret'), false);
  assert.equal(verifyPaymentSignature('order_1', 'pay_1', sig.slice(1), 's3cret'), false);
  assert.equal(verifyPaymentSignature('order_1', 'pay_1', '', 's3cret'), false);
  assert.equal(new Set(Array.from({ length: 2000 }, () => generateKey())).size, 2000);
});

// The production Supabase adapters, exercised against a local server that speaks the GoTrue/Storage REST dialect.
test('supabase auth + storage adapters speak the right REST calls', async () => {
  const seen = [];
  const srv = http.createServer((req, res) => {
    let body = '';
    req.on('data', (c) => { body += c; });
    req.on('end', () => {
      seen.push({ m: req.method, u: req.url, h: req.headers, b: body });
      const send = (code, obj) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(obj)); };
      if (req.url === '/auth/v1/admin/users' && req.method === 'POST') {
        return JSON.parse(body).email === 'dup@x.test' ? send(422, { msg: 'A user with this email address has already been registered' }) : send(200, { id: 'u1' });
      }
      if (req.url.startsWith('/auth/v1/token?grant_type=password')) {
        const b = JSON.parse(body);
        return b.password === 'right-pass' ? send(200, { access_token: 'AT', refresh_token: 'RT', expires_at: 1900000000, user: { id: 'u1', email: b.email, user_metadata: { display_name: 'D' } } }) : send(400, { error: 'invalid_grant' });
      }
      if (req.url.startsWith('/auth/v1/token?grant_type=refresh_token')) return JSON.parse(body).refresh_token === 'RT' ? send(200, { access_token: 'AT2', refresh_token: 'RT2', expires_in: 3600 }) : send(400, {});
      if (req.url === '/auth/v1/user') return req.headers.authorization === 'Bearer AT' ? send(200, { id: 'u1', email: 'a@x.test' }) : send(401, {});
      if (req.url.startsWith('/auth/v1/admin/users/') && req.method === 'DELETE') return send(200, {});
      if (req.url.startsWith('/storage/v1/object/upload/sign/audio/')) return send(200, { url: '/object/upload/sign/audio/a/b.mp3?token=T' });
      return send(404, {});
    });
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const url = `http://127.0.0.1:${srv.address().port}`;
  try {
    const auth = createSupabaseAuth({ url, anonKey: 'ANON', serviceKey: 'SERVICE' });
    const out = await auth.signUp({ email: 'a@x.test', password: 'right-pass', displayName: 'D' });
    assert.equal(out.session.accessToken, 'AT'); assert.equal(out.user.displayName, 'D');
    const create = seen.find((s) => s.u === '/auth/v1/admin/users');
    assert.equal(create.h.authorization, 'Bearer SERVICE');
    assert.equal(JSON.parse(create.b).email_confirm, true);
    const login = seen.find((s) => s.u.includes('grant_type=password'));
    assert.equal(login.h.apikey, 'ANON'); assert.equal(login.h.authorization, undefined);
    await assert.rejects(auth.signUp({ email: 'dup@x.test', password: 'right-pass' }), (e) => e.status === 409);
    await assert.rejects(auth.signIn({ email: 'a@x.test', password: 'bad' }), (e) => e.status === 401);
    assert.equal((await auth.refresh('RT')).session.accessToken, 'AT2');
    await assert.rejects(auth.refresh('nope'), (e) => e.status === 401);
    assert.equal((await auth.getUser('AT')).id, 'u1');
    assert.equal(await auth.getUser('BAD'), null);
    await auth.deleteUser('u1');
    const st = createSupabaseStorage({ url, serviceKey: 'SERVICE' });
    const up = await st.createSignedUploadUrl('audio', 'a/b.mp3');
    assert.equal(up.uploadUrl, `${url}/storage/v1/object/upload/sign/audio/a/b.mp3?token=T`);
    assert.equal(up.publicUrl, `${url}/storage/v1/object/public/audio/a/b.mp3`);
  } finally { srv.close(); }
});
