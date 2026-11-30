-- Public-read storage buckets for audio and artwork. Uploads happen only through signed upload URLs
-- created by the backend (service role) for admins.
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('audio',   'audio',   true, 104857600, array['audio/mpeg','audio/mp4','audio/aac','audio/ogg','audio/wav','audio/x-wav','audio/flac','audio/webm']),
  ('artwork', 'artwork', true, 10485760,  array['image/png','image/jpeg','image/webp'])
on conflict (id) do update set public = excluded.public,
  file_size_limit = excluded.file_size_limit, allowed_mime_types = excluded.allowed_mime_types;
