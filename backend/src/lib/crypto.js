import crypto from 'node:crypto';

export const hmacHex = (secret, data) => crypto.createHmac('sha256', secret).update(data).digest('hex');

export function safeEqualHex(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string') return false;
  const ba = Buffer.from(a, 'utf8');
  const bb = Buffer.from(b, 'utf8');
  if (ba.length !== bb.length) return false;
  return crypto.timingSafeEqual(ba, bb);
}

// Razorpay checkout signature: HMAC_SHA256(order_id + "|" + payment_id, key_secret)
export function verifyPaymentSignature(orderId, paymentId, signature, keySecret) {
  if (!keySecret || !orderId || !paymentId || !signature) return false;
  return safeEqualHex(hmacHex(keySecret, `${orderId}|${paymentId}`), String(signature));
}

// Razorpay webhook signature: HMAC_SHA256(raw_body, webhook_secret)
export function verifyWebhookSignature(rawBody, signature, webhookSecret) {
  if (!webhookSecret || !signature || !rawBody) return false;
  return safeEqualHex(hmacHex(webhookSecret, rawBody), String(signature));
}

export const sha256 = (s) => crypto.createHash('sha256').update(s).digest('hex');

// ---- Redeem keys: 80 bits of CSPRNG entropy, Crockford base32, e.g. K7QM-3XV9-0ABD-ZT4N
const ALPHABET = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';

export function generateKey(prefix = '') {
  const bytes = crypto.randomBytes(10); // 80 bits -> 16 base32 chars
  let bits = 0n;
  for (const b of bytes) bits = (bits << 8n) | BigInt(b);
  let s = '';
  for (let i = 15; i >= 0; i--) s += ALPHABET[Number((bits >> BigInt(i * 5)) & 31n)];
  const body = s.match(/.{4}/g).join('-');
  return prefix ? `${prefix}-${body}` : body;
}

// Canonical form: upper-case, strip separators, Crockford look-alike mapping.
export function canonicalKey(key) {
  return String(key || '').toUpperCase().replace(/[^A-Z0-9]/g, '').replace(/O/g, '0').replace(/[IL]/g, '1');
}

export const hashKey = (key, pepper) => hmacHex(pepper, canonicalKey(key));
