-- TEST / LOCAL DATA ONLY — never applied to Supabase. Every name says "(test)".
-- Passwords live in the local fake identity provider (FakeSupabaseAuth), not here.

insert into auth.users (id, email) values
  ('00000000-0000-4000-8000-000000000001', 'admin@opalzora.test'),
  ('00000000-0000-4000-8000-000000000002', 'customer.a@opalzora.test'),
  ('00000000-0000-4000-8000-000000000003', 'customer.b@opalzora.test'),
  ('00000000-0000-4000-8000-000000000004', 'new.customer@opalzora.test'),
  ('00000000-0000-4000-8000-000000000005', 'inactive@opalzora.test'),
  ('00000000-0000-4000-8000-000000000006', 'noprofile@opalzora.test');

insert into liveview.profiles (id, full_name, email, role, is_active, must_change_password) values
  ('00000000-0000-4000-8000-000000000001', 'Opalzora Admin (test)', 'admin@opalzora.test',        'ADMIN',    true,  false),
  ('00000000-0000-4000-8000-000000000002', 'Customer A (test)',     'customer.a@opalzora.test',   'CUSTOMER', true,  false),
  ('00000000-0000-4000-8000-000000000003', 'Customer B (test)',     'customer.b@opalzora.test',   'CUSTOMER', true,  false),
  ('00000000-0000-4000-8000-000000000004', 'New Customer (test)',   'new.customer@opalzora.test', 'CUSTOMER', true,  true),
  ('00000000-0000-4000-8000-000000000005', 'Inactive Customer (test)', 'inactive@opalzora.test',  'CUSTOMER', false, false);
-- noprofile@opalzora.test intentionally has an auth account but no liveview profile.

insert into liveview.projects (id, customer_id, project_name, project_location, project_type, built_up_area_sqft,
                               start_date, expected_completion_date, progress_percentage, status) values
  ('10000000-0000-4000-8000-00000000000a', '00000000-0000-4000-8000-000000000002', 'A Residence (test)', 'Tiruchirappalli (test)',
   'Residential · G+1', 1850, '2026-10-18', '2027-07-30', 24, 'ACTIVE'),
  ('10000000-0000-4000-8000-00000000000b', '00000000-0000-4000-8000-000000000002', 'A Villa (test)', 'Srirangam (test)',
   null, null, null, null, 0, 'PLANNED'),
  ('10000000-0000-4000-8000-00000000000c', '00000000-0000-4000-8000-000000000003', 'B House (test)', 'Lalgudi (test)',
   'Residential · G+2', 2400, '2026-09-01', '2027-06-30', 41, 'ACTIVE');

insert into liveview.project_stages (project_id, name, position, status, started_on, completed_on) values
  ('10000000-0000-4000-8000-00000000000a', 'Foundation',          1, 'COMPLETED',   '2026-10-18', '2026-11-27'),
  ('10000000-0000-4000-8000-00000000000a', 'Plinth & floor base', 2, 'IN_PROGRESS', '2026-11-28', null),
  ('10000000-0000-4000-8000-00000000000a', 'Super structure',     3, 'UPCOMING',    null, null),
  ('10000000-0000-4000-8000-00000000000a', 'RCC frame',           4, 'UPCOMING',    null, null),
  ('10000000-0000-4000-8000-00000000000a', 'Plastering',          5, 'UPCOMING',    null, null),
  ('10000000-0000-4000-8000-00000000000c', 'Foundation',          1, 'COMPLETED',   '2026-09-01', '2026-10-10'),
  ('10000000-0000-4000-8000-00000000000c', 'Plinth & floor base', 2, 'COMPLETED',   '2026-10-11', '2026-11-05'),
  ('10000000-0000-4000-8000-00000000000c', 'Super structure',     3, 'IN_PROGRESS', '2026-11-06', null);

insert into liveview.daily_reports (project_id, report_date, work_completed, progress_percentage, next_day_plan) values
  ('10000000-0000-4000-8000-00000000000a', '2026-11-30', array['Plinth masonry started'], 20, array['Continue plinth masonry']),
  ('10000000-0000-4000-8000-00000000000a', '2026-12-01', array['Plinth masonry completed'], 24, array['Bituminous coating']),
  ('10000000-0000-4000-8000-00000000000c', '2026-12-01', array['Ground floor walls'], 41, array['Lintel shuttering']);

insert into liveview.project_photos (project_id, storage_path, caption, photo_date, taken_at, content_type, size_bytes) values
  ('10000000-0000-4000-8000-00000000000a', 'projects/a/photos/2026-12-01/1.jpg', 'Plinth masonry (test)', '2026-12-01', '10:15', 'image/jpeg', 1000),
  ('10000000-0000-4000-8000-00000000000a', 'projects/a/photos/2026-12-01/2.jpg', 'Bricks at site (test)', '2026-12-01', '12:40', 'image/jpeg', 1000);

insert into liveview.inspections (project_id, stage, status, inspection_date, inspected_by, remarks) values
  ('10000000-0000-4000-8000-00000000000a', 'FOUNDATION', 'COMPLETED', '2026-11-20', 'Site engineer (test)', 'Footings ready (test)'),
  ('10000000-0000-4000-8000-00000000000a', 'PLUMBING', 'UPCOMING', null, null, null);

insert into liveview.app_settings (key, value) values
  ('company_contact', '{"phone": "93630 55707", "address": "2nd floor, KN Nest, Lalgudi Road, No.1 Tollgate, Tiruchirappalli 621216"}');
