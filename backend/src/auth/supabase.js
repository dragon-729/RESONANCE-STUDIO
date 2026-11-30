// Production adapters for Supabase Auth (GoTrue) and Supabase Storage using plain fetch.
// The anon key is used for end-user flows, the service-role key only for admin operations.
import { HttpError, unauthorized } from '../errors.js';

async function call(url, init, timeoutMs = 10000) {
  const ctrl = new AbortController();
  const t = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, { ...init, signal: ctrl.signal });
    const text = await res.text();
    let body = null;
    try { body = text ? JSON.parse(text) : null; } catch { body = { raw: text }; }
    return { status: res.status, ok: res.ok, body };
  } catch (e) {
    throw new HttpError(502, 'server_error', 'Authentication service is unreachable');
  } finally {
    clearTimeout(t);
  }
}

const shapeSession = (b) => ({
  accessToken: b.access_token,
  refreshToken: b.refresh_token,
  expiresAt: b.expires_at ?? Math.floor(Date.now() / 1000) + (b.expires_in ?? 3600),
});
const shapeUser = (u) => ({
  id: u.id, email: u.email, displayName: u.user_metadata?.display_name ?? null,
});

export function createSupabaseAuth({ url, anonKey, serviceKey, cacheMs = 30000 }) {
  const base = `${url}/auth/v1`;
  const anon = { apikey: anonKey, 'Content-Type': 'application/json' };
  const service = { apikey: serviceKey, Authorization: `Bearer ${serviceKey}`, 'Content-Type': 'application/json' };
  const cache = new Map(); // token -> {user, until}

  async function signIn({ email, password }) {
    const r = await call(`${base}/token?grant_type=password`, { method: 'POST', headers: anon, body: JSON.stringify({ email, password }) });
    if (!r.ok) {
      if (r.status === 400 || r.status === 401 || r.status === 422) throw unauthorized('Incorrect email or password');
      throw new HttpError(502, 'server_error', 'Authentication service error');
    }
    return { user: shapeUser(r.body.user), session: shapeSession(r.body) };
  }

  return {
    signIn,
    async signUp({ email, password, displayName }) {
      // admin create-user with email_confirm so no SMTP setup is needed; then a normal sign-in
      const r = await call(`${base}/admin/users`, {
        method: 'POST', headers: service,
        body: JSON.stringify({ email, password, email_confirm: true, user_metadata: { display_name: displayName ?? null } }),
      });
      if (!r.ok) {
        const msg = String(r.body?.msg || r.body?.message || r.body?.error_code || '');
        if (r.status === 422 && /exist|registered/i.test(msg)) throw new HttpError(409, 'conflict', 'An account with this email already exists');
        if (r.status === 422) throw new HttpError(400, 'bad_request', r.body?.msg || 'Invalid email or password');
        throw new HttpError(502, 'server_error', 'Authentication service error');
      }
      return signIn({ email, password });
    },
    async refresh(refreshToken) {
      const r = await call(`${base}/token?grant_type=refresh_token`, { method: 'POST', headers: anon, body: JSON.stringify({ refresh_token: refreshToken }) });
      if (!r.ok) throw unauthorized('Session expired, please sign in again');
      return { session: shapeSession(r.body) };
    },
    async getUser(token) {
      const hit = cache.get(token);
      if (hit && hit.until > Date.now()) return hit.user;
      const r = await call(`${base}/user`, { headers: { apikey: anonKey, Authorization: `Bearer ${token}` } });
      if (r.status === 401 || r.status === 403) { cache.delete(token); return null; }
      if (!r.ok) throw new HttpError(502, 'server_error', 'Authentication service error');
      const user = shapeUser(r.body);
      if (cache.size > 5000) cache.clear();
      cache.set(token, { user, until: Date.now() + cacheMs });
      return user;
    },
    async deleteUser(id) {
      const r = await call(`${base}/admin/users/${encodeURIComponent(id)}`, { method: 'DELETE', headers: service });
      if (!r.ok && r.status !== 404) throw new HttpError(502, 'server_error', 'Could not delete the auth user');
    },
  };
}

export function createSupabaseStorage({ url, serviceKey }) {
  return {
    async createSignedUploadUrl(bucket, path) {
      const enc = path.split('/').map(encodeURIComponent).join('/');
      const r = await call(`${url}/storage/v1/object/upload/sign/${bucket}/${enc}`, {
        method: 'POST',
        headers: { apikey: serviceKey, Authorization: `Bearer ${serviceKey}`, 'Content-Type': 'application/json' },
        body: '{}',
      });
      if (!r.ok || !r.body?.url) throw new HttpError(502, 'server_error', 'Could not create an upload URL');
      const rel = String(r.body.url).startsWith('http') ? r.body.url : `${url}/storage/v1${r.body.url}`;
      return {
        uploadUrl: rel,
        path,
        publicUrl: `${url}/storage/v1/object/public/${bucket}/${enc}`,
      };
    },
  };
}
