const csv = (v) => String(v || '').split(',').map((s) => s.trim()).filter(Boolean);

export const REQUIRED_ENV = [
  'DATABASE_URL', 'SUPABASE_URL', 'SUPABASE_ANON_KEY', 'SUPABASE_SERVICE_ROLE_KEY',
  'RAZORPAY_KEY_ID', 'RAZORPAY_KEY_SECRET', 'RAZORPAY_WEBHOOK_SECRET', 'KEY_PEPPER',
];

export function loadConfig(env = process.env) {
  const appEnv = env.APP_ENV || (env.NODE_ENV === 'production' ? 'production' : 'development');
  const missing = REQUIRED_ENV.filter((k) => !env[k]);
  if (missing.length) {
    throw new Error(`Missing required environment variables: ${missing.join(', ')}`);
  }
  if (String(env.KEY_PEPPER).length < 16) throw new Error('KEY_PEPPER must be at least 16 characters');
  return {
    env: env.NODE_ENV || 'development',
    appEnv,
    port: Number(env.PORT || 8080),
    version: env.APP_VERSION || '1.0.0',
    databaseUrl: env.DATABASE_URL,
    supabaseUrl: String(env.SUPABASE_URL).replace(/\/+$/, ''),
    supabaseAnonKey: env.SUPABASE_ANON_KEY,
    supabaseServiceKey: env.SUPABASE_SERVICE_ROLE_KEY,
    razorpay: {
      keyId: env.RAZORPAY_KEY_ID,
      keySecret: env.RAZORPAY_KEY_SECRET,
      webhookSecret: env.RAZORPAY_WEBHOOK_SECRET,
    },
    keyPepper: env.KEY_PEPPER,
    adminEmails: csv(env.ADMIN_EMAILS).map((e) => e.toLowerCase()),
    corsOrigins: csv(env.CORS_ORIGINS),
    revokeOnRefund: String(env.REVOKE_ON_REFUND ?? 'true') !== 'false',
    sentryDsn: env.SENTRY_DSN || '',
    autoMigrate: String(env.AUTO_MIGRATE || 'false') === 'true',
    buckets: { audio: env.STORAGE_BUCKET_AUDIO || 'audio', artwork: env.STORAGE_BUCKET_ARTWORK || 'artwork' },
  };
}

// Defaults for values that tests may override.
export function withDefaults(config = {}) {
  return {
    env: 'development',
    appEnv: 'development',
    version: '1.0.0',
    adminEmails: [],
    corsOrigins: [],
    revokeOnRefund: true,
    settingsTtlMs: 5000,
    buckets: { audio: 'audio', artwork: 'artwork' },
    logger: null,
    captureException: null,
    ...config,
    razorpay: { keyId: '', keySecret: '', webhookSecret: '', ...(config.razorpay || {}) },
    rateLimit: {
      global: { windowMs: 60_000, max: 300 },
      auth: { windowMs: 60_000, max: 10 },
      redeem: { windowMs: 10 * 60_000, max: 8 },
      ...(config.rateLimit || {}),
    },
  };
}
