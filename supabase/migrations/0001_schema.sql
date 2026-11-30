-- Resonance Studio – core schema (developer: Yogesh)
-- Runs on Supabase Postgres. All money is stored as integer paise.

create or replace function public.set_updated_at() returns trigger
language plpgsql as $$
begin
  new.updated_at = now();
  return new;
end;
$$;

create table if not exists public.profiles (
  id            uuid primary key references auth.users(id) on delete cascade,
  email         text,
  display_name  text,
  premium_until timestamptz,
  settings      jsonb not null default '{}'::jsonb,
  created_at    timestamptz not null default now(),
  updated_at    timestamptz not null default now(),
  last_seen_at  timestamptz
);
create index if not exists profiles_email_idx on public.profiles (lower(email));
create index if not exists profiles_premium_idx on public.profiles (premium_until);
create trigger profiles_updated before update on public.profiles
  for each row execute function public.set_updated_at();

create table if not exists public.user_roles (
  user_id    uuid not null references public.profiles(id) on delete cascade,
  role       text not null check (role in ('admin')),
  granted_by uuid,
  created_at timestamptz not null default now(),
  primary key (user_id, role)
);

create table if not exists public.payments (
  id                  uuid primary key default gen_random_uuid(),
  user_id             uuid references public.profiles(id) on delete set null,
  type                text not null check (type in ('subscription','contribution')),
  status              text not null default 'created'
                      check (status in ('created','paid','failed','cancelled','refunded','partially_refunded')),
  amount_paise        integer not null check (amount_paise > 0),
  currency            text not null default 'INR',
  plan_id             text,
  plan_days           integer,
  razorpay_order_id   text unique,
  razorpay_payment_id text unique,
  razorpay_signature  text,
  message             text,
  failure_code        text,
  failure_description text,
  refunded_paise      integer not null default 0,
  reconciled_at       timestamptz,
  created_at          timestamptz not null default now(),
  paid_at             timestamptz,
  updated_at          timestamptz not null default now()
);
create index if not exists payments_user_idx on public.payments (user_id, created_at desc);
create index if not exists payments_status_idx on public.payments (status, created_at desc);
create trigger payments_updated before update on public.payments
  for each row execute function public.set_updated_at();

create table if not exists public.refunds (
  id                 uuid primary key default gen_random_uuid(),
  payment_id         uuid not null references public.payments(id) on delete cascade,
  razorpay_refund_id text unique,
  amount_paise       integer not null check (amount_paise > 0),
  status             text not null default 'created',
  created_at         timestamptz not null default now()
);
create index if not exists refunds_payment_idx on public.refunds (payment_id);

create table if not exists public.redeem_keys (
  id               uuid primary key default gen_random_uuid(),
  key_hash         text not null unique,
  key_hint         text not null,
  label            text,
  duration_days    integer not null check (duration_days between 1 and 3650),
  max_redemptions  integer not null default 1 check (max_redemptions between 1 and 100000),
  redeemed_count   integer not null default 0,
  expires_at       timestamptz,
  disabled         boolean not null default false,
  created_by       uuid,
  created_at       timestamptz not null default now()
);

create table if not exists public.subscriptions (
  id          uuid primary key default gen_random_uuid(),
  user_id     uuid not null references public.profiles(id) on delete cascade,
  source      text not null check (source in ('payment','redeem','admin')),
  payment_id  uuid references public.payments(id) on delete set null,
  key_id      uuid references public.redeem_keys(id) on delete set null,
  days        integer,
  starts_at   timestamptz not null,
  expires_at  timestamptz not null,
  note        text,
  revoked_at  timestamptz,
  created_at  timestamptz not null default now()
);
create index if not exists subscriptions_user_idx on public.subscriptions (user_id, created_at desc);
create index if not exists subscriptions_payment_idx on public.subscriptions (payment_id);

create table if not exists public.redeem_history (
  id          uuid primary key default gen_random_uuid(),
  key_id      uuid references public.redeem_keys(id) on delete set null,
  key_hint    text not null,
  key_label   text,
  user_id     uuid references public.profiles(id) on delete set null,
  user_email  text,
  days        integer not null,
  redeemed_at timestamptz not null default now(),
  unique (key_id, user_id)
);
create index if not exists redeem_history_key_idx on public.redeem_history (key_id, redeemed_at desc);

create table if not exists public.contributions (
  id           uuid primary key default gen_random_uuid(),
  user_id      uuid references public.profiles(id) on delete set null,
  payment_id   uuid not null unique references public.payments(id) on delete cascade,
  amount_paise integer not null check (amount_paise > 0),
  message      text,
  created_at   timestamptz not null default now()
);
create index if not exists contributions_user_idx on public.contributions (user_id, created_at desc);

create table if not exists public.categories (
  id         text primary key,
  title      text not null,
  sort       integer not null default 0,
  kind       text not null default 'track' check (kind in ('track','soundscape')),
  active     boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create trigger categories_updated before update on public.categories
  for each row execute function public.set_updated_at();

create table if not exists public.audio_tracks (
  id           text primary key,
  title        text not null,
  category     text not null references public.categories(id) on update cascade,
  description  text not null default '',
  band         text,
  duration_sec integer not null default 1800 check (duration_sec > 0),
  premium      boolean not null default true,
  active       boolean not null default true,
  sort         integer not null default 0,
  art          jsonb not null default '["#2A1B5E","#E9A93F"]'::jsonb,
  recipe       jsonb not null default '{}'::jsonb,
  artwork_url  text,
  audio_url    text,
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now()
);
create index if not exists audio_tracks_cat_idx on public.audio_tracks (category, sort);
create trigger audio_tracks_updated before update on public.audio_tracks
  for each row execute function public.set_updated_at();

create table if not exists public.soundscapes (
  id          text primary key,
  title       text not null,
  grp         text not null references public.categories(id) on update cascade,
  description text not null default '',
  premium     boolean not null default true,
  active      boolean not null default true,
  sort        integer not null default 0,
  art         jsonb not null default '["#10271C","#58C7F0"]'::jsonb,
  recipe      jsonb not null default '{}'::jsonb,
  artwork_url text,
  audio_url   text,
  created_at  timestamptz not null default now(),
  updated_at  timestamptz not null default now()
);
create index if not exists soundscapes_grp_idx on public.soundscapes (grp, sort);
create trigger soundscapes_updated before update on public.soundscapes
  for each row execute function public.set_updated_at();

-- user data backup tables (client supplies the id; data is opaque JSON owned by the app)
create table if not exists public.user_presets (
  user_id uuid not null references public.profiles(id) on delete cascade,
  id      text not null,
  data    jsonb not null,
  updated_at timestamptz not null default now(),
  primary key (user_id, id)
);
create table if not exists public.journeys (
  user_id uuid not null references public.profiles(id) on delete cascade,
  id      text not null,
  data    jsonb not null,
  updated_at timestamptz not null default now(),
  primary key (user_id, id)
);
-- playlists = saved mixer environments / playlists
create table if not exists public.playlists (
  user_id uuid not null references public.profiles(id) on delete cascade,
  id      text not null,
  data    jsonb not null,
  updated_at timestamptz not null default now(),
  primary key (user_id, id)
);
create table if not exists public.favourites (
  user_id uuid not null references public.profiles(id) on delete cascade,
  kind    text not null,
  item_id text not null,
  created_at timestamptz not null default now(),
  primary key (user_id, kind, item_id)
);

create table if not exists public.listening_sessions (
  id           uuid primary key,
  user_id      uuid not null references public.profiles(id) on delete cascade,
  started_at   timestamptz not null,
  duration_sec integer not null check (duration_sec between 0 and 86400),
  kind         text not null check (kind in ('track','soundscape','frequency','mix','journey','breathing')),
  ref_id       text,
  category     text,
  frequency_hz numeric(8,2),
  completed    boolean not null default false,
  created_at   timestamptz not null default now()
);
create index if not exists listening_sessions_user_idx on public.listening_sessions (user_id, started_at desc);
create index if not exists listening_sessions_started_idx on public.listening_sessions (started_at);

create table if not exists public.announcements (
  id         uuid primary key default gen_random_uuid(),
  title      text not null,
  body       text not null default '',
  active     boolean not null default true,
  created_at timestamptz not null default now(),
  updated_at timestamptz not null default now()
);
create trigger announcements_updated before update on public.announcements
  for each row execute function public.set_updated_at();

create table if not exists public.app_settings (
  key        text primary key,
  value      jsonb not null,
  updated_at timestamptz not null default now()
);

create table if not exists public.audit_logs (
  id          bigserial primary key,
  actor_id    uuid,
  actor_email text,
  action      text not null,
  target_type text,
  target_id   text,
  details     jsonb not null default '{}'::jsonb,
  ip          text,
  created_at  timestamptz not null default now()
);
create index if not exists audit_logs_created_idx on public.audit_logs (created_at desc);

create table if not exists public.webhook_events (
  id           text primary key,
  event        text not null,
  payload      jsonb not null,
  received_at  timestamptz not null default now()
);
