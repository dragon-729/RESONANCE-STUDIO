# Supabase migrations

Applied in filename order, once each, by `backend/src/migrate.js` (`DATABASE_URL=… npm run migrate`) or by the deploy workflow.

| File | Content |
|---|---|
| `0001_schema.sql` | tables: profiles, user_roles, subscriptions, payments, contributions, redeem keys/redemptions, catalog, sessions, user data, settings, audit logs |
| `0002_rls.sql` | Row Level Security on every table (users only see their own rows; writes that matter go through the backend) |
| `0003_storage.sql` | `audio` and `artwork` buckets |
| `0004_settings_seed.sql` | default app settings / feature flags |
| `0005_seed_catalog.sql` | generated from `shared/catalog.json` – do not edit by hand; run `npm run gen-seed` in `backend/` |

Never put the `service_role` key in the Android app or the admin panel.
