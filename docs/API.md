# Resonance Studio – API contract (v1)

Single source of truth shared by the Android app, the admin panel and the backend.
Base URL: `https://<backend-host>`; all JSON endpoints live under `/v1`.
All request/response bodies are JSON (`Content-Type: application/json`) except the Razorpay webhook (raw body).
Authenticated endpoints need `Authorization: Bearer <accessToken>` (a Supabase Auth access token).
Money is always **integer paise** in the API (`amountPaise`); the UI shows rupees (÷100).
Timestamps are ISO-8601 UTC strings. IDs are UUID strings unless stated.

## Error format
Every non-2xx response: `{ "error": { "code": "string_code", "message": "Human readable" } }`
Codes: `bad_request` 400, `unauthorized` 401, `forbidden` 403, `not_found` 404, `conflict` 409, `rate_limited` 429,
`maintenance` 503, `server_error` 500, `payment_failed` 402, `invalid_key` 400 (wrong/expired/disabled/used-up redeem key – message is generic).

## Health
`GET /health` → `{ "status":"ok", "env":"production|development", "version":"1.0.0", "time":"…", "db":"ok" }` (503 + `"db":"down"` if DB unreachable). No auth.

## Auth (proxy to Supabase Auth; the app never holds Supabase keys)
- `POST /v1/auth/signup` `{ email, password(min 8), displayName? }` → 201 `{ user:{id,email,displayName}, session }`
- `POST /v1/auth/login` `{ email, password }` → `{ user, session }`
- `POST /v1/auth/refresh` `{ refreshToken }` → `{ session }`
- `session` = `{ accessToken, refreshToken, expiresAt }` (expiresAt = epoch seconds)
Rate limited (10/min per IP).

## Config (public, optional auth)
`GET /v1/config` →
```json
{
  "maintenance": false, "maintenanceMessage": "",
  "minAppVersionCode": 1,
  "features": { "mixer": true, "journeys": true, "insights": true, "contributions": true, "redeem": true, "downloads": true },
  "freeLimits": { "freeBands": ["delta","alpha"], "maxCustomPresets": 3, "freePrecisionHz": 0.5, "premiumPrecisionHz": 0.01,
                  "mixerPremiumOnly": true, "customJourneysPremiumOnly": true, "advancedInsightsPremiumOnly": true },
  "plans": [ { "id":"d1","label":"1 Day","days":1,"amountPaise":200 }, { "id":"d3","label":"3 Days","days":3,"amountPaise":1000 },
             { "id":"d7","label":"7 Days","days":7,"amountPaise":4000 }, { "id":"d15","label":"15 Days","days":15,"amountPaise":8000 },
             { "id":"d30","label":"1 Month","days":30,"amountPaise":9900 } ],
  "contribution": { "suggestedInr":[5,10,20,50,100,200], "minInr":1, "maxInr":50000 },
  "announcements": [ { "id":"uuid","title":"…","body":"…","createdAt":"…" } ]
}
```
Plan prices are FINAL and fixed: 1 day ₹2, 3 days ₹10, 7 days ₹40, 15 days ₹80, 1 month (30 days) ₹99. Plans are defined in backend code (not editable by clients).

## Catalog (public, optional auth)
`GET /v1/catalog` → `{ categories:[{id,title,sort,kind?}], tracks:[Track], soundscapes:[Soundscape], updatedAt }`
Track: `{ id(slug), title, category, description, band, durationSec, premium, art:[hex,hex], recipe:{…}, artworkUrl?, audioUrl? , locked }`
Soundscape: `{ id(slug), title, group, description, premium, art:[hex,hex], recipe:{…}, artworkUrl?, audioUrl?, locked }`
`recipe` is opaque JSON stored in DB (see `shared/catalog.json`); the app synthesises audio from it.
`locked` = `premium && !userIsPremium`. `audioUrl` is omitted when locked. Only `active` rows are returned.
`shared/catalog.json` is the seed for the DB (idempotent seed: insert missing ids, never overwrite admin edits).

## Me
- `GET /v1/me` → `{ id,email,displayName,role:"user|admin", isPremium, unlimited, premiumExpiresAt|null, remainingSeconds|null, serverTime, entitlements:{ bands:["delta",…]|"all", precisionHz, maxCustomPresets|null, mixer, customJourneys, advancedInsights } }`
  - `isPremium` = admin role OR an active subscription. `unlimited` = admin. `remainingSeconds` null for admin/free.
  - Also reconciles this user's pending Razorpay orders with Razorpay (restore membership).
- `PATCH /v1/me` `{ displayName }`
- `DELETE /v1/me` → 204 (deletes account + all data; payment records are anonymised, not deleted)
- `GET /v1/me/data` → `{ presets:[…], journeys:[…], mixes:[…], favourites:[{kind,itemId}], settings:{…}, updatedAt }`
- `PUT /v1/me/data` same shape → replaces user backup (presets/journeys/mixes max 200 each, JSON ≤ 64 KB each). Free users: presets limited by `maxCustomPresets`, journeys/mixes premium-only (server trims/rejects with 403 `forbidden`).
- `POST /v1/sessions` `{ sessions:[{ id(client uuid), startedAt, durationSec, kind:"track|soundscape|frequency|mix|journey|breathing", refId?, category?, frequencyHz?, completed }] }` ≤200 per call, upsert by id → `{ saved:n }`
- `GET /v1/sessions?limit=200` → `{ sessions:[…] }`;  `DELETE /v1/sessions` → 204 (deletes all of the user's history)

## Payments (Razorpay) – premium subscription
- `POST /v1/payments/order` `{ planId }` → `{ orderId, paymentId(uuid of our record), amountPaise, currency:"INR", keyId, planId, label }`
  Creates a Razorpay order server-side and a `payments` row (`status:"created"`, `type:"subscription"`).
- `POST /v1/payments/verify` `{ razorpay_order_id, razorpay_payment_id, razorpay_signature }` → `{ status:"paid", me:{…}, subscription:{startsAt,expiresAt} }`
  Server verifies HMAC-SHA256(order_id|payment_id, KEY_SECRET) with timing-safe compare. Invalid → 400 `payment_failed`. Idempotent: verifying twice (or webhook + verify) activates ONCE.
- `POST /v1/payments/failed` `{ razorpay_order_id, code?, description?, cancelled?:bool }` → `{ status:"failed|cancelled" }` (only moves `created`→`failed|cancelled`; never touches `paid`).
- `GET /v1/payments/history` → `{ payments:[{id,type,status,amountPaise,currency,planId,razorpayOrderId,razorpayPaymentId,createdAt,paidAt}], subscriptions:[{id,source:"payment|redeem|admin",days,startsAt,expiresAt,createdAt}] }`
- Extending: new expiry = max(now, current active expiry) + plan days. A subscription row is written per activation; `profiles.premium_until` mirrors the latest expiry.

## Contributions – “Support the developer” (never grants premium)
- `POST /v1/contributions/order` `{ amountInr (int 1..50000), message? (≤280 chars) }` → same shape as payments/order (planId null)
- `POST /v1/contributions/verify` / `POST /v1/contributions/failed` → same as above, response `{ status:"paid", contribution:{id,amountPaise,createdAt} }`
- `GET /v1/contributions/history` → `{ contributions:[{id,amountPaise,message,status,createdAt}] }`
Contributions live in `payments` with `type:"contribution"` (+ message), mirrored in `contributions` table on success.

## Webhook
`POST /v1/webhooks/razorpay` (raw body, header `X-Razorpay-Signature`, secret `RAZORPAY_WEBHOOK_SECRET`). Handles `payment.captured`, `order.paid`, `payment.failed`, `refund.processed`/`refund.created`. Bad signature → 400. Always idempotent (dedupe on `razorpay_event_id`/payment id). Refund of a subscription payment records a refund row and (configurable, default on) revokes the days granted by that payment.

## Redeem keys
`POST /v1/redeem` `{ key }` → `{ me:{…}, subscription:{…} }` ; key format `XXXX-XXXX-XXXX-XXXX` (Crockford base32, 80 bits random, optional prefix). Stored as SHA-256 (with server pepper `KEY_PEPPER`) – plaintext shown once at creation.
Rate limit: 8 attempts / 10 min per user+IP, then 429. A user cannot redeem the same key twice. Each redemption is recorded; `max_redemptions`, `expires_at`, `disabled` enforced atomically (row lock).

## Admin (`/v1/admin/*`, role `admin` verified server-side from `user_roles`, every mutation → `audit_logs`)
- `GET /admin/stats` → `{ users:{total,active30d,premium,free,expired,admins}, revenue:{totalPaise,subscriptionPaise,contributionPaise,refundedPaise}, payments:{paid,failed,pending,refunded}, keys:{total,active,redemptions}, listening:{totalSeconds,sessions}, series:{ days:[ "YYYY-MM-DD" ], signups:[n], revenuePaise:[n], listeningMinutes:[n] } }` (last 30 days)
- `GET /admin/users?search=&filter=all|premium|free|expired|admin&page=1&pageSize=25` → `{ users:[{id,email,displayName,role,isPremium,premiumUntil,createdAt,lastSeenAt}], total, page, pageSize }`
- `GET /admin/users/:id` → `{ user, subscriptions:[…], payments:[…], redemptions:[…], sessionsSummary:{count,totalSeconds} }`
- `POST /admin/users/:id/premium` `{ action:"activate|extend|revoke|set_expiry", days?, expiresAt? }`
- `POST /admin/users/:id/role` `{ role:"admin|user" }` (cannot demote the last admin)
- `GET /admin/keys?page=` ; `POST /admin/keys` `{ durationDays(1..3650), count(1..500), maxRedemptions(1..100000, default 1), expiresAt?, label?, prefix?(≤6 A-Z0-9) }` → `{ keys:[{id,key,durationDays,maxRedemptions,expiresAt}] }` (plaintext only here)
  `PATCH /admin/keys/:id` `{ disabled?, label?, expiresAt?, maxRedemptions? }`; `DELETE /admin/keys/:id`; `GET /admin/keys/:id/redemptions`; `GET /admin/redemptions?page=`
- `GET /admin/payments?type=subscription|contribution&status=&search=&page=` → rows + `{ total, page, pageSize, totals }` ; `POST /admin/payments/:id/refund` `{ amountPaise? }` (calls Razorpay refund API)
- Content: `GET/POST /admin/tracks`, `PUT/DELETE /admin/tracks/:id`; same for `/admin/soundscapes`, `/admin/categories`, `/admin/announcements`; `POST /admin/uploads/sign` `{ bucket:"audio|artwork", filename, contentType }` → `{ uploadUrl, path, publicUrl }` (Supabase Storage signed upload URL)
- `GET /admin/settings` / `PUT /admin/settings` → `{ maintenance, maintenanceMessage, minAppVersionCode, features:{…}, freeLimits:{…} }`
- `GET /admin/audit?page=`

## Environment variables (backend)
`NODE_ENV, APP_ENV(development|production), PORT, DATABASE_URL, SUPABASE_URL, SUPABASE_ANON_KEY, SUPABASE_SERVICE_ROLE_KEY, RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET, RAZORPAY_WEBHOOK_SECRET, KEY_PEPPER, ADMIN_EMAILS(comma list, bootstrap only while no admin exists), CORS_ORIGINS(comma list), SENTRY_DSN(optional), REVOKE_ON_REFUND(default true), STORAGE_BUCKET_AUDIO, STORAGE_BUCKET_ARTWORK`
