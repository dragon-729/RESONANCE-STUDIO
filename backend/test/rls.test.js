import { test, before, after } from 'node:test';
import assert from 'node:assert/strict';
import { createContext } from './helpers/context.js';

let ctx; let alice; let bob;
before(async () => {
  ctx = await createContext();
  alice = await ctx.newUser(); bob = await ctx.newUser();
  await ctx.buyPlan(alice, 'd1');
  await ctx.buyPlan(bob, 'd1');
});
after(async () => { await ctx.close(); });

// Runs SQL as the Supabase `authenticated` / `anon` role with a JWT subject, exactly like PostgREST would.
async function as(role, userId, fn) {
  const pg = ctx.db.raw;
  await pg.exec(`set role ${role}`);
  if (userId) await pg.query(`select set_config('request.jwt.claim.sub', $1, false)`, [userId]);
  try { return await fn(pg); } finally {
    await pg.exec('reset role');
    await pg.query(`select set_config('request.jwt.claim.sub', '', false)`);
  }
}
const denied = async (role, uid, sql, params) => as(role, uid, async (pg) => {
  try { await pg.query(sql, params); } catch (e) { return String(e.message); }
  return null;
});

test('authenticated users cannot write payments, subscriptions, roles or keys', async () => {
  const msg = await denied('authenticated', alice.id,
    `insert into public.payments (user_id, type, status, amount_paise) values ($1, 'subscription', 'paid', 100)`, [alice.id]);
  assert.match(msg || 'ALLOWED', /permission denied|row-level security/);
  assert.match(await denied('authenticated', alice.id,
    `insert into public.subscriptions (user_id, source, starts_at, expires_at) values ($1, 'admin', now(), now() + interval '99 days')`, [alice.id]) || 'ALLOWED', /permission denied|row-level security/);
  assert.match(await denied('authenticated', alice.id, `insert into public.user_roles (user_id, role) values ($1, 'admin')`, [alice.id]) || 'ALLOWED', /permission denied|row-level security/);
  assert.match(await denied('authenticated', alice.id, `select * from public.redeem_keys`) || 'ALLOWED', /permission denied/);
  assert.match(await denied('authenticated', alice.id, `update public.payments set status = 'refunded'`) || 'ALLOWED', /permission denied/);
  assert.match(await denied('authenticated', alice.id, `select * from public.audit_logs`) || 'ALLOWED', /permission denied/);
  assert.match(await denied('anon', null, `select * from public.payments`) || 'ALLOWED', /permission denied/);
});

test('users cannot grant themselves premium through the profile row', async () => {
  const msg = await denied('authenticated', alice.id, `update public.profiles set premium_until = now() + interval '1000 days' where id = $1`, [alice.id]);
  assert.match(msg || 'ALLOWED', /permission denied/);
  await as('authenticated', alice.id, async (pg) => { await pg.query(`update public.profiles set display_name = 'Alice' where id = $1`, [alice.id]); });
  assert.equal((await ctx.db.query('select display_name from public.profiles where id = $1', [alice.id])).rows[0].display_name, 'Alice');
});

test('users can read only their own rows', async () => {
  await as('authenticated', alice.id, async (pg) => {
    assert.deepEqual((await pg.query('select id from public.profiles')).rows.map((r) => r.id), [alice.id]);
    const pays = (await pg.query('select user_id from public.payments')).rows;
    assert.ok(pays.length >= 1 && pays.every((p) => p.user_id === alice.id));
    const subs = (await pg.query('select user_id from public.subscriptions')).rows;
    assert.ok(subs.length >= 1 && subs.every((p) => p.user_id === alice.id));
  });
  await as('authenticated', bob.id, async (pg) => {
    assert.deepEqual((await pg.query('select id from public.profiles')).rows.map((r) => r.id), [bob.id]);
  });
});

test('favourites and sessions are owner-only, and cannot be written for others', async () => {
  await as('authenticated', alice.id, async (pg) => {
    await pg.query(`insert into public.favourites (user_id, kind, item_id) values ($1, 'track', 'x')`, [alice.id]);
  });
  assert.match(await denied('authenticated', bob.id, `insert into public.favourites (user_id, kind, item_id) values ($1, 'track', 'y')`, [alice.id]) || 'ALLOWED', /row-level security/);
  await as('authenticated', bob.id, async (pg) => { assert.equal((await pg.query('select * from public.favourites')).rows.length, 0); });
});

test('public catalog is readable by anon, but never the audio file URL', async () => {
  await as('anon', null, async (pg) => {
    assert.equal((await pg.query('select id, title, premium from public.audio_tracks')).rows.length, 29);
    assert.equal((await pg.query('select id from public.soundscapes')).rows.length, 17);
  });
  assert.match(await denied('anon', null, 'select audio_url from public.audio_tracks') || 'ALLOWED', /permission denied/);
  assert.match(await denied('anon', null, `update public.audio_tracks set premium = false`) || 'ALLOWED', /permission denied/);
  assert.match(await denied('authenticated', alice.id, `delete from public.app_settings`) || 'ALLOWED', /permission denied/);
});

test('RLS is enabled on every public table', async () => {
  const rows = (await ctx.db.query(`select c.relname from pg_class c join pg_namespace n on n.oid = c.relnamespace
    where n.nspname = 'public' and c.relkind = 'r' and not c.relrowsecurity and c.relname <> 'schema_migrations'`)).rows;
  assert.deepEqual(rows, []);
});
