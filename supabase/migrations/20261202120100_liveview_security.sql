-- =====================================================================================
-- Opalzora Live View — migration 2 of 2: access control (grants, RLS) and private buckets
--
-- STATUS: FOR REVIEW. NOT APPLIED TO SUPABASE.
-- Prerequisite (done once, out of band, NOT in this file because it contains a password):
--     create role liveview_app login password '<strong password from your secret store>' noinherit;
-- See supabase/README.md.
--
-- Model:
--   * anon / authenticated (Supabase's browser roles) get NOTHING in the liveview schema.
--     Even with a leaked publishable/anon key, PostgREST cannot read or write app data.
--   * The Spring Boot backend connects as liveview_app (least privilege, not `postgres`).
--   * RLS is enabled on every liveview table; the only policy allows liveview_app.
--   * audit_logs: liveview_app may insert and read, never update or delete.
--   * Storage buckets are private and get no client policies (backend uses the secret key).
-- =====================================================================================

begin;

do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'liveview_app') then
    raise exception 'Role liveview_app does not exist. Create it first (see supabase/README.md).';
  end if;
end $$;

-- nobody but the backend role may use the schema
revoke all on schema liveview from public;
do $$
begin
  if exists (select 1 from pg_roles where rolname = 'anon') then
    execute 'revoke all on schema liveview from anon';
    execute 'revoke all on all tables in schema liveview from anon';
    execute 'revoke all on all sequences in schema liveview from anon';
    execute 'revoke all on all functions in schema liveview from anon';
  end if;
  if exists (select 1 from pg_roles where rolname = 'authenticated') then
    execute 'revoke all on schema liveview from authenticated';
    execute 'revoke all on all tables in schema liveview from authenticated';
    execute 'revoke all on all sequences in schema liveview from authenticated';
    execute 'revoke all on all functions in schema liveview from authenticated';
  end if;
end $$;
revoke all on all functions in schema liveview from public;

grant usage on schema liveview to liveview_app;
grant select, insert, update, delete on all tables in schema liveview to liveview_app;
grant usage, select on all sequences in schema liveview to liveview_app;
revoke update, delete, truncate on liveview.audit_logs from liveview_app;
revoke truncate on all tables in schema liveview from liveview_app;

-- row level security on every table; only the backend role has a policy
do $$
declare t text;
begin
  for t in select tablename from pg_tables where schemaname = 'liveview' loop
    execute format('alter table liveview.%I enable row level security', t);
    execute format('create policy %I on liveview.%I for all to liveview_app using (true) with check (true)', t || '_backend_only', t);
  end loop;
end $$;

-- private storage buckets (no storage.objects policies are created for anon/authenticated)
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('project-photos',     'project-photos',     false, 10485760, array['image/jpeg', 'image/png', 'image/webp']),
  ('inspection-photos',  'inspection-photos',  false, 10485760, array['image/jpeg', 'image/png', 'image/webp']),
  ('report-attachments', 'report-attachments', false, 20971520, array['application/pdf', 'image/jpeg', 'image/png'])
on conflict (id) do nothing;

commit;
