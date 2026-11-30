import { Router } from 'express';
import { z } from 'zod';
import { randomUUID } from 'node:crypto';
import { asyncHandler, badRequest, conflict, notFound, HttpError } from '../errors.js';
import { parse, page, escapeLike } from '../lib/validate.js';
import { generateKey, hashKey } from '../lib/crypto.js';
import { audit } from '../services/audit.js';
import { settingsSchema, readSettings, writeSettings } from '../services/settings.js';
import { grantPremium, setPremiumUntil, getUserById, buildMe } from '../services/users.js';
import { recordRefund } from '../services/payments.js';

const uuid = z.string().uuid();
const slug = z.string().regex(/^[a-z0-9][a-z0-9_-]{1,63}$/, 'id must be a lowercase slug (a-z, 0-9, - or _)');
const hex = z.string().regex(/^#[0-9A-Fa-f]{6}$/);
const url = z.string().url().max(1000).nullable();
const slugify = (t) => String(t).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '').slice(0, 60);

const j = (v) => JSON.stringify(v);

export function adminRoutes({ db, config, razorpay, storage, settingsCache, clock }) {
  const r = Router();
  const A = (req, ...a) => audit(db, req, ...a);

  // ---------------------------------------------------------------- stats / analytics
  r.get('/stats', asyncHandler(async (req, res) => {
    const q = async (sql) => (await db.query(sql)).rows[0];
    const users = await q(`select
        count(*)::int as total,
        count(*) filter (where last_seen_at > now() - interval '30 days')::int as active30d,
        count(*) filter (where premium_until > now() and not exists (select 1 from public.user_roles r where r.user_id = profiles.id))::int as premium,
        count(*) filter (where (premium_until is null or premium_until <= now()) and not exists (select 1 from public.user_roles r where r.user_id = profiles.id))::int as free,
        count(*) filter (where premium_until <= now() and not exists (select 1 from public.user_roles r where r.user_id = profiles.id))::int as expired
      from public.profiles`);
    users.admins = (await q(`select count(*)::int as n from public.user_roles where role = 'admin'`)).n;
    const revenue = await q(`select
        coalesce(sum(amount_paise) filter (where paid_at is not null), 0)::float8 as "totalPaise",
        coalesce(sum(amount_paise) filter (where paid_at is not null and type = 'subscription'), 0)::float8 as "subscriptionPaise",
        coalesce(sum(amount_paise) filter (where paid_at is not null and type = 'contribution'), 0)::float8 as "contributionPaise",
        coalesce(sum(refunded_paise), 0)::float8 as "refundedPaise"
      from public.payments`);
    const payments = await q(`select
        count(*) filter (where status = 'paid')::int as paid,
        count(*) filter (where status in ('failed','cancelled'))::int as failed,
        count(*) filter (where status = 'created')::int as pending,
        count(*) filter (where status in ('refunded','partially_refunded'))::int as refunded
      from public.payments`);
    const keys = await q(`select count(*)::int as total,
        count(*) filter (where not disabled and (expires_at is null or expires_at > now()) and redeemed_count < max_redemptions)::int as active,
        coalesce(sum(redeemed_count), 0)::int as redemptions from public.redeem_keys`);
    const listening = await q(`select coalesce(sum(duration_sec), 0)::float8 as "totalSeconds", count(*)::int as sessions from public.listening_sessions`);
    const series = (await db.query(`
      with d as (select generate_series((current_date - 29)::timestamp, current_date::timestamp, interval '1 day') as day)
      select to_char(d.day, 'YYYY-MM-DD') as day,
        (select count(*) from public.profiles where created_at >= d.day and created_at < d.day + interval '1 day')::int as signups,
        (select coalesce(sum(amount_paise), 0) from public.payments where paid_at >= d.day and paid_at < d.day + interval '1 day')::float8 as rev,
        (select coalesce(sum(duration_sec), 0) / 60.0 from public.listening_sessions where started_at >= d.day and started_at < d.day + interval '1 day')::float8 as mins
      from d order by d.day`)).rows;
    res.json({
      users, revenue, payments, keys, listening,
      series: {
        days: series.map((s) => s.day), signups: series.map((s) => s.signups),
        revenuePaise: series.map((s) => s.rev), listeningMinutes: series.map((s) => Math.round(s.mins)),
      },
    });
  }));

  // ---------------------------------------------------------------- users
  const userJson = (u) => ({
    id: u.id, email: u.email, displayName: u.display_name, role: u.is_admin ? 'admin' : 'user',
    isPremium: u.is_admin || (!!u.premium_until && new Date(u.premium_until) > clock()),
    premiumUntil: u.premium_until, createdAt: u.created_at, lastSeenAt: u.last_seen_at,
  });

  r.get('/users', asyncHandler(async (req, res) => {
    const { page: pg, pageSize, offset } = page(req.query);
    const where = [];
    const params = [];
    const adminSql = `exists (select 1 from public.user_roles r where r.user_id = p.id and r.role = 'admin')`;
    const search = String(req.query.search || '').trim();
    if (search) {
      params.push(`%${escapeLike(search)}%`);
      where.push(`(p.email ilike $${params.length} or p.display_name ilike $${params.length} or p.id::text ilike $${params.length})`);
    }
    const filter = String(req.query.filter || 'all');
    if (filter === 'premium') where.push(`not ${adminSql} and p.premium_until > now()`);
    else if (filter === 'free') where.push(`not ${adminSql} and (p.premium_until is null or p.premium_until <= now())`);
    else if (filter === 'expired') where.push(`not ${adminSql} and p.premium_until <= now()`);
    else if (filter === 'admin') where.push(adminSql);
    const w = where.length ? `where ${where.join(' and ')}` : '';
    const total = (await db.query(`select count(*)::int as n from public.profiles p ${w}`, params)).rows[0].n;
    const rows = (await db.query(
      `select p.id, p.email, p.display_name, p.premium_until, p.created_at, p.last_seen_at, ${adminSql} as is_admin
         from public.profiles p ${w} order by p.created_at desc limit $${params.length + 1} offset $${params.length + 2}`,
      [...params, pageSize, offset])).rows;
    res.json({ users: rows.map(userJson), total, page: pg, pageSize });
  }));

  async function loadUserRow(id) {
    const row = (await db.query(
      `select p.id, p.email, p.display_name, p.premium_until, p.created_at, p.last_seen_at,
              exists (select 1 from public.user_roles r where r.user_id = p.id and r.role = 'admin') as is_admin
         from public.profiles p where p.id = $1`, [id])).rows[0];
    if (!row) throw notFound('User not found');
    return row;
  }

  r.get('/users/:id', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const user = userJson(await loadUserRow(id));
    const [subs, pays, reds, sess] = await Promise.all([
      db.query(`select id, source, days, starts_at, expires_at, note, revoked_at, created_at from public.subscriptions where user_id = $1 order by created_at desc limit 100`, [id]),
      db.query(`select id, type, status, amount_paise, plan_id, razorpay_order_id, razorpay_payment_id, refunded_paise, created_at, paid_at from public.payments where user_id = $1 order by created_at desc limit 100`, [id]),
      db.query(`select id, key_hint, key_label, days, redeemed_at from public.redeem_history where user_id = $1 order by redeemed_at desc limit 100`, [id]),
      db.query(`select count(*)::int as count, coalesce(sum(duration_sec), 0)::float8 as total from public.listening_sessions where user_id = $1`, [id]),
    ]);
    res.json({
      user,
      subscriptions: subs.rows.map((s) => ({ id: s.id, source: s.source, days: s.days, startsAt: s.starts_at, expiresAt: s.expires_at, note: s.note, revokedAt: s.revoked_at, createdAt: s.created_at })),
      payments: pays.rows.map((p) => ({ id: p.id, type: p.type, status: p.status, amountPaise: p.amount_paise, planId: p.plan_id, razorpayOrderId: p.razorpay_order_id, razorpayPaymentId: p.razorpay_payment_id, refundedPaise: p.refunded_paise, createdAt: p.created_at, paidAt: p.paid_at })),
      redemptions: reds.rows.map((x) => ({ id: x.id, keyHint: x.key_hint, keyLabel: x.key_label, days: x.days, redeemedAt: x.redeemed_at })),
      sessionsSummary: { count: sess.rows[0].count, totalSeconds: sess.rows[0].total },
    });
  }));

  const premiumSchema = z.discriminatedUnion('action', [
    z.object({ action: z.literal('activate'), days: z.number().int().min(1).max(3650) }),
    z.object({ action: z.literal('extend'), days: z.number().int().min(1).max(3650) }),
    z.object({ action: z.literal('revoke') }),
    z.object({ action: z.literal('set_expiry'), expiresAt: z.string().datetime({ offset: true }) }),
  ]);
  r.post('/users/:id/premium', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const b = parse(premiumSchema, req.body);
    await loadUserRow(id);
    const now = clock();
    await db.tx(async (c) => {
      if (b.action === 'activate' || b.action === 'extend') {
        await grantPremium(c, id, { days: b.days, source: 'admin', note: `admin ${b.action}`, now });
      } else if (b.action === 'revoke') {
        await setPremiumUntil(c, id, now, { now });
      } else {
        await setPremiumUntil(c, id, new Date(b.expiresAt), { now });
      }
    });
    await A(req, `user.premium.${b.action}`, 'user', id, b);
    const user = await getUserById(db, id, clock());
    res.json({ user: userJson(await loadUserRow(id)), me: buildMe(user, await settingsCache.get(), clock()) });
  }));

  r.post('/users/:id/role', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const { role } = parse(z.object({ role: z.enum(['admin', 'user']) }), req.body);
    await loadUserRow(id);
    await db.tx(async (c) => {
      if (role === 'admin') {
        await c.query(`insert into public.user_roles (user_id, role, granted_by) values ($1, 'admin', $2) on conflict do nothing`, [id, req.user.id]);
      } else {
        const admins = (await c.query(`select user_id from public.user_roles where role = 'admin' for update`)).rows;
        if (admins.some((a) => a.user_id === id) && admins.length <= 1) {
          throw conflict('Cannot remove the last administrator');
        }
        await c.query(`delete from public.user_roles where user_id = $1 and role = 'admin'`, [id]);
      }
    });
    await A(req, 'user.role', 'user', id, { role });
    res.json({ user: userJson(await loadUserRow(id)) });
  }));

  // ---------------------------------------------------------------- redeem keys
  const keyJson = (k) => ({
    id: k.id, keyHint: k.key_hint, label: k.label, durationDays: k.duration_days, maxRedemptions: k.max_redemptions,
    redeemedCount: k.redeemed_count, expiresAt: k.expires_at, disabled: k.disabled, createdAt: k.created_at,
    status: k.disabled ? 'disabled'
      : (k.expires_at && new Date(k.expires_at) <= clock()) ? 'expired'
        : k.redeemed_count >= k.max_redemptions ? 'used_up' : 'active',
  });

  r.get('/keys', asyncHandler(async (req, res) => {
    const { page: pg, pageSize, offset } = page(req.query);
    const total = (await db.query('select count(*)::int as n from public.redeem_keys')).rows[0].n;
    const rows = (await db.query('select * from public.redeem_keys order by created_at desc limit $1 offset $2', [pageSize, offset])).rows;
    res.json({ keys: rows.map(keyJson), total, page: pg, pageSize });
  }));

  r.post('/keys', asyncHandler(async (req, res) => {
    const b = parse(z.object({
      durationDays: z.number().int().min(1).max(3650),
      count: z.number().int().min(1).max(500).default(1),
      maxRedemptions: z.number().int().min(1).max(100000).default(1),
      expiresAt: z.string().datetime({ offset: true }).nullable().optional(),
      label: z.string().trim().max(80).optional(),
      prefix: z.string().regex(/^[A-Z0-9]{1,6}$/).optional(),
    }), req.body);
    if (b.expiresAt && new Date(b.expiresAt) <= clock()) throw badRequest('expiresAt must be in the future');
    const out = [];
    await db.tx(async (c) => {
      while (out.length < b.count) {
        const key = generateKey(b.prefix || '');
        const hint = key.replace(/-/g, '').slice(-4);
        const ins = await c.query(
          `insert into public.redeem_keys (key_hash, key_hint, label, duration_days, max_redemptions, expires_at, created_by)
           values ($1, $2, $3, $4, $5, $6, $7) on conflict (key_hash) do nothing returning id`,
          [hashKey(key, config.keyPepper), hint, b.label ?? null, b.durationDays, b.maxRedemptions, b.expiresAt ?? null, req.user.id]);
        if (ins.rows.length) {
          out.push({ id: ins.rows[0].id, key, durationDays: b.durationDays, maxRedemptions: b.maxRedemptions, expiresAt: b.expiresAt ?? null });
        }
      }
    });
    await A(req, 'key.create', 'redeem_key', null, { count: b.count, durationDays: b.durationDays, maxRedemptions: b.maxRedemptions, label: b.label ?? null });
    res.status(201).json({ keys: out });
  }));

  r.patch('/keys/:id', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const b = parse(z.object({
      disabled: z.boolean().optional(), label: z.string().trim().max(80).nullable().optional(),
      expiresAt: z.string().datetime({ offset: true }).nullable().optional(),
      maxRedemptions: z.number().int().min(1).max(100000).optional(),
    }).strict(), req.body);
    const sets = []; const vals = [id];
    const map = { disabled: 'disabled', label: 'label', expiresAt: 'expires_at', maxRedemptions: 'max_redemptions' };
    for (const [k, col] of Object.entries(map)) if (b[k] !== undefined) { vals.push(b[k]); sets.push(`${col} = $${vals.length}`); }
    if (!sets.length) throw badRequest('Nothing to update');
    const up = await db.query(`update public.redeem_keys set ${sets.join(', ')} where id = $1 returning *`, vals);
    if (!up.rows.length) throw notFound('Key not found');
    await A(req, 'key.update', 'redeem_key', id, b);
    res.json({ key: keyJson(up.rows[0]) });
  }));

  r.delete('/keys/:id', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const del = await db.query('delete from public.redeem_keys where id = $1 returning key_hint', [id]);
    if (!del.rows.length) throw notFound('Key not found');
    await A(req, 'key.delete', 'redeem_key', id, { hint: del.rows[0].key_hint });
    res.status(204).end();
  }));

  const redemptionJson = (x) => ({
    id: x.id, keyId: x.key_id, keyHint: x.key_hint, keyLabel: x.key_label, userId: x.user_id, userEmail: x.user_email, days: x.days, redeemedAt: x.redeemed_at,
  });
  r.get('/keys/:id/redemptions', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const rows = (await db.query('select * from public.redeem_history where key_id = $1 order by redeemed_at desc limit 1000', [id])).rows;
    res.json({ redemptions: rows.map(redemptionJson) });
  }));
  r.get('/redemptions', asyncHandler(async (req, res) => {
    const { page: pg, pageSize, offset } = page(req.query);
    const total = (await db.query('select count(*)::int as n from public.redeem_history')).rows[0].n;
    const rows = (await db.query('select * from public.redeem_history order by redeemed_at desc limit $1 offset $2', [pageSize, offset])).rows;
    res.json({ redemptions: rows.map(redemptionJson), total, page: pg, pageSize });
  }));

  // ---------------------------------------------------------------- payments
  const payJson = (p) => ({
    id: p.id, type: p.type, status: p.status, amountPaise: p.amount_paise, currency: p.currency, planId: p.plan_id,
    userId: p.user_id, userEmail: p.email, message: p.message, razorpayOrderId: p.razorpay_order_id,
    razorpayPaymentId: p.razorpay_payment_id, refundedPaise: p.refunded_paise, failureDescription: p.failure_description,
    createdAt: p.created_at, paidAt: p.paid_at,
  });
  r.get('/payments', asyncHandler(async (req, res) => {
    const { page: pg, pageSize, offset } = page(req.query);
    const where = []; const params = [];
    if (['subscription', 'contribution'].includes(req.query.type)) { params.push(req.query.type); where.push(`p.type = $${params.length}`); }
    if (['created', 'paid', 'failed', 'cancelled', 'refunded', 'partially_refunded'].includes(req.query.status)) { params.push(req.query.status); where.push(`p.status = $${params.length}`); }
    const search = String(req.query.search || '').trim();
    if (search) {
      params.push(`%${escapeLike(search)}%`);
      where.push(`(u.email ilike $${params.length} or p.razorpay_order_id ilike $${params.length} or p.razorpay_payment_id ilike $${params.length} or p.id::text ilike $${params.length})`);
    }
    const w = where.length ? `where ${where.join(' and ')}` : '';
    const from = `from public.payments p left join public.profiles u on u.id = p.user_id ${w}`;
    const totals = (await db.query(`select count(*)::int as count,
        coalesce(sum(p.amount_paise) filter (where p.paid_at is not null), 0)::float8 as gross,
        coalesce(sum(p.amount_paise) filter (where p.paid_at is not null and p.type = 'subscription'), 0)::float8 as subscription,
        coalesce(sum(p.amount_paise) filter (where p.paid_at is not null and p.type = 'contribution'), 0)::float8 as contribution,
        coalesce(sum(p.refunded_paise), 0)::float8 as refunded ${from}`, params)).rows[0];
    const rows = (await db.query(
      `select p.*, u.email ${from} order by p.created_at desc limit $${params.length + 1} offset $${params.length + 2}`,
      [...params, pageSize, offset])).rows;
    res.json({
      payments: rows.map(payJson), total: totals.count, page: pg, pageSize,
      totals: { grossPaise: totals.gross, subscriptionPaise: totals.subscription, contributionPaise: totals.contribution, refundedPaise: totals.refunded },
    });
  }));

  r.get('/refunds', asyncHandler(async (req, res) => {
    const { page: pg, pageSize, offset } = page(req.query);
    const total = (await db.query('select count(*)::int as n from public.refunds')).rows[0].n;
    const rows = (await db.query(
      `select f.id, f.razorpay_refund_id, f.amount_paise, f.status, f.created_at, p.id as payment_id, p.razorpay_payment_id, p.type, u.email
         from public.refunds f join public.payments p on p.id = f.payment_id left join public.profiles u on u.id = p.user_id
        order by f.created_at desc limit $1 offset $2`, [pageSize, offset])).rows;
    res.json({ refunds: rows.map((f) => ({ id: f.id, razorpayRefundId: f.razorpay_refund_id, amountPaise: f.amount_paise, status: f.status, createdAt: f.created_at, paymentId: f.payment_id, razorpayPaymentId: f.razorpay_payment_id, type: f.type, userEmail: f.email })), total, page: pg, pageSize });
  }));

  r.post('/payments/:id/refund', asyncHandler(async (req, res) => {
    const id = parse(uuid, req.params.id);
    const b = parse(z.object({ amountPaise: z.number().int().min(1).optional() }), req.body);
    const p = (await db.query('select * from public.payments where id = $1', [id])).rows[0];
    if (!p) throw notFound('Payment not found');
    if (!p.razorpay_payment_id || !['paid', 'partially_refunded'].includes(p.status)) throw badRequest('Only captured payments can be refunded');
    const remaining = p.amount_paise - p.refunded_paise;
    const amount = b.amountPaise ?? remaining;
    if (amount > remaining) throw badRequest('Refund amount exceeds the refundable balance');
    let refund;
    try {
      refund = await razorpay.payments.refund(p.razorpay_payment_id, { amount, notes: { admin: req.user.id, payment_id: p.id } });
    } catch (e) {
      throw new HttpError(502, 'server_error', `Razorpay refund failed: ${e?.error?.description || e?.message || 'unknown error'}`);
    }
    const out = await recordRefund(db, {
      paymentId: p.id, refundId: refund.id, amountPaise: amount, status: refund.status === 'processed' ? 'processed' : 'created',
      revokeOnRefund: config.revokeOnRefund, now: clock(),
    });
    await A(req, 'payment.refund', 'payment', id, { amountPaise: amount, refundId: refund.id });
    res.json({ refund: { id: refund.id, amountPaise: amount }, payment: out });
  }));

  // ---------------------------------------------------------------- content
  const trackBase = {
    title: z.string().trim().min(1).max(100), category: z.string().min(1).max(64),
    description: z.string().max(600), band: z.string().max(16).nullable(),
    durationSec: z.number().int().min(1).max(86400), premium: z.boolean(), active: z.boolean(), sort: z.number().int().min(0).max(100000),
    art: z.tuple([hex, hex]), recipe: z.record(z.any()), artworkUrl: url, audioUrl: url,
  };
  const scapeBase = { ...trackBase, group: z.string().min(1).max(64) };
  delete scapeBase.category; delete scapeBase.band; delete scapeBase.durationSec;

  const tables = {
    tracks: {
      table: 'audio_tracks', create: z.object({ id: slug.optional(), ...trackBase }).partial({ description: true, band: true, durationSec: true, premium: true, active: true, sort: true, art: true, recipe: true, artworkUrl: true, audioUrl: true }),
      cols: { title: 'title', category: 'category', description: 'description', band: 'band', durationSec: 'duration_sec', premium: 'premium', active: 'active', sort: 'sort', art: 'art', recipe: 'recipe', artworkUrl: 'artwork_url', audioUrl: 'audio_url' },
      shape: (t) => ({ id: t.id, title: t.title, category: t.category, description: t.description, band: t.band, durationSec: t.duration_sec, premium: t.premium, active: t.active, sort: t.sort, art: t.art, recipe: t.recipe, artworkUrl: t.artwork_url, audioUrl: t.audio_url, updatedAt: t.updated_at }),
      order: 'category, sort, id', key: 'track', label: 'tracks',
    },
    soundscapes: {
      table: 'soundscapes', create: z.object({ id: slug.optional(), ...scapeBase }).partial({ description: true, premium: true, active: true, sort: true, art: true, recipe: true, artworkUrl: true, audioUrl: true }),
      cols: { title: 'title', group: 'grp', description: 'description', premium: 'premium', active: 'active', sort: 'sort', art: 'art', recipe: 'recipe', artworkUrl: 'artwork_url', audioUrl: 'audio_url' },
      shape: (t) => ({ id: t.id, title: t.title, group: t.grp, description: t.description, premium: t.premium, active: t.active, sort: t.sort, art: t.art, recipe: t.recipe, artworkUrl: t.artwork_url, audioUrl: t.audio_url, updatedAt: t.updated_at }),
      order: 'grp, sort, id', key: 'soundscape', label: 'soundscapes',
    },
    categories: {
      table: 'categories',
      create: z.object({ id: slug.optional(), title: z.string().trim().min(1).max(60), sort: z.number().int().min(0).max(1000).default(0), kind: z.enum(['track', 'soundscape']).default('track'), active: z.boolean().default(true) }),
      cols: { title: 'title', sort: 'sort', kind: 'kind', active: 'active' },
      shape: (c) => ({ id: c.id, title: c.title, sort: c.sort, kind: c.kind, active: c.active }),
      order: 'sort, id', key: 'category', label: 'categories',
    },
    announcements: {
      table: 'announcements', uuidId: true,
      create: z.object({ title: z.string().trim().min(1).max(120), body: z.string().max(2000).default(''), active: z.boolean().default(true) }),
      cols: { title: 'title', body: 'body', active: 'active' },
      shape: (a) => ({ id: a.id, title: a.title, body: a.body, active: a.active, createdAt: a.created_at, updatedAt: a.updated_at }),
      order: 'created_at desc', key: 'announcement', label: 'announcements',
    },
  };
  const jsonCols = new Set(['art', 'recipe']);

  for (const [route, t] of Object.entries(tables)) {
    r.get(`/${route}`, asyncHandler(async (req, res) => {
      const rows = (await db.query(`select * from public.${t.table} order by ${t.order}`)).rows;
      res.json({ [t.label]: rows.map(t.shape) });
    }));

    r.post(`/${route}`, asyncHandler(async (req, res) => {
      const b = parse(t.create, req.body);
      const id = t.uuidId ? randomUUID() : (b.id || slugify(b.title));
      if (!id || (!t.uuidId && !slug.safeParse(id).success)) throw badRequest('Could not derive a valid id from the title; provide "id"');
      const cols = ['id']; const vals = [id];
      for (const [k, col] of Object.entries(t.cols)) {
        if (b[k] !== undefined) { cols.push(col); vals.push(jsonCols.has(col) ? j(b[k]) : b[k]); }
      }
      const ph = cols.map((c, i) => (jsonCols.has(c) ? `$${i + 1}::jsonb` : `$${i + 1}`));
      let row;
      try {
        row = (await db.query(`insert into public.${t.table} (${cols.join(', ')}) values (${ph.join(', ')}) returning *`, vals)).rows[0];
      } catch (e) {
        if (e.code === '23505') throw conflict(`A ${t.key} with id "${id}" already exists`);
        if (e.code === '23503') throw badRequest('Unknown category');
        throw e;
      }
      await A(req, `${t.key}.create`, t.key, id, { title: b.title });
      res.status(201).json({ [t.key]: t.shape(row) });
    }));

    r.put(`/${route}/:id`, asyncHandler(async (req, res) => {
      const id = req.params.id;
      const b = parse(t.create.partial().omit({ id: true }), req.body);
      const sets = []; const vals = [id];
      for (const [k, col] of Object.entries(t.cols)) {
        if (b[k] !== undefined) { vals.push(jsonCols.has(col) ? j(b[k]) : b[k]); sets.push(`${col} = $${vals.length}${jsonCols.has(col) ? '::jsonb' : ''}`); }
      }
      if (!sets.length) throw badRequest('Nothing to update');
      let row;
      try {
        row = (await db.query(`update public.${t.table} set ${sets.join(', ')} where id = $1${t.uuidId ? '::uuid' : ''} returning *`, vals)).rows[0];
      } catch (e) {
        if (e.code === '23503') throw badRequest('Unknown category');
        if (e.code === '22P02') throw notFound(`${t.key} not found`);
        throw e;
      }
      if (!row) throw notFound(`${t.key} not found`);
      await A(req, `${t.key}.update`, t.key, id, Object.keys(b));
      res.json({ [t.key]: t.shape(row) });
    }));

    r.delete(`/${route}/:id`, asyncHandler(async (req, res) => {
      let del;
      try {
        del = await db.query(`delete from public.${t.table} where id = $1${t.uuidId ? '::uuid' : ''} returning id`, [req.params.id]);
      } catch (e) {
        if (e.code === '23503') throw conflict(`This ${t.key} is still in use and cannot be deleted`);
        if (e.code === '22P02') throw notFound(`${t.key} not found`);
        throw e;
      }
      if (!del.rows.length) throw notFound(`${t.key} not found`);
      await A(req, `${t.key}.delete`, t.key, req.params.id);
      res.status(204).end();
    }));
  }

  const audioTypes = ['audio/mpeg', 'audio/mp4', 'audio/aac', 'audio/ogg', 'audio/wav', 'audio/x-wav', 'audio/flac', 'audio/webm'];
  const imageTypes = ['image/png', 'image/jpeg', 'image/webp'];
  r.post('/uploads/sign', asyncHandler(async (req, res) => {
    const b = parse(z.object({
      bucket: z.enum(['audio', 'artwork']), filename: z.string().min(1).max(200), contentType: z.string().max(100),
    }), req.body);
    if (!(b.bucket === 'audio' ? audioTypes : imageTypes).includes(b.contentType)) throw badRequest(`Content type ${b.contentType} is not allowed for ${b.bucket}`);
    const safe = b.filename.toLowerCase().replace(/[^a-z0-9._-]+/g, '-').replace(/^-+|-+$/g, '').slice(-80) || 'file';
    const d = new Date();
    const path = `${d.getUTCFullYear()}${String(d.getUTCMonth() + 1).padStart(2, '0')}/${randomUUID()}-${safe}`;
    const out = await storage.createSignedUploadUrl(config.buckets[b.bucket], path);
    await A(req, 'upload.sign', 'storage', out.path, { bucket: b.bucket });
    res.json(out);
  }));

  // ---------------------------------------------------------------- settings / audit
  r.get('/settings', asyncHandler(async (req, res) => res.json(await readSettings(db))));
  r.put('/settings', asyncHandler(async (req, res) => {
    const patch = parse(settingsSchema, req.body);
    await writeSettings(db, patch);
    settingsCache.invalidate();
    await A(req, 'settings.update', 'settings', null, patch);
    res.json(await readSettings(db));
  }));

  r.get('/audit', asyncHandler(async (req, res) => {
    const { page: pg, pageSize, offset } = page(req.query, 50);
    const total = (await db.query('select count(*)::int as n from public.audit_logs')).rows[0].n;
    const rows = (await db.query('select * from public.audit_logs order by created_at desc, id desc limit $1 offset $2', [pageSize, offset])).rows;
    res.json({
      logs: rows.map((l) => ({ id: Number(l.id), actorId: l.actor_id, actorEmail: l.actor_email, action: l.action, targetType: l.target_type, targetId: l.target_id, details: l.details, ip: l.ip, createdAt: l.created_at })),
      total, page: pg, pageSize,
    });
  }));

  return r;
}
