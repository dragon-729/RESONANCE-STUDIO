# Resonance Studio

A premium Android app for binaural / frequency audio: frequency dial and generator, on-device synthesized audio engine,
music library, soundscapes, mixer, journeys, presets, insights, Razorpay premium plans, and an admin web panel.

**Developer: Yogesh** · GitHub: [dragon-729](https://github.com/dragon-729)

> Resonance Studio is a relaxation and focus tool. It is **not a medical device** and makes no claim to diagnose, treat or
> cure any condition. Do not use while driving or operating machinery. Consult a doctor for health concerns.

## What is in this repository

| Folder | What it is |
|---|---|
| `android/` | The Android app (Kotlin, programmatic Views + custom Canvas, no Android Studio needed – GitHub Actions builds it) |
| `backend/` | Node 22 / Express API: auth proxy, entitlements, Razorpay orders + verification + webhook, redeem keys, admin API |
| `admin-panel/` | Static admin web panel (no runtime dependencies), deployed on Netlify |
| `supabase/` | Postgres migrations (schema, Row Level Security, storage, settings, catalog seed) |
| `shared/catalog.json` | Catalog seed (29 tracks, 17 soundscapes); copied into the app assets and the DB seed |
| `.github/workflows/` | CI/CD: Android build, tag release, keystore creation, backend + admin deploy |
| `render.yaml` | Render blueprint (production from `main`, development from `develop`) |
| `docs/` | `API.md` (contract) and `DEPLOYMENT.md` (step-by-step setup) |

## Plans (fixed, defined server-side)

1 day ₹2 · 3 days ₹10 · 7 days ₹40 · 15 days ₹80 · 1 month ₹99.
"Support the developer" contributions are optional and never grant premium. Admin/developer accounts have unlimited
premium through a server-side role. Redeem keys (generated in the admin panel) grant premium days.

## Quick start (GitHub only – no Android Studio)

1. Create a GitHub repo (e.g. `dragon-729/resonance-studio`) and push this folder to `main`.
2. **Actions → Android build** runs automatically: it runs unit tests and produces `app-debug-apk` and `app-release-apk` artifacts.
3. Follow **[docs/DEPLOYMENT.md](docs/DEPLOYMENT.md)** to set up Supabase, Razorpay, Render, Netlify and the signing secrets.
4. Tag `v1.0.0` → **Android release** workflow publishes a GitHub Release with the APK.

## Security model

- The app never holds Supabase service keys or the Razorpay secret. The backend creates orders, verifies the HMAC signature
  (timing-safe), verifies the webhook, and activates premium exactly once (idempotent).
- Premium entitlement, content URLs and payments are decided by the server. Row Level Security is enabled on all tables.
- Redeem keys are stored only as salted (pepper) SHA-256 hashes; plaintext is shown once at creation; attempts are rate-limited.
- Keystores, passwords and API secrets are never committed (see `.gitignore`); they live in GitHub secrets / Render env vars.

## Verification status (be honest about what has been tested)

Verified in the build environment:
- Backend: 62 automated tests pass against a real Postgres engine (PGlite) including RLS, payments, redeem keys, admin.
- Admin panel: exercised in a real browser (Chromium) under the production CSP, 9 pages, zero console errors.
- Android: all sources type-check with kotlinc 2.0.21 against the Android SDK jar; DSP self-checks pass
  (binaural L/R frequencies, isochronic rate, monaural, soft clip, FFT, click-free glides, all soundscapes audible).

**Not verified here** (no access to these services from the build sandbox):
- The Gradle/AGP build itself (resource linking, manifest merge, Razorpay dependency download) – the first GitHub Actions run does this. If it fails, open the run log; the usual fix is a one-line change.
- Live Supabase, live Razorpay and Render/Netlify deployment.

## Known limitations

- Soundscapes and music are **synthesized on-device approximations**, not studio recordings (no licensing issues, works offline).
- Premium gating of locally synthesized features is enforced in the UI; the server controls entitlements, content URLs and payments.
  A determined user with a modified APK could unlock locally generated tones – server-hosted audio is protected.
- R8/minification is intentionally off for build reliability. The light theme and Hindi translation are partial.
- Render's free plan sleeps when idle – the first request after a pause can take ~30–60 s.

## Licence

© Yogesh. All rights reserved unless you add a licence file.
