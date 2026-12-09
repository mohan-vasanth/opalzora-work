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

-- R6-07 (check) + prerequisite for R6-09: fail unless migration 1 ran and the role has
-- exactly the attributes supabase/README.md Step 1 asks for. A role with any elevated
-- attribute, or membership in another role, must be fixed before this migration proceeds.
do $$
declare
  r record;
begin
  if to_regclass('liveview.profiles') is null then
    raise exception 'Apply migration 1 first: liveview.profiles not found.';
  end if;
  select rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls, rolinherit
    into r from pg_roles where rolname = 'liveview_app';
  if not found then
    raise exception 'Role liveview_app does not exist. Create it first (see supabase/README.md).';
  end if;
  if r.rolsuper or r.rolcreatedb or r.rolcreaterole or r.rolreplication or r.rolbypassrls or r.rolinherit then
    raise exception 'Role liveview_app has an unexpected attribute (expected: nosuperuser nocreatedb '
      'nocreaterole noreplication nobypassrls noinherit). Fix the role before applying (R6-07).';
  end if;
  if exists (
    select 1 from pg_auth_members m
    where m.member = (select oid from pg_roles where rolname = 'liveview_app')
  ) then
    raise exception 'Role liveview_app must not be a member of any other role (R6-07).';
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

-- R6-02: fail instead of silently reusing a bucket id that already exists (it could already be
-- public, or hold data from another application).
do $$
begin
  if exists (select 1 from storage.buckets where id in ('project-photos', 'inspection-photos', 'report-attachments')) then
    raise exception 'A bucket named project-photos, inspection-photos or report-attachments already exists. '
      'Aborting (R6-02): inspect it (in particular whether it is public) before applying this migration.';
  end if;
end $$;

-- private storage buckets (see the restrictive policy below for storage.objects)
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('project-photos',     'project-photos',     false, 10485760, array['image/jpeg', 'image/png', 'image/webp']),
  ('inspection-photos',  'inspection-photos',  false, 10485760, array['image/jpeg', 'image/png', 'image/webp']),
  ('report-attachments', 'report-attachments', false, 20971520, array['application/pdf', 'image/jpeg', 'image/png']);

-- R6-03: even though no permissive policy is created here for anon/authenticated, a policy
-- already present on storage.objects from before this migration (e.g. "to authenticated using
-- (true)") would still expose these three buckets to any signed-in Supabase user holding the
-- publishable key. A RESTRICTIVE policy is ANDed with every other policy, so it narrows access
-- regardless of what already exists, without touching other buckets' policies.
do $$
begin
  if exists (select 1 from pg_roles where rolname = 'anon') or exists (select 1 from pg_roles where rolname = 'authenticated') then
    execute format(
      'create policy liveview_private_buckets on storage.objects as restrictive for all to %s '
      'using (bucket_id not in (''project-photos'', ''inspection-photos'', ''report-attachments'')) '
      'with check (bucket_id not in (''project-photos'', ''inspection-photos'', ''report-attachments''))',
      case
        when exists (select 1 from pg_roles where rolname = 'anon') and exists (select 1 from pg_roles where rolname = 'authenticated')
          then 'anon, authenticated'
        when exists (select 1 from pg_roles where rolname = 'anon') then 'anon'
        else 'authenticated'
      end
    );
  end if;
end $$;

commit;
