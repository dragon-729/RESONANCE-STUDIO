import Razorpay from 'razorpay';
import { loadConfig } from './config.js';
import { createLogger } from './log.js';
import { createPgDb } from './db.js';
import { createApp } from './app.js';
import { createSupabaseAuth, createSupabaseStorage } from './auth/supabase.js';
import { runMigrations } from './migrate.js';

const log = createLogger();
let config;
try {
  config = loadConfig(process.env);
} catch (e) {
  log.error('configuration error', { err: e.message });
  process.exit(1);
}

if (config.sentryDsn) {
  try {
    const Sentry = await import('@sentry/node');
    Sentry.init({ dsn: config.sentryDsn, environment: config.appEnv, release: config.version, tracesSampleRate: 0 });
    config.captureException = (err) => Sentry.captureException(err);
    log.info('sentry enabled');
  } catch (e) {
    log.warn('SENTRY_DSN set but @sentry/node is unavailable', { err: e.message });
  }
}
if (config.appEnv === 'production' && config.razorpay.keyId.startsWith('rzp_test_')) {
  log.warn('APP_ENV=production but Razorpay TEST keys are configured: no real money will move');
}
if (config.appEnv === 'production' && !config.corsOrigins.length) {
  log.warn('CORS_ORIGINS is empty: any origin may call the API (bearer-token auth only). Set it to your admin panel URL.');
}

const db = createPgDb(config.databaseUrl);
if (config.autoMigrate) {
  const applied = await runMigrations(db, { log: (m) => log.info('migration', { m }) });
  log.info('migrations done', { applied });
}

const razorpay = new Razorpay({ key_id: config.razorpay.keyId, key_secret: config.razorpay.keySecret });
const auth = createSupabaseAuth({ url: config.supabaseUrl, anonKey: config.supabaseAnonKey, serviceKey: config.supabaseServiceKey });
const storage = createSupabaseStorage({ url: config.supabaseUrl, serviceKey: config.supabaseServiceKey });
const app = createApp({ db, auth, razorpay, storage, config });

const server = app.listen(config.port, '0.0.0.0', () => log.info('listening', { port: config.port, env: config.appEnv, version: config.version }));
server.keepAliveTimeout = 65_000;

let closing = false;
async function shutdown(sig) {
  if (closing) return;
  closing = true;
  log.info('shutting down', { sig });
  const force = setTimeout(() => process.exit(1), 10_000);
  force.unref();
  server.close(async () => {
    try { await db.close(); } catch { /* ignore */ }
    process.exit(0);
  });
}
process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('SIGINT', () => shutdown('SIGINT'));
process.on('unhandledRejection', (e) => { log.error('unhandledRejection', { err: String(e?.message || e) }); config.captureException?.(e); });
