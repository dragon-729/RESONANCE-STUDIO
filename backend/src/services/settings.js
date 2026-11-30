import { z } from 'zod';

export const DEFAULT_SETTINGS = Object.freeze({
  maintenance: false,
  maintenanceMessage: 'Resonance Studio is under maintenance. Please try again shortly.',
  minAppVersionCode: 1,
  features: { mixer: true, journeys: true, insights: true, contributions: true, redeem: true, downloads: true },
  freeLimits: {
    freeBands: ['delta', 'alpha'], maxCustomPresets: 3, freePrecisionHz: 0.5, premiumPrecisionHz: 0.01,
    mixerPremiumOnly: true, customJourneysPremiumOnly: true, advancedInsightsPremiumOnly: true,
  },
});

export const featuresSchema = z.object({
  mixer: z.boolean(), journeys: z.boolean(), insights: z.boolean(),
  contributions: z.boolean(), redeem: z.boolean(), downloads: z.boolean(),
}).strict();

export const freeLimitsSchema = z.object({
  freeBands: z.array(z.enum(['delta', 'theta', 'alpha', 'beta', 'gamma'])).max(5),
  maxCustomPresets: z.number().int().min(0).max(1000),
  freePrecisionHz: z.number().min(0.01).max(10),
  premiumPrecisionHz: z.number().min(0.001).max(10),
  mixerPremiumOnly: z.boolean(),
  customJourneysPremiumOnly: z.boolean(),
  advancedInsightsPremiumOnly: z.boolean(),
}).strict();

export const settingsSchema = z.object({
  maintenance: z.boolean(),
  maintenanceMessage: z.string().max(500),
  minAppVersionCode: z.number().int().min(0).max(100000000),
  features: featuresSchema,
  freeLimits: freeLimitsSchema,
}).partial().strict();

export async function readSettings(db) {
  const rows = (await db.query('select key, value from public.app_settings')).rows;
  const out = structuredClone(DEFAULT_SETTINGS);
  for (const r of rows) {
    if (!(r.key in out)) continue;
    if (r.key === 'features' || r.key === 'freeLimits') out[r.key] = { ...out[r.key], ...r.value };
    else out[r.key] = r.value;
  }
  return out;
}

export async function writeSettings(db, patch) {
  for (const [key, value] of Object.entries(patch)) {
    await db.query(
      `insert into public.app_settings (key, value) values ($1, $2::jsonb)
       on conflict (key) do update set value = excluded.value, updated_at = now()`,
      [key, JSON.stringify(value)],
    );
  }
}

// Short-lived cache so the maintenance check does not add a query to every request.
export function createSettingsCache(db, ttlMs) {
  let cached = null;
  let at = 0;
  return {
    async get() {
      if (ttlMs > 0 && cached && Date.now() - at < ttlMs) return cached;
      cached = await readSettings(db);
      at = Date.now();
      return cached;
    },
    invalidate() { cached = null; },
  };
}

export function entitlementsFor(isPremium, settings) {
  const f = settings.freeLimits;
  if (isPremium) {
    return { bands: 'all', precisionHz: f.premiumPrecisionHz, maxCustomPresets: null, mixer: true, customJourneys: true, advancedInsights: true };
  }
  return {
    bands: f.freeBands, precisionHz: f.freePrecisionHz, maxCustomPresets: f.maxCustomPresets,
    mixer: !f.mixerPremiumOnly, customJourneys: !f.customJourneysPremiumOnly, advancedInsights: !f.advancedInsightsPremiumOnly,
  };
}
