// TEST / SANDBOX ONLY. Real Postgres (PGlite) with minimal stand-ins for Supabase's auth/storage schemas,
// so the REAL migrations from supabase/migrations apply unmodified.
import { PGlite } from '@electric-sql/pglite';
import { runMigrations } from '../../src/migrate.js';

const SUPABASE_STUBS = `
create role anon nologin;
create role authenticated nologin;
create role service_role nologin bypassrls;
create schema auth;
create table auth.users (id uuid primary key default gen_random_uuid(), email text unique, created_at timestamptz not null default now());
create function auth.uid() returns uuid language sql stable as $$
  select coalesce(nullif(current_setting('request.jwt.claim.sub', true), ''),
                  (nullif(current_setting('request.jwt.claims', true), '')::jsonb ->> 'sub'))::uuid $$;
grant usage on schema auth to anon, authenticated, service_role;
create schema storage;
create table storage.buckets (id text primary key, name text not null, public boolean default false,
  file_size_limit bigint, allowed_mime_types text[]);
`;

export async function createPgliteDb({ migrate = true } = {}) {
  const pg = new PGlite();
  const norm = (r) => ({ rows: r.rows, rowCount: r.affectedRows ?? r.rows.length });
  const db = {
    raw: pg,
    query: async (t, p) => norm(await pg.query(t, p)),
    exec: async (sql) => { await pg.exec(sql); },
    tx: (fn) => pg.transaction((tx) => fn({
      query: async (t, p) => norm(await tx.query(t, p)),
      exec: async (s) => { await tx.exec(s); },
    })),
    close: () => pg.close(),
  };
  await db.exec(SUPABASE_STUBS);
  if (migrate) await runMigrations(db);
  return db;
}
