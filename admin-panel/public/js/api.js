// API client. The access token lives in memory and in sessionStorage (cleared when the tab closes).
const cfg = window.RESONANCE_CONFIG || {};
export const API_BASE = String(cfg.apiBaseUrl || '').replace(/\/+$/, '');
const STORE = 'resonance_admin_session';

export class ApiError extends Error {
  constructor(status, code, message) { super(message); this.status = status; this.code = code; }
}

let session = null;
try { const raw = sessionStorage.getItem(STORE); if (raw) session = JSON.parse(raw); } catch { session = null; }
const listeners = new Set();
export const onSignedOut = (fn) => listeners.add(fn);

function save(s) {
  session = s;
  try { s ? sessionStorage.setItem(STORE, JSON.stringify(s)) : sessionStorage.removeItem(STORE); } catch { /* storage unavailable */ }
}
export const hasSession = () => !!session;
export function signOutLocal(reason) { save(null); listeners.forEach((fn) => fn(reason)); }

async function raw(method, path, body, token) {
  let res;
  try {
    res = await fetch(API_BASE + path, {
      method, headers: { ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}) },
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    throw new ApiError(0, 'network', 'Cannot reach the server. Check your connection and the API URL.');
  }
  const text = await res.text();
  let json = null;
  try { json = text ? JSON.parse(text) : null; } catch { json = null; }
  if (!res.ok) throw new ApiError(res.status, json?.error?.code || 'error', json?.error?.message || `Request failed (${res.status})`);
  return json;
}

let refreshing = null;
async function refresh() {
  if (!session?.refreshToken) throw new ApiError(401, 'unauthorized', 'Session expired');
  refreshing ||= raw('POST', '/v1/auth/refresh', { refreshToken: session.refreshToken })
    .then((r) => { save(r.session); })
    .finally(() => { refreshing = null; });
  return refreshing;
}

export async function request(method, path, body) {
  if (session && session.expiresAt && session.expiresAt - Date.now() / 1000 < 60) {
    try { await refresh(); } catch { signOutLocal('expired'); throw new ApiError(401, 'unauthorized', 'Session expired – please sign in again'); }
  }
  try {
    return await raw(method, path, body, session?.accessToken);
  } catch (e) {
    if (e.status === 401 && session) {
      try { await refresh(); } catch { signOutLocal('expired'); throw e; }
      return raw(method, path, body, session?.accessToken);
    }
    throw e;
  }
}
export const get = (p) => request('GET', p);
export const post = (p, b = {}) => request('POST', p, b);
export const put = (p, b = {}) => request('PUT', p, b);
export const patch = (p, b = {}) => request('PATCH', p, b);
export const del = (p) => request('DELETE', p);
export const qs = (o) => {
  const p = new URLSearchParams();
  for (const [k, v] of Object.entries(o)) if (v !== undefined && v !== null && v !== '') p.set(k, v);
  const s = p.toString();
  return s ? `?${s}` : '';
};

// Signs in and verifies that the account really is an administrator (role comes from the server).
export async function login(email, password) {
  const r = await raw('POST', '/v1/auth/login', { email, password });
  save(r.session);
  let me;
  try { me = await request('GET', '/v1/me'); } catch (e) { save(null); throw e; }
  if (me.role !== 'admin') { save(null); throw new ApiError(403, 'forbidden', 'This account is not an administrator.'); }
  return me;
}
export async function restore() {
  if (!session) return null;
  try {
    const me = await request('GET', '/v1/me');
    return me.role === 'admin' ? me : (save(null), null);
  } catch { save(null); return null; }
}
export function logout() { signOutLocal('logout'); }

// keep the token fresh while the tab is open
setInterval(() => {
  if (session && session.expiresAt - Date.now() / 1000 < 120) refresh().catch(() => signOutLocal('expired'));
}, 30000);

// Direct-to-storage upload through a signed URL created by the backend.
export async function uploadFile(bucket, file) {
  const signed = await post('/v1/admin/uploads/sign', { bucket, filename: file.name, contentType: file.type });
  const form = new FormData();
  form.append('cacheControl', '3600');
  form.append('', file);
  let res;
  try { res = await fetch(signed.uploadUrl, { method: 'PUT', body: form }); } catch { throw new ApiError(0, 'network', 'Upload failed – storage is unreachable'); }
  if (!res.ok) throw new ApiError(res.status, 'upload_failed', `Upload failed (${res.status})`);
  return signed.publicUrl;
}
