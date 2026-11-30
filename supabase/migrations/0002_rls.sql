-- Row Level Security. The backend connects with a privileged role (bypasses RLS);
-- these policies protect the tables if anyone talks to PostgREST with the public anon key.

alter table public.profiles           enable row level security;
alter table public.user_roles         enable row level security;
alter table public.payments           enable row level security;
alter table public.refunds            enable row level security;
alter table public.redeem_keys        enable row level security;
alter table public.subscriptions      enable row level security;
alter table public.redeem_history     enable row level security;
alter table public.contributions      enable row level security;
alter table public.categories         enable row level security;
alter table public.audio_tracks       enable row level security;
alter table public.soundscapes        enable row level security;
alter table public.user_presets       enable row level security;
alter table public.journeys           enable row level security;
alter table public.playlists          enable row level security;
alter table public.favourites         enable row level security;
alter table public.listening_sessions enable row level security;
alter table public.announcements      enable row level security;
alter table public.app_settings       enable row level security;
alter table public.audit_logs         enable row level security;
alter table public.webhook_events     enable row level security;

-- start from zero privileges for client roles, then grant the minimum
revoke all on all tables in schema public from anon, authenticated;
revoke all on all sequences in schema public from anon, authenticated;
grant usage on schema public to anon, authenticated, service_role;
grant all on all tables in schema public to service_role;
grant all on all sequences in schema public to service_role;

-- profiles: read own; update only display_name/settings of own row (premium_until is never client-writable)
grant select on public.profiles to authenticated;
grant update (display_name, settings) on public.profiles to authenticated;
create policy profiles_select_own on public.profiles for select to authenticated using (id = auth.uid());
create policy profiles_update_own on public.profiles for update to authenticated
  using (id = auth.uid()) with check (id = auth.uid());

-- roles / money / keys: read-only for the owner, never writable by clients
grant select on public.user_roles to authenticated;
create policy user_roles_select_own on public.user_roles for select to authenticated using (user_id = auth.uid());

grant select on public.payments to authenticated;
create policy payments_select_own on public.payments for select to authenticated using (user_id = auth.uid());

grant select on public.subscriptions to authenticated;
create policy subscriptions_select_own on public.subscriptions for select to authenticated using (user_id = auth.uid());

grant select on public.contributions to authenticated;
create policy contributions_select_own on public.contributions for select to authenticated using (user_id = auth.uid());

grant select on public.redeem_history to authenticated;
create policy redeem_history_select_own on public.redeem_history for select to authenticated using (user_id = auth.uid());
-- refunds, redeem_keys, audit_logs, webhook_events: no policies, no grants => service role only

-- public catalog (active rows). audio_url is NOT readable by clients: the API hands it out only to entitled users.
grant select (id, title, sort, kind, active) on public.categories to anon, authenticated;
create policy categories_public_read on public.categories for select to anon, authenticated using (active);

grant select (id, title, category, description, band, duration_sec, premium, active, sort, art, recipe, artwork_url, updated_at)
  on public.audio_tracks to anon, authenticated;
create policy tracks_public_read on public.audio_tracks for select to anon, authenticated using (active);

grant select (id, title, grp, description, premium, active, sort, art, recipe, artwork_url, updated_at)
  on public.soundscapes to anon, authenticated;
create policy soundscapes_public_read on public.soundscapes for select to anon, authenticated using (active);

grant select (id, title, body, active, created_at) on public.announcements to anon, authenticated;
create policy announcements_public_read on public.announcements for select to anon, authenticated using (active);

grant select on public.app_settings to anon, authenticated;
create policy app_settings_public_read on public.app_settings for select to anon, authenticated using (true);

-- user data: presets / journeys / mixes are written through the backend (premium limits are enforced there)
grant select on public.user_presets to authenticated;
create policy user_presets_select_own on public.user_presets for select to authenticated using (user_id = auth.uid());
grant select on public.journeys to authenticated;
create policy journeys_select_own on public.journeys for select to authenticated using (user_id = auth.uid());
grant select on public.playlists to authenticated;
create policy playlists_select_own on public.playlists for select to authenticated using (user_id = auth.uid());

-- favourites and listening history have no premium limits: owners have full access
grant select, insert, update, delete on public.favourites to authenticated;
create policy favourites_own on public.favourites for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
grant select, insert, update, delete on public.listening_sessions to authenticated;
create policy sessions_own on public.listening_sessions for all to authenticated
  using (user_id = auth.uid()) with check (user_id = auth.uid());
