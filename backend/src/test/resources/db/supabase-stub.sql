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
