-- TEST ONLY. Minimal stand-in for the Supabase-managed objects the liveview migrations depend on,
-- so the real migration files can be applied to a throwaway local PostgreSQL.
create role anon nologin;
create role authenticated nologin;
create role service_role nologin;
create role liveview_app login password 'liveview_app_local_test_only' noinherit;

create schema auth;
create table auth.users (id uuid primary key, email text);

create schema storage;
create table storage.buckets (
  id                 text primary key,
  name               text not null,
  public             boolean not null default false,
  file_size_limit    bigint,
  allowed_mime_types text[]
);
-- Minimal stand-in for Supabase Storage's object table, enough to test migration 2's
-- restrictive R6-03 policy. The real table has many more columns; RLS is on by default on Supabase.
create table storage.objects (
  id        uuid primary key default gen_random_uuid(),
  bucket_id text not null references storage.buckets (id),
  name      text not null
);
alter table storage.objects enable row level security;
-- Real Supabase grants anon/authenticated table-level access to storage.* and relies on RLS
-- (plus whatever policies the project owner defines) as the real control. Mirrored here so a
-- restrictive policy (R6-03) is tested against the same mechanism as production, not just RLS
-- with no grants at all (which would block everything regardless of any policy).
grant usage on schema storage to anon, authenticated;
grant select, insert on storage.buckets to anon, authenticated;
grant select, insert on storage.objects to anon, authenticated;
