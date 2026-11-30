import express from 'express';
import helmet from 'helmet';
import cors from 'cors';
import { randomUUID } from 'node:crypto';
import { HttpError, notFound } from './errors.js';
import { withDefaults } from './config.js';
import { createLogger, silentLogger } from './log.js';
import { createSettingsCache } from './services/settings.js';
import { authMiddleware, requireAuth, requireAdmin, maintenanceGuard, makeLimiter } from './middleware.js';
import { publicRoutes } from './routes/public.js';
import { authRoutes } from './routes/auth.js';
import { meRoutes } from './routes/me.js';
import { paymentRoutes } from './routes/payments.js';
import { webhookRoutes } from './routes/webhook.js';
import { redeemRoutes } from './routes/redeem.js';
import { adminRoutes } from './routes/admin.js';

const originMatcher = (patterns) => {
  if (!patterns.length) return true; // bearer-token API (no cookies): any origin may call it
  const res = patterns.map((p) => new RegExp('^' + p.replace(/[.+?^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '[^.]+') + '$'));
  return (origin, cb) => cb(null, !origin || res.some((re) => re.test(origin)));
};

/**
 * Builds the Express app. Everything external is injected:
 *  db        { query, exec, tx, close }                      – Postgres
 *  auth      { signUp, signIn, refresh, getUser, deleteUser } – Supabase Auth
 *  razorpay  { orders.create/fetchPayments, payments.refund } – Razorpay SDK instance
 *  storage   { createSignedUploadUrl }                        – Supabase Storage
 */
export function createApp({ db, auth, razorpay, storage, config: rawConfig, clock = () => new Date() }) {
  const config = withDefaults(rawConfig);
  const log = config.logger || (config.env === 'test' ? silentLogger : createLogger());
  const settingsCache = createSettingsCache(db, config.settingsTtlMs);
  const deps = { db, auth, razorpay, storage, config, clock, log, settingsCache };

  const app = express();
  app.disable('x-powered-by');
  app.set('trust proxy', 1);
  app.use(helmet());
  app.use(cors({ origin: originMatcher(config.corsOrigins), methods: ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'], maxAge: 600 }));

  app.use((req, res, next) => {
    const started = process.hrtime.bigint();
    req.id = req.get('x-request-id')?.slice(0, 64) || randomUUID();
    res.setHeader('X-Request-Id', req.id);
    res.on('finish', () => {
      if (req.path === '/health') return;
      log.info('request', {
        id: req.id, method: req.method, path: req.path, status: res.statusCode,
        ms: Math.round(Number(process.hrtime.bigint() - started) / 1e6), user: req.user?.id,
      });
    });
    next();
  });

  app.get('/health', async (req, res) => {
    const base = { env: config.appEnv, version: config.version, time: new Date().toISOString() };
    try {
      await db.query('select 1');
      res.json({ status: 'ok', ...base, db: 'ok' });
    } catch {
      res.status(503).json({ status: 'degraded', ...base, db: 'down' });
    }
  });

  const v1 = express.Router();
  // webhook needs the raw body, so it is mounted before the JSON parsers
  v1.use(webhookRoutes(deps));
  const small = express.json({ limit: '200kb' });
  const big = express.json({ limit: '6mb' });
  v1.use((req, res, next) => (req.path === '/me/data' && req.method === 'PUT' ? big : small)(req, res, next));
  v1.use(makeLimiter(config.rateLimit.global));
  v1.use(authMiddleware(deps));
  v1.use(maintenanceGuard(settingsCache));

  v1.use('/auth', authRoutes({ auth, limiter: makeLimiter(config.rateLimit.auth) }));
  v1.use(publicRoutes(deps));
  const redeemLimiter = makeLimiter(config.rateLimit.redeem, {
    skipSuccessfulRequests: true, keyGenerator: (req) => `${req.user?.id || 'anon'}|${req.ip}`,
  });
  v1.use(requireAuth, meRoutes(deps), paymentRoutes(deps), redeemRoutes({ ...deps, limiter: redeemLimiter }));
  v1.use('/admin', requireAdmin, adminRoutes(deps));
  v1.use((req, res, next) => next(notFound('Unknown endpoint')));
  app.use('/v1', v1);
  app.use((req, res, next) => next(notFound('Unknown endpoint')));

  // eslint-disable-next-line no-unused-vars
  app.use((err, req, res, next) => {
    let status = 500; let code = 'server_error'; let message = 'Something went wrong';
    if (err instanceof HttpError) { status = err.status; code = err.code; message = err.message; }
    else if (err?.type === 'entity.parse.failed') { status = 400; code = 'bad_request'; message = 'Malformed JSON body'; }
    else if (err?.type === 'entity.too.large') { status = 413; code = 'bad_request'; message = 'Request body too large'; }
    else if (err?.code === '23505') { status = 409; code = 'conflict'; message = 'Already exists'; }
    else if (err?.code === '23503') { status = 400; code = 'bad_request'; message = 'Referenced item does not exist'; }
    if (status >= 500) {
      log.error('unhandled error', { id: req.id, path: req.path, err: err?.message, stack: String(err?.stack || '').split('\n').slice(0, 4).join(' | ') });
      config.captureException?.(err);
    }
    if (res.headersSent) return;
    res.status(status).json({ error: { code, message } });
  });

  app.locals.settingsCache = settingsCache;
  return app;
}
