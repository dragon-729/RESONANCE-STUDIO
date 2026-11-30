# Resonance Studio backend

Node 22 · Express · Supabase Postgres · Razorpay. Developer: Yogesh. Full contract: [`../docs/API.md`](../docs/API.md).

```bash
npm ci
npm test                 # 62 tests, real Postgres engine (PGlite) – no external services needed
npm run dev:sandbox      # local fake auth + fake Razorpay on :8787 (refuses to run in production)
                         #   admin login: admin@example.test / password123
cp .env.example .env     # real run: fill values, then:
DATABASE_URL=... npm run migrate
npm start
```

- `src/app.js` builds the app from injected dependencies (`createApp({db, auth, razorpay, storage, config})`) – this is what makes it testable.
- Plans and prices live in `src/lib/plans.js` (₹2 / ₹10 / ₹40 / ₹80 / ₹99); clients can never set a price.
- `npm run gen-seed` regenerates `supabase/migrations/0005_seed_catalog.sql` from `shared/catalog.json` (CI fails if it is stale).
- Secrets come only from environment variables. Never commit `.env`.
