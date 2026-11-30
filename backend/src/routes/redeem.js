import { Router } from 'express';
import { z } from 'zod';
import { asyncHandler, invalidKey, badRequest } from '../errors.js';
import { parse } from '../lib/validate.js';
import { hashKey, canonicalKey } from '../lib/crypto.js';
import { buildMe, getUserById, grantPremium } from '../services/users.js';

export function redeemRoutes({ db, config, clock, settingsCache, limiter }) {
  const r = Router();
  r.post('/redeem', limiter, asyncHandler(async (req, res) => {
    const s = await settingsCache.get();
    if (!s.features.redeem) throw badRequest('Redeeming keys is currently disabled');
    const { key } = parse(z.object({ key: z.string().min(8).max(64) }), req.body);
    if (canonicalKey(key).length < 8) throw invalidKey();
    const hash = hashKey(key, config.keyPepper);
    const now = clock();

    const sub = await db.tx(async (c) => {
      const k = (await c.query('select * from public.redeem_keys where key_hash = $1 for update', [hash])).rows[0];
      if (!k || k.disabled) throw invalidKey();
      if (k.expires_at && new Date(k.expires_at).getTime() <= now.getTime()) throw invalidKey();
      if (k.redeemed_count >= k.max_redemptions) throw invalidKey();
      const dup = await c.query('select 1 from public.redeem_history where key_id = $1 and user_id = $2', [k.id, req.user.id]);
      if (dup.rows.length) throw invalidKey();
      const grant = await grantPremium(c, req.user.id, { days: k.duration_days, source: 'redeem', keyId: k.id, note: k.label, now });
      await c.query('update public.redeem_keys set redeemed_count = redeemed_count + 1 where id = $1', [k.id]);
      await c.query(
        `insert into public.redeem_history (key_id, key_hint, key_label, user_id, user_email, days) values ($1, $2, $3, $4, $5, $6)`,
        [k.id, k.key_hint, k.label, req.user.id, req.user.email, k.duration_days]);
      return grant;
    });
    const user = await getUserById(db, req.user.id, clock());
    res.json({ me: buildMe(user, s, clock()), subscription: sub });
  }));
  return r;
}
