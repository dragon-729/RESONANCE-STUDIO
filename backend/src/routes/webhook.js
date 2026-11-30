import { Router } from 'express';
import express from 'express';
import { HttpError, asyncHandler, badRequest } from '../errors.js';
import { verifyWebhookSignature, sha256 } from '../lib/crypto.js';
import { activatePayment, recordRefund } from '../services/payments.js';

export function webhookRoutes({ db, config, clock, log }) {
  const r = Router();
  r.post('/webhooks/razorpay', express.raw({ type: '*/*', limit: '1mb' }), asyncHandler(async (req, res) => {
    const raw = Buffer.isBuffer(req.body) ? req.body : Buffer.from('');
    if (!config.razorpay.webhookSecret) throw new HttpError(503, 'server_error', 'Webhook secret not configured');
    if (!verifyWebhookSignature(raw, req.get('x-razorpay-signature'), config.razorpay.webhookSecret)) {
      throw badRequest('Invalid webhook signature');
    }
    let evt;
    try { evt = JSON.parse(raw.toString('utf8')); } catch { throw badRequest('Invalid JSON'); }
    const name = String(evt.event || '');
    const eventId = req.get('x-razorpay-event-id') || sha256(raw);
    const now = clock();

    // all handlers below are idempotent; the stored event id only lets us skip replays cheaply
    const seen = await db.query('select 1 from public.webhook_events where id = $1', [eventId]);
    if (seen.rows.length) return res.json({ ok: true, duplicate: true });

    try {
      const pay = evt.payload?.payment?.entity;
      if (name === 'payment.captured' || name === 'order.paid') {
        const orderId = pay?.order_id || evt.payload?.order?.entity?.id;
        const row = orderId ? (await db.query('select id, amount_paise from public.payments where razorpay_order_id = $1', [orderId])).rows[0] : null;
        if (row && pay && Number(pay.amount) === row.amount_paise) {
          await activatePayment(db, row.id, { razorpayPaymentId: pay.id, now });
        } else {
          log?.warn('webhook payment ignored', { event: name, orderId, known: !!row });
        }
      } else if (name === 'payment.failed') {
        if (pay?.order_id) {
          await db.query(
            `update public.payments set status = 'failed', failure_code = $2, failure_description = $3
              where razorpay_order_id = $1 and status = 'created'`,
            [pay.order_id, pay.error_code ?? null, String(pay.error_description ?? '').slice(0, 300) || null]);
        }
      } else if (name === 'refund.processed' || name === 'refund.created') {
        const ref = evt.payload?.refund?.entity;
        if (ref?.id && ref?.payment_id) {
          await recordRefund(db, {
            razorpayPaymentId: ref.payment_id, refundId: ref.id, amountPaise: Number(ref.amount),
            status: name === 'refund.processed' ? 'processed' : 'created', revokeOnRefund: config.revokeOnRefund, now,
          });
        }
      }
    } catch (e) {
      log?.error('webhook processing failed', { event: name, err: e?.message });
      throw e; // 500 -> Razorpay retries later
    }
    await db.query(
      `insert into public.webhook_events (id, event, payload) values ($1, $2, $3::jsonb) on conflict (id) do nothing`,
      [eventId, name, raw.toString('utf8')]);
    res.json({ ok: true });
  }));
  return r;
}
