import pg from 'pg';

// pg returns int8/numeric as strings; our SQL casts where numbers are needed.
export function createPgDb(connectionString, { max = 10 } = {}) {
  const url = new URL(connectionString);
  const sslmode = url.searchParams.get('sslmode');
  url.searchParams.delete('sslmode');
  const local = ['localhost', '127.0.0.1', '::1'].includes(url.hostname);
  // Supabase poolers present a certificate chain that is not in Node's default CA store.
  const ssl = local || sslmode === 'disable' ? false : { rejectUnauthorized: false };
  const pool = new pg.Pool({
    connectionString: url.toString(), max, ssl,
    idleTimeoutMillis: 30_000, connectionTimeoutMillis: 10_000,
  });
  pool.on('error', (e) => process.stderr.write(JSON.stringify({ level: 'error', msg: 'pg pool error', err: e.message }) + '\n'));
  const wrap = (c) => ({
    query: (text, params) => c.query(text, params),
    exec: async (sql) => { await c.query(sql); },
  });
  return {
    query: (text, params) => pool.query(text, params),
    exec: async (sql) => { await pool.query(sql); },
    async tx(fn) {
      const c = await pool.connect();
      try {
        await c.query('begin');
        const out = await fn(wrap(c));
        await c.query('commit');
        return out;
      } catch (e) {
        try { await c.query('rollback'); } catch { /* ignore */ }
        throw e;
      } finally {
        c.release();
      }
    },
    close: () => pool.end(),
  };
}
