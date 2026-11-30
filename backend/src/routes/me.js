import { Router } from 'express';
import { z } from 'zod';
import { asyncHandler, forbidden } from '../errors.js';
import { parse } from '../lib/validate.js';
import { buildMe, getUserById } from '../services/users.js';
import { reconcilePending } from '../services/payments.js';

const jsonItem = z.object({ id: z.string().min(1).max(64) }).passthrough()
  .refine((o) => JSON.stringify(o).length <= 64 * 1024, 'item larger than 64 KB');
const dataSchema = z.object({
  presets: z.array(jsonItem).max(200).default([]),
  journeys: z.array(jsonItem).max(200).default([]),
  mixes: z.array(jsonItem).max(200).default([]),
  favourites: z.array(z.object({ kind: z.string().min(1).max(32), itemId: z.string().min(1).max(128) })).max(2000).default([]),
  settings: z.record(z.any()).default({}).refine((o) => JSON.stringify(o).length <= 64 * 1024, 'settings larger than 64 KB'),
});
const sessionsSchema = z.object({
  sessions: z.array(z.object({
    id: z.string().uuid(),
    startedAt: z.string().datetime({ offset: true }),
    durationSec: z.number().int().min(0).max(86400),
    kind: z.enum(['track', 'soundscape', 'frequency', 'mix', 'journey', 'breathing']),
    refId: z.string().max(128).optional().nullable(),
    category: z.string().max(64).optional().nullable(),
    frequencyHz: z.number().min(0).max(100000).optional().nullable(),
    completed: z.boolean().default(false),
  })).min(1).max(200),
});

export function meRoutes(deps) {
  const { db, auth, settingsCache, clock } = deps;
  const r = Router();

  r.get('/me', asyncHandler(async (req, res) => {
    let user = req.user;
    if (!user.isAdmin) {
      const changed = await reconcilePending(deps, user.id);
      if (changed) user = await getUserById(db, user.id, clock());
    }
    res.json(buildMe(user, await settingsCache.get(), clock()));
  }));

  r.patch('/me', asyncHandler(async (req, res) => {
    const { displayName } = parse(z.object({ displayName: z.string().trim().min(1).max(60) }), req.body);
    await db.query('update public.profiles set display_name = $2 where id = $1', [req.user.id, displayName]);
    const user = await getUserById(db, req.user.id, clock());
    res.json(buildMe(user, await settingsCache.get(), clock()));
  }));

  r.delete('/me', asyncHandler(async (req, res) => {
    // payments keep their rows (user_id is set to null = anonymised); everything else cascades
    await db.query('delete from public.profiles where id = $1', [req.user.id]);
    await auth.deleteUser(req.user.id);
    res.status(204).end();
  }));

  r.get('/me/data', asyncHandler(async (req, res) => {
    const id = req.user.id;
    const [presets, journeys, mixes, favs, prof] = await Promise.all([
      db.query('select data from public.user_presets where user_id = $1 order by updated_at', [id]),
      db.query('select data from public.journeys where user_id = $1 order by updated_at', [id]),
      db.query('select data from public.playlists where user_id = $1 order by updated_at', [id]),
      db.query('select kind, item_id from public.favourites where user_id = $1 order by created_at', [id]),
      db.query('select settings, updated_at from public.profiles where id = $1', [id]),
    ]);
    res.json({
      presets: presets.rows.map((x) => x.data),
      journeys: journeys.rows.map((x) => x.data),
      mixes: mixes.rows.map((x) => x.data),
      favourites: favs.rows.map((x) => ({ kind: x.kind, itemId: x.item_id })),
      settings: prof.rows[0]?.settings ?? {},
      updatedAt: prof.rows[0]?.updated_at ?? null,
    });
  }));

  r.put('/me/data', asyncHandler(async (req, res) => {
    const body = parse(dataSchema, req.body);
    const s = await settingsCache.get();
    const f = s.freeLimits;
    if (!req.user.isPremium) {
      if (f.maxCustomPresets != null && body.presets.length > f.maxCustomPresets) {
        throw forbidden(`Free accounts can save up to ${f.maxCustomPresets} custom presets. Upgrade to premium for more.`);
      }
      if (f.customJourneysPremiumOnly && body.journeys.length) throw forbidden('Custom journeys are a premium feature.');
      if (f.mixerPremiumOnly && body.mixes.length) throw forbidden('Saved mixes are a premium feature.');
    }
    const uid = req.user.id;
    await db.tx(async (c) => {
      for (const [table, items] of [['user_presets', body.presets], ['journeys', body.journeys], ['playlists', body.mixes]]) {
        await c.query(`delete from public.${table} where user_id = $1`, [uid]);
        for (const it of items) {
          await c.query(
            `insert into public.${table} (user_id, id, data) values ($1, $2, $3::jsonb)
             on conflict (user_id, id) do update set data = excluded.data, updated_at = now()`,
            [uid, it.id, JSON.stringify(it)]);
        }
      }
      await c.query('delete from public.favourites where user_id = $1', [uid]);
      for (const fav of body.favourites) {
        await c.query('insert into public.favourites (user_id, kind, item_id) values ($1, $2, $3) on conflict do nothing',
          [uid, fav.kind, fav.itemId]);
      }
      await c.query('update public.profiles set settings = $2::jsonb where id = $1', [uid, JSON.stringify(body.settings)]);
    });
    res.json({ ok: true });
  }));

  r.post('/sessions', asyncHandler(async (req, res) => {
    const { sessions } = parse(sessionsSchema, req.body);
    let saved = 0;
    await db.tx(async (c) => {
      for (const s of sessions) {
        const r2 = await c.query(
          `insert into public.listening_sessions (id, user_id, started_at, duration_sec, kind, ref_id, category, frequency_hz, completed)
           values ($1, $2, $3, $4, $5, $6, $7, $8, $9)
           on conflict (id) do update set duration_sec = excluded.duration_sec, completed = excluded.completed
             where public.listening_sessions.user_id = excluded.user_id
           returning id`,
          [s.id, req.user.id, s.startedAt, s.durationSec, s.kind, s.refId ?? null, s.category ?? null, s.frequencyHz ?? null, s.completed]);
        saved += r2.rows.length;
      }
    });
    res.json({ saved });
  }));

  r.get('/sessions', asyncHandler(async (req, res) => {
    const limit = Math.min(1000, Math.max(1, parseInt(req.query.limit, 10) || 200));
    const rows = (await db.query(
      `select id, started_at, duration_sec, kind, ref_id, category, frequency_hz::float8 as frequency_hz, completed
         from public.listening_sessions where user_id = $1 order by started_at desc limit $2`, [req.user.id, limit])).rows;
    res.json({
      sessions: rows.map((x) => ({
        id: x.id, startedAt: x.started_at, durationSec: x.duration_sec, kind: x.kind, refId: x.ref_id,
        category: x.category, frequencyHz: x.frequency_hz, completed: x.completed,
      })),
    });
  }));

  r.delete('/sessions', asyncHandler(async (req, res) => {
    await db.query('delete from public.listening_sessions where user_id = $1', [req.user.id]);
    res.status(204).end();
  }));

  return r;
}
