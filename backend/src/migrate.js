// npm run migrate – applies supabase/migrations/*.sql in order, once each, under an advisory lock.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createPgDb } from './db.js';

const here = path.dirname(fileURLToPath(import.meta.url));
export const DEFAULT_MIGRATIONS_DIR = process.env.MIGRATIONS_DIR || path.resolve(here, '../../supabase/migrations');

export async function runMigrations(db, { dir = DEFAULT_MIGRATIONS_DIR, log = () => {} } = {}) {
  const files = fs.readdirSync(dir).filter((f) => f.endsWith('.sql')).sort();
  const applied = [];
  await db.tx(async (c) => {
    // transaction-scoped advisory lock: concurrent deploys wait here, then see the updated table
    await c.query('select pg_advisory_xact_lock(727272)');
    await c.exec(`create table if not exists public.schema_migrations (
      name text primary key, applied_at timestamptz not null default now())`);
    const done = new Set((await c.query('select name from public.schema_migrations')).rows.map((r) => r.name));
    for (const f of files) {
      if (done.has(f)) continue;
      log(`applying ${f}`);
      await c.exec(fs.readFileSync(path.join(dir, f), 'utf8'));
      await c.query('insert into public.schema_migrations (name) values ($1)', [f]);
      applied.push(f);
    }
  });
  return applied;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const url = process.env.DATABASE_URL;
  if (!url) { console.error('DATABASE_URL is required'); process.exit(1); }
  const db = createPgDb(url, { max: 2 });
  try {
    const applied = await runMigrations(db, { log: (m) => console.log(m) });
    console.log(applied.length ? `applied ${applied.length} migration(s)` : 'database is up to date');
  } catch (e) {
    console.error('migration failed:', e.message);
    process.exitCode = 1;
  } finally {
    await db.close();
  }
}
