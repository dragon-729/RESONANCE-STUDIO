import { Router } from 'express';
import { z } from 'zod';
import { asyncHandler, notFound, paymentFailed, badRequest } from '../errors.js';
import { parse } from '../lib/validate.js';
import { planById, CONTRIBUTION } from '../lib/plans.js';
import { verifyPaymentSignature } from '../lib/crypto.js';
import { createOrder, activatePayment, markFailed, subscriptionForPayment } from '../services/payments.js';
import { buildMe, getUserById } from '../services/users.js';

const verifySchema = z.object({
  razorpay_order_id: z.string().min(5).max(64),
  razorpay_payment_id: z.string().min(5).max(64),
  razorpay_signature: z.string().min(10).max(256),
});
const failedSchema = z.object({
  razorpay_order_id: z.string().min(5).max(64),
  code: z.union([z.string(), z.number()]).transform(String).optional(),
  description: z.string().max(500).optional(),
  cancelled: z.boolean().optional(),
});

export function paymentRoutes(deps) {
  const { db, config, settingsCache, clock } = deps;
  const r = Router();

  const verifyFlow = (type) => asyncHandler(async (req, res) => {
    const b = parse(verifySchema, req.body);
    const found = await db.query(
      'select id from public.payments where razorpay_order_id = $1 and user_id = $2 and type = $3',
      [b.razorpay_order_id, req.user.id, type]);
    if (!found.rows.length) throw notFound('Order not found');
    // The signature is the proof of payment. The client merely *reporting* success is never enough.
    if (!verifyPaymentSignature(b.razorpay_order_id, b.razorpay_payment_id, b.razorpay_signature, config.razorpay.keySecret)) {
      throw paymentFailed('Payment signature verification failed');
    }
    const out = await activatePayment(db, found.rows[0].id, {
      razorpayPaymentId: b.razorpay_payment_id, signature: b.razorpay_signature, now: clock(),
    });
    const payment = out.payment;
    if (type === 'subscription') {
      const user = await getUserById(db, req.user.id, clock());
      const sub = out.subscription || await subscriptionForPayment(db, payment.id);
      return res.json({ status: 'paid', me: buildMe(user, await settingsCache.get(), clock()), subscription: sub });
    }
    res.json({ status: 'paid', contribution: { id: (await db.query('select id from public.contributions where payment_id = $1', [payment.id])).rows[0]?.id ?? null,
      amountPaise: payment.amount_paise, createdAt: payment.paid_at } });
  });

  const failedFlow = (type) => asyncHandler(async (req, res) => {
    const b = parse(failedSchema, req.body);
    const own = await db.query('select 1 from public.payments where razorpay_order_id = $1 and user_id = $2 and type = $3',
      [b.razorpay_order_id, req.user.id, type]);
    if (!own.rows.length) throw notFound('Order not found');
    const status = await markFailed(db, { orderId: b.razorpay_order_id, userId: req.user.id, code: b.code, description: b.description, cancelled: b.cancelled });
    res.json({ status });
  });

  // ---- subscriptions
  r.post('/payments/order', asyncHandler(async (req, res) => {
    const { planId } = parse(z.object({ planId: z.string().max(16) }), req.body);
    const plan = planById(planId);
    if (!plan) throw badRequest('Unknown plan');
    res.json(await createOrder(deps, { type: 'subscription', user: req.user, amountPaise: plan.amountPaise, plan }));
  }));
  r.post('/payments/verify', verifyFlow('subscription'));
  r.post('/payments/failed', failedFlow('subscription'));
  r.get('/payments/history', asyncHandler(async (req, res) => {
    const pays = (await db.query(
      `select id, type, status, amount_paise, currency, plan_id, razorpay_order_id, razorpay_payment_id, created_at, paid_at
         from public.payments where user_id = $1 and status <> 'created' order by created_at desc limit 200`, [req.user.id])).rows;
    const subs = (await db.query(
      `select id, source, days, starts_at, expires_at, created_at from public.subscriptions
        where user_id = $1 and revoked_at is null order by created_at desc limit 200`, [req.user.id])).rows;
    res.json({
      payments: pays.map((p) => ({
        id: p.id, type: p.type, status: p.status, amountPaise: p.amount_paise, currency: p.currency, planId: p.plan_id,
        razorpayOrderId: p.razorpay_order_id, razorpayPaymentId: p.razorpay_payment_id, createdAt: p.created_at, paidAt: p.paid_at,
      })),
      subscriptions: subs.map((s) => ({ id: s.id, source: s.source, days: s.days, startsAt: s.starts_at, expiresAt: s.expires_at, createdAt: s.created_at })),
    });
  }));

  // ---- contributions (never grant premium)
  r.post('/contributions/order', asyncHandler(async (req, res) => {
    const s = await settingsCache.get();
    if (!s.features.contributions) throw badRequest('Contributions are currently disabled');
    const b = parse(z.object({
      amountInr: z.number().int().min(CONTRIBUTION.minInr).max(CONTRIBUTION.maxInr),
      message: z.string().trim().max(280).optional(),
    }), req.body);
    res.json(await createOrder(deps, { type: 'contribution', user: req.user, amountPaise: b.amountInr * 100, message: b.message || null }));
  }));
  r.post('/contributions/verify', verifyFlow('contribution'));
  r.post('/contributions/failed', failedFlow('contribution'));
  r.get('/contributions/history', asyncHandler(async (req, res) => {
    const rows = (await db.query(
      `select c.id, c.amount_paise, c.message, c.created_at from public.contributions c
        where c.user_id = $1 order by c.created_at desc limit 200`, [req.user.id])).rows;
    // contributions only exist for paid payments
    res.json({ contributions: rows.map((c) => ({ id: c.id, amountPaise: c.amount_paise, message: c.message, status: 'paid', createdAt: c.created_at })) });
  }));
  return r;
}
