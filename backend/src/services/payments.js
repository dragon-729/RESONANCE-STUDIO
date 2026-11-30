import { randomUUID } from 'node:crypto';
import { grantPremium, revokePaymentSubscription } from './users.js';

const PAID_STATES = ['paid', 'refunded', 'partially_refunded'];

export async function createOrder({ db, razorpay, config }, { type, user, amountPaise, plan = null, message = null }) {
  const id = randomUUID();
  const notes = { payment_id: id, user_id: user.id, type };
  if (plan) notes.plan_id = plan.id;
  const order = await razorpay.orders.create({ amount: amountPaise, currency: 'INR', receipt: id, notes });
  await db.query(
    `insert into public.payments (id, user_id, type, status, amount_paise, currency, plan_id, plan_days, razorpay_order_id, message)
     values ($1, $2, $3, 'created', $4, 'INR', $5, $6, $7, $8)`,
    [id, user.id, type, amountPaise, plan?.id ?? null, plan?.days ?? null, order.id, message]);
  return {
    orderId: order.id, paymentId: id, amountPaise, currency: 'INR', keyId: config.razorpay.keyId,
    planId: plan?.id ?? null, label: plan?.label ?? 'Support the developer',
  };
}

/**
 * Marks a payment as paid exactly once and applies its effect (premium days or contribution row).
 * Safe to call repeatedly / concurrently (client verify + webhook): the row lock serialises callers
 * and only the first one that sees a non-paid status activates.
 */
export async function activatePayment(db, paymentId, { razorpayPaymentId = null, signature = null, now }) {
  return db.tx(async (c) => {
    const r = await c.query('select * from public.payments where id = $1 for update', [paymentId]);
    const p = r.rows[0];
    if (!p) return { payment: null, activated: false };
    if (PAID_STATES.includes(p.status)) return { payment: p, activated: false };
    const up = await c.query(
      `update public.payments set status = 'paid', razorpay_payment_id = coalesce($2, razorpay_payment_id),
         razorpay_signature = coalesce($3, razorpay_signature), paid_at = now(),
         failure_code = null, failure_description = null where id = $1 returning *`,
      [paymentId, razorpayPaymentId, signature]);
    const paid = up.rows[0];
    let subscription = null;
    if (paid.type === 'subscription' && paid.user_id && paid.plan_days) {
      subscription = await grantPremium(c, paid.user_id, { days: paid.plan_days, source: 'payment', paymentId: paid.id, now });
    } else if (paid.type === 'contribution') {
      await c.query(
        `insert into public.contributions (user_id, payment_id, amount_paise, message) values ($1, $2, $3, $4)
         on conflict (payment_id) do nothing`, [paid.user_id, paid.id, paid.amount_paise, paid.message]);
    }
    return { payment: paid, activated: true, subscription };
  });
}

export async function subscriptionForPayment(db, paymentId) {
  const r = await db.query(
    'select starts_at, expires_at from public.subscriptions where payment_id = $1 order by created_at desc limit 1', [paymentId]);
  return r.rows[0] ? { startsAt: r.rows[0].starts_at, expiresAt: r.rows[0].expires_at } : null;
}

export async function markFailed(db, { orderId, userId, code, description, cancelled }) {
  const status = cancelled ? 'cancelled' : 'failed';
  const up = await db.query(
    `update public.payments set status = $3, failure_code = $4, failure_description = $5
      where razorpay_order_id = $1 and user_id = $2 and status = 'created' returning status`,
    [orderId, userId, status, code ?? null, (description ?? '').slice(0, 300) || null]);
  if (up.rows.length) return up.rows[0].status;
  const cur = await db.query('select status from public.payments where razorpay_order_id = $1 and user_id = $2', [orderId, userId]);
  return cur.rows[0]?.status ?? null;
}

/** Restore membership: look up pending orders at Razorpay and activate any that were actually captured. */
export async function reconcilePending({ db, razorpay, clock, log }, userId) {
  const pend = (await db.query(
    `select id, razorpay_order_id, amount_paise from public.payments
      where user_id = $1 and status in ('created','failed','cancelled') and razorpay_order_id is not null
        and created_at > now() - interval '3 days'
        and (reconciled_at is null or reconciled_at < now() - interval '60 seconds')
      order by created_at desc limit 3`, [userId])).rows;
  let activated = false;
  for (const p of pend) {
    try {
      const res = await razorpay.orders.fetchPayments(p.razorpay_order_id);
      const items = res?.items || [];
      const hit = items.find((i) => i.status === 'captured' && Number(i.amount) === p.amount_paise);
      await db.query('update public.payments set reconciled_at = now() where id = $1', [p.id]);
      if (hit) {
        const r = await activatePayment(db, p.id, { razorpayPaymentId: hit.id, now: clock() });
        activated = activated || r.activated;
      }
    } catch (e) {
      log?.warn('reconcile failed', { orderId: p.razorpay_order_id, err: e?.message });
    }
  }
  return activated;
}

/** Records a refund (from webhook or admin action) and updates the payment status / premium. */
export async function recordRefund(db, { razorpayPaymentId, paymentId = null, refundId, amountPaise, status = 'processed', revokeOnRefund, now }) {
  return db.tx(async (c) => {
    const r = paymentId
      ? await c.query('select * from public.payments where id = $1 for update', [paymentId])
      : await c.query('select * from public.payments where razorpay_payment_id = $1 for update', [razorpayPaymentId]);
    const p = r.rows[0];
    if (!p) return null;
    await c.query(
      `insert into public.refunds (payment_id, razorpay_refund_id, amount_paise, status) values ($1, $2, $3, $4)
       on conflict (razorpay_refund_id) do update set status = excluded.status, amount_paise = excluded.amount_paise`,
      [p.id, refundId, amountPaise, status]);
    const sum = (await c.query(
      `select coalesce(sum(amount_paise), 0)::int as s from public.refunds where payment_id = $1 and status <> 'failed'`, [p.id])).rows[0].s;
    const wasFull = p.status === 'refunded';
    const full = sum >= p.amount_paise;
    const newStatus = full ? 'refunded' : (sum > 0 ? 'partially_refunded' : p.status);
    await c.query('update public.payments set refunded_paise = $2, status = $3 where id = $1', [p.id, Math.min(sum, p.amount_paise), newStatus]);
    if (full && !wasFull && p.type === 'subscription' && revokeOnRefund) {
      await revokePaymentSubscription(c, p.id, now);
    }
    return { paymentId: p.id, status: newStatus, refundedPaise: Math.min(sum, p.amount_paise) };
  });
}
