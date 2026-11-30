# Resonance Studio admin panel

Static site (HTML + ES modules + CSS, no runtime dependencies). Developer: Yogesh.

```bash
API_BASE_URL=http://127.0.0.1:8787 node build.mjs   # writes public/config.js
node serve.mjs                                       # serves ./public on :5173
```

Netlify uses `netlify.toml` (security headers + strict CSP, per-context `API_BASE_URL`). Signing in uses the backend's auth
proxy; only users whose server-side role is `admin` can enter. The panel holds no secrets – only the public API URL.
Pages: Dashboard, Users, Redeem keys, Payments, Contributions, Content, Announcements, Settings, Audit log.
