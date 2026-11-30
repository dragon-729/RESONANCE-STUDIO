import { entitlementsFor } from './settings.js';

const DAY = 86400000;

export function shapeUser(row, isAdmin, now) {
  const until = row.premium_until ? new Date(row.premium_until) : null;
  const subscribed = !!(until && until.getTime() > now.getTime());
  return {
    id: row.id,
    email: row.email,
    displayName: row.display_name,
    isAdmin,
    premiumUntil: until,
    isPremium: isAdmin || subscribed,
    unlimited: isAdmin,
    settings: row.settings || {},
    createdAt: row.created_at,
  };
}

export async function getUserById(db, id, now) {
  const r = await db.query(
    `select p.*, exists(select 1 from public.user_roles r where r.user_id = p.id and r.role = 'admin') as is_admin
       from public.profiles p where p.id = $1`, [id]);
  if (!r.rows.length) return null;
  return shapeUser(r.rows[0], r.rows[0].is_admin, now);
}

// Creates the profile on first sight, keeps last_seen fresh, applies ADMIN_EMAILS bootstrap.
export async function resolveUser(db, authUser, { adminEmails, now }) {
  let r = await db.query('select * from public.profiles where id = $1', [authUser.id]);
  if (!r.rows.length) {
    await db.query(
      `insert into public.profiles (id, email, display_name, last_seen_at) values ($1, $2, $3, now())
       on conflict (id) do nothing`,
      [authUser.id, authUser.email ?? null, authUser.displayName ?? null]);
  } else {
    const p = r.rows[0];
    const stale = !p.last_seen_at || now.getTime() - new Date(p.last_seen_at).getTime() > 5 * 60000;
    if (stale || (authUser.email && p.email !== authUser.email)) {
      await db.query(
        `update public.profiles set last_seen_at = now(), email = coalesce($2, email) where id = $1`,
        [authUser.id, authUser.email ?? null]);
    }
  }
  const email = (authUser.email || '').toLowerCase();
  if (email && adminEmails.includes(email)) {
    // bootstrap only while NO admin exists; further admins are granted from the admin panel
    const ins = await db.query(
      `insert into public.user_roles (user_id, role)
       select $1, 'admin' where not exists (select 1 from public.user_roles where role = 'admin')
       on conflict do nothing returning user_id`, [authUser.id]);
    if (ins.rows.length) {
      await db.query(
        `insert into public.audit_logs (actor_id, actor_email, action, target_type, target_id)
         values ($1, $2, 'admin.bootstrap', 'user', $3)`, [authUser.id, authUser.email ?? null, authUser.id]);
    }
  }
  return getUserById(db, authUser.id, now);
}

export function buildMe(user, settings, now) {
  const remaining = !user.isAdmin && user.isPremium
    ? Math.max(0, Math.floor((user.premiumUntil.getTime() - now.getTime()) / 1000)) : null;
  return {
    id: user.id,
    email: user.email,
    displayName: user.displayName,
    role: user.isAdmin ? 'admin' : 'user',
    isPremium: user.isPremium,
    unlimited: user.unlimited,
    premiumExpiresAt: user.isAdmin ? null : (user.isPremium ? user.premiumUntil : (user.premiumUntil || null)),
    remainingSeconds: remaining,
    serverTime: now,
    entitlements: entitlementsFor(user.isPremium, settings),
  };
}

// ---- premium grants -------------------------------------------------------------------------
// Must run inside a transaction (client from db.tx).
export async function grantPremium(c, userId, { days, source, paymentId = null, keyId = null, note = null, now }) {
  const r = await c.query('select premium_until from public.profiles where id = $1 for update', [userId]);
  if (!r.rows.length) throw new Error('profile not found');
  const cur = r.rows[0].premium_until ? new Date(r.rows[0].premium_until) : null;
  // extension rule: new expiry = max(now, current expiry) + days
  const start = cur && cur.getTime() > now.getTime() ? cur : now;
  const expires = new Date(start.getTime() + days * DAY);
  await c.query(
    `insert into public.subscriptions (user_id, source, payment_id, key_id, days, starts_at, expires_at, note)
     values ($1, $2, $3, $4, $5, $6, $7, $8)`,
    [userId, source, paymentId, keyId, days, start, expires, note]);
  await c.query('update public.profiles set premium_until = $2 where id = $1', [userId, expires]);
  return { startsAt: start, expiresAt: expires };
}

export async function setPremiumUntil(c, userId, until, { source = 'admin', note, now }) {
  await c.query('select 1 from public.profiles where id = $1 for update', [userId]);
  await c.query(
    `update public.subscriptions set revoked_at = $2 where user_id = $1 and revoked_at is null and expires_at > $2`,
    [userId, now]);
  await c.query('update public.profiles set premium_until = $2 where id = $1', [userId, until]);
  if (until && until.getTime() > now.getTime()) {
    await c.query(
      `insert into public.subscriptions (user_id, source, days, starts_at, expires_at, note) values ($1, $3, null, $2, $4, $5)`,
      [userId, now, source, until, note || 'expiry set by admin']);
  }
}

// Removes the days granted by one payment (used for full refunds).
export async function revokePaymentSubscription(c, paymentId, now) {
  const subs = (await c.query(
    'select id, user_id, days from public.subscriptions where payment_id = $1 and revoked_at is null for update', [paymentId])).rows;
  for (const s of subs) {
    await c.query('update public.subscriptions set revoked_at = $2 where id = $1', [s.id, now]);
    const p = (await c.query('select premium_until from public.profiles where id = $1 for update', [s.user_id])).rows[0];
    if (p && p.premium_until && s.days) {
      const next = new Date(new Date(p.premium_until).getTime() - s.days * DAY);
      await c.query('update public.profiles set premium_until = $2 where id = $1', [s.user_id, next]);
    }
  }
}
