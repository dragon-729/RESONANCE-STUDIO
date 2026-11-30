import rateLimit from 'express-rate-limit';
import { asyncHandler, forbidden, unauthorized, HttpError } from './errors.js';
import { resolveUser } from './services/users.js';

export function authMiddleware({ db, auth, config, clock }) {
  return asyncHandler(async (req, res, next) => {
    const h = req.headers.authorization;
    if (!h) return next();
    const m = /^Bearer\s+(\S+)$/i.exec(h);
    if (!m) throw unauthorized('Malformed Authorization header');
    const authUser = await auth.getUser(m[1]);
    if (!authUser) throw unauthorized('Invalid or expired token');
    req.user = await resolveUser(db, authUser, { adminEmails: config.adminEmails, now: clock() });
    next();
  });
}

export const requireAuth = (req, res, next) => (req.user ? next() : next(unauthorized()));
export const requireAdmin = (req, res, next) => {
  if (!req.user) return next(unauthorized());
  if (!req.user.isAdmin) return next(forbidden('Administrator access required'));
  next();
};

const MAINTENANCE_EXEMPT = [
  /^\/config$/, /^\/auth\//, /^\/webhooks\//, /^\/payments\/(verify|failed)$/, /^\/contributions\/(verify|failed)$/,
];

export function maintenanceGuard(settingsCache) {
  return asyncHandler(async (req, res, next) => {
    if (MAINTENANCE_EXEMPT.some((re) => re.test(req.path))) return next();
    const s = await settingsCache.get();
    if (s.maintenance && !(req.user && req.user.isAdmin)) {
      throw new HttpError(503, 'maintenance', s.maintenanceMessage || 'Under maintenance');
    }
    next();
  });
}

export function makeLimiter({ windowMs, max }, { keyGenerator, skipSuccessfulRequests = false } = {}) {
  return rateLimit({
    windowMs, max, standardHeaders: true, legacyHeaders: false, skipSuccessfulRequests,
    keyGenerator,
    validate: false,
    handler: (req, res, next) => next(new HttpError(429, 'rate_limited', 'Too many attempts. Please wait and try again.')),
  });
}
