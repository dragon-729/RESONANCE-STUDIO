import { Router } from 'express';
import { asyncHandler } from '../errors.js';
import { PLANS, CONTRIBUTION } from '../lib/plans.js';

export function publicRoutes({ db, settingsCache }) {
  const r = Router();

  r.get('/config', asyncHandler(async (req, res) => {
    const s = await settingsCache.get();
    const ann = (await db.query(
      `select id, title, body, created_at from public.announcements where active order by created_at desc limit 10`)).rows;
    res.json({
      maintenance: s.maintenance,
      maintenanceMessage: s.maintenance ? s.maintenanceMessage : '',
      minAppVersionCode: s.minAppVersionCode,
      features: s.features,
      freeLimits: s.freeLimits,
      plans: PLANS,
      contribution: CONTRIBUTION,
      announcements: ann.map((a) => ({ id: a.id, title: a.title, body: a.body, createdAt: a.created_at })),
    });
  }));

  r.get('/catalog', asyncHandler(async (req, res) => {
    const premium = !!req.user?.isPremium;
    const [cats, tracks, scapes] = await Promise.all([
      db.query('select id, title, sort, kind from public.categories where active order by sort, id'),
      db.query(`select *, extract(epoch from updated_at)::float8 as ts from public.audio_tracks where active order by category, sort, id`),
      db.query(`select *, extract(epoch from updated_at)::float8 as ts from public.soundscapes where active order by grp, sort, id`),
    ]);
    let latest = 0;
    const shape = (row, groupKey, extra) => {
      latest = Math.max(latest, row.ts);
      const locked = row.premium && !premium;
      const o = {
        id: row.id, title: row.title, [groupKey]: row[groupKey === 'group' ? 'grp' : groupKey], description: row.description,
        premium: row.premium, art: row.art, recipe: row.recipe, locked, ...extra(row),
      };
      if (row.artwork_url) o.artworkUrl = row.artwork_url;
      if (!locked && row.audio_url) o.audioUrl = row.audio_url;
      return o;
    };
    res.json({
      categories: cats.rows.map((c) => ({ id: c.id, title: c.title, sort: c.sort, kind: c.kind })),
      tracks: tracks.rows.map((t) => shape(t, 'category', (x) => ({ band: x.band, durationSec: x.duration_sec }))),
      soundscapes: scapes.rows.map((s) => shape(s, 'group', () => ({}))),
      updatedAt: new Date(latest * 1000).toISOString(),
    });
  }));
  return r;
}
