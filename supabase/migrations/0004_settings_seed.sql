insert into public.app_settings (key, value) values
  ('maintenance',        'false'::jsonb),
  ('maintenanceMessage', '"Resonance Studio is under maintenance. Please try again shortly."'::jsonb),
  ('minAppVersionCode',  '1'::jsonb),
  ('features', '{"mixer":true,"journeys":true,"insights":true,"contributions":true,"redeem":true,"downloads":true}'::jsonb),
  ('freeLimits', '{"freeBands":["delta","alpha"],"maxCustomPresets":3,"freePrecisionHz":0.5,"premiumPrecisionHz":0.01,"mixerPremiumOnly":true,"customJourneysPremiumOnly":true,"advancedInsightsPremiumOnly":true}'::jsonb)
on conflict (key) do nothing;
