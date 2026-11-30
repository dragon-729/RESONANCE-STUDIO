// TEST / SANDBOX ONLY fakes for Supabase Auth and the Razorpay client. Never imported from src/.
import { randomUUID } from 'node:crypto';
import { HttpError, unauthorized } from '../../src/errors.js';
import { hmacHex } from '../../src/lib/crypto.js';

export function createFakeAuth(db) {
  const accounts = new Map(); // email -> { id, password, displayName }
  const access = new Map();   // access token -> id
  const refresh = new Map();  // refresh token -> id
  const byId = new Map();

  const issue = (acc) => {
    const a = `at_${randomUUID()}`; const rt = `rt_${randomUUID()}`;
    access.set(a, acc.id); refresh.set(rt, acc.id);
    return { accessToken: a, refreshToken: rt, expiresAt: Math.floor(Date.now() / 1000) + 3600 };
  };
  const shape = (acc) => ({ id: acc.id, email: acc.email, displayName: acc.displayName ?? null });

  const api = {
    accounts,
    async signUp({ email, password, displayName }) {
      if (accounts.has(email)) throw new HttpError(409, 'conflict', 'An account with this email already exists');
      const id = randomUUID();
      await db.query('insert into auth.users (id, email) values ($1, $2)', [id, email]);
      const acc = { id, email, password, displayName };
      accounts.set(email, acc); byId.set(id, acc);
      return { user: shape(acc), session: issue(acc) };
    },
    async signIn({ email, password }) {
      const acc = accounts.get(email);
      if (!acc || acc.password !== password) throw unauthorized('Incorrect email or password');
      return { user: shape(acc), session: issue(acc) };
    },
    async refresh(token) {
      const id = refresh.get(token);
      if (!id) throw unauthorized('Session expired, please sign in again');
      refresh.delete(token);
      return { session: issue(byId.get(id)) };
    },
    async getUser(token) {
      const id = access.get(token);
      return id && byId.has(id) ? shape(byId.get(id)) : null;
    },
    async deleteUser(id) {
      const acc = byId.get(id);
      if (acc) { accounts.delete(acc.email); byId.delete(id); }
      await db.query('delete from auth.users where id = $1', [id]);
    },
    expire(token) { access.delete(token); },
  };
  return api;
}

export function createFakeRazorpay() {
  let n = 0;
  const orders = new Map();
  const captured = new Map(); // orderId -> [{id,status,amount}]
  const rz = {
    orders: {
      async create({ amount, currency, receipt, notes }) {
        const id = `order_T${String(++n).padStart(6, '0')}`;
        orders.set(id, { id, amount, currency, receipt, notes });
        return { id, amount, currency, receipt, status: 'created', notes };
      },
      async fetchPayments(orderId) { return { items: captured.get(orderId) || [] }; },
    },
    payments: {
      refunds: [],
      async refund(paymentId, { amount }) {
        const refund = { id: `rfnd_T${String(++n).padStart(6, '0')}`, payment_id: paymentId, amount, status: 'processed' };
        rz.payments.refunds.push(refund);
        return refund;
      },
    },
    // test controls
    orders_map: orders,
    capture(orderId, paymentId, amount) {
      const list = captured.get(orderId) || [];
      list.push({ id: paymentId, status: 'captured', amount: amount ?? orders.get(orderId).amount });
      captured.set(orderId, list);
    },
  };
  return rz;
}

export function createFakeStorage() {
  return {
    async createSignedUploadUrl(bucket, path) {
      return { uploadUrl: `https://storage.example.test/upload/sign/${bucket}/${path}?token=t`, path, publicUrl: `https://storage.example.test/public/${bucket}/${path}` };
    },
  };
}

export const signCheckout = (keySecret, orderId, paymentId) => hmacHex(keySecret, `${orderId}|${paymentId}`);
