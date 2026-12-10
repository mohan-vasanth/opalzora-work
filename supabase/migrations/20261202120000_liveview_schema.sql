                                                                                                                                                                                        -- =====================================================================================
-- Opalzora Live View — migration 1 of 2: schema, tables, constraints, indexes, triggers
--
-- STATUS: FOR REVIEW. NOT APPLIED TO SUPABASE.
-- Apply only after (1) the D1 read-only inspection results have been reviewed against
-- this file and (2) explicit approval. See supabase/README.md.
--
-- Based on the approved proposal (docs/phase-1-rca-and-plan.md §7.2). Differences:
--   * profiles.email is TEXT with a lower-case check + unique index (no citext extension needed).
--   * NEW profiles.tokens_valid_after + tokens_valid_session_id: after a password change, tokens issued
--     before the new session are rejected (a token from the same second is accepted only for the new
--     session). Needed because Supabase access tokens stay valid until they expire.
--   * NEW table revoked_sessions: Supabase session ids signed out via the app; their access
--     tokens are rejected immediately instead of living until expiry.
--   * updated_at triggers are created explicitly for every table that has updated_at,
--     except app_settings before R6 (fixed: see app_settings_touch below).
-- Creates objects only inside the new `liveview` schema. Touches no existing table or data.
-- =====================================================================================

begin;

-- R6-01: fail loudly instead of silently reusing an existing schema/types (a prior partial
-- apply, a name collision with something else, or a schema owned by another application).
do $$
begin
  if exists (select 1 from pg_namespace where nspname = 'liveview') then
    raise exception 'Schema liveview already exists. Aborting (R6-01): inspect it before applying this migration.';
  end if;
  if exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace where n.nspname = 'liveview') then
    raise exception 'A type already exists in a namespace named liveview. Aborting (R6-01).';
  end if;
end $$;

create schema liveview;

create type liveview.app_role         as enum ('ADMIN', 'CUSTOMER');
create type liveview.project_status   as enum ('PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED');
create type liveview.progress_status  as enum ('UPCOMING', 'IN_PROGRESS', 'COMPLETED');
create type liveview.inspection_stage as enum ('FOUNDATION', 'REINFORCEMENT', 'CONCRETE_WORK', 'MASONRY', 'PLUMBING', 'ELECTRICAL');

-- ---------------------------------------------------------------- people
create table liveview.profiles (
  id                   uuid primary key references auth.users (id) on delete cascade,
  full_name            text not null check (char_length(full_name) between 1 and 120),
  email                text not null check (email = lower(email) and char_length(email) between 3 and 254),
  phone                text check (phone ~ '^[0-9+ ]{6,20}$'),
  role                 liveview.app_role not null default 'CUSTOMER',
  is_active            boolean not null default true,
  must_change_password boolean not null default true,
  tokens_valid_after       timestamptz,
  tokens_valid_session_id  uuid,
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now()
);
create unique index profiles_email_uq on liveview.profiles (email);

-- ---------------------------------------------------------------- projects
create table liveview.projects (
  id                       uuid primary key default gen_random_uuid(),
  customer_id              uuid not null references liveview.profiles (id) on delete restrict,
  project_name             text not null check (char_length(project_name) between 1 and 150),
  project_location         text not null check (char_length(project_location) between 1 and 200),
  project_type             text check (char_length(project_type) <= 80),
  built_up_area_sqft       integer check (built_up_area_sqft > 0),
  start_date               date,
  expected_completion_date date,
  progress_percentage      smallint not null default 0 check (progress_percentage between 0 and 100),
  status                   liveview.project_status not null default 'ACTIVE',
  viewing_start_time       time not null default '09:00',
  viewing_end_time         time not null default '17:00',
  timezone                 text not null default 'Asia/Kolkata' check (char_length(timezone) between 3 and 64),
  created_by               uuid references liveview.profiles (id),
  created_at               timestamptz not null default now(),
  updated_at               timestamptz not null default now(),
  constraint projects_dates_ck check (expected_completion_date is null or start_date is null or expected_completion_date >= start_date),
  constraint projects_hours_ck check (viewing_end_time > viewing_start_time)
);
create index projects_customer_idx on liveview.projects (customer_id);
create index projects_status_idx   on liveview.projects (status);

create table liveview.project_stages (
  id           uuid primary key default gen_random_uuid(),
  project_id   uuid not null references liveview.projects (id) on delete cascade,
  name         text not null check (char_length(name) between 1 and 80),
  position     smallint not null check (position between 1 and 50),
  status       liveview.progress_status not null default 'UPCOMING',
  started_on   date,
  completed_on date,
  unique (project_id, position),
  unique (project_id, name)
);
create unique index project_stages_one_active_uq on liveview.project_stages (project_id) where status = 'IN_PROGRESS';

-- ---------------------------------------------------------------- photos
create table liveview.project_photos (
  id           uuid primary key default gen_random_uuid(),
  project_id   uuid not null references liveview.projects (id) on delete cascade,
  stage_id     uuid references liveview.project_stages (id) on delete set null,
  storage_path text not null unique,
  caption      text not null check (char_length(caption) between 1 and 200),
  photo_date   date not null,
  taken_at     time,
  content_type text not null check (content_type in ('image/jpeg', 'image/png', 'image/webp')),
  size_bytes   integer not null check (size_bytes between 1 and 10485760),
  uploaded_by  uuid references liveview.profiles (id),
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now()
);
create index project_photos_project_date_idx  on liveview.project_photos (project_id, photo_date desc);
create index project_photos_project_stage_idx on liveview.project_photos (project_id, stage_id);

-- ---------------------------------------------------------------- daily reports
create table liveview.daily_reports (
  id                    uuid primary key default gen_random_uuid(),
  project_id            uuid not null references liveview.projects (id) on delete cascade,
  report_date           date not null,
  work_completed        text[] not null check (cardinality(work_completed) between 1 and 30),
  site_progress_summary text check (char_length(site_progress_summary) <= 1000),
  progress_percentage   smallint not null check (progress_percentage between 0 and 100),
  next_day_plan         text[] not null default '{}' check (cardinality(next_day_plan) <= 30),
  remarks               text check (char_length(remarks) <= 2000),
  created_by            uuid references liveview.profiles (id),
  updated_by            uuid references liveview.profiles (id),
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  constraint daily_reports_one_per_day_uq unique (project_id, report_date)
);

create table liveview.daily_report_manpower (
  id        uuid primary key default gen_random_uuid(),
  report_id uuid not null references liveview.daily_reports (id) on delete cascade,
  role      text not null check (char_length(role) between 1 and 60),
  headcount smallint not null check (headcount between 0 and 500),
  position  smallint not null default 1,
  unique (report_id, role)
);

create table liveview.daily_report_materials (
  id        uuid primary key default gen_random_uuid(),
  report_id uuid not null references liveview.daily_reports (id) on delete cascade,
  material  text not null check (char_length(material) between 1 and 100),
  quantity  numeric(12, 2) not null check (quantity >= 0),
  unit      text not null check (char_length(unit) between 1 and 20),
  position  smallint not null default 1
);
create index daily_report_materials_report_idx on liveview.daily_report_materials (report_id);

create table liveview.daily_report_attachments (
  id           uuid primary key default gen_random_uuid(),
  report_id    uuid not null references liveview.daily_reports (id) on delete cascade,
  storage_path text not null unique,
  file_name    text not null check (char_length(file_name) between 1 and 200),
  content_type text not null check (content_type in ('application/pdf', 'image/jpeg', 'image/png')),
  size_bytes   integer not null check (size_bytes between 1 and 20971520),
  created_by   uuid references liveview.profiles (id),
  created_at   timestamptz not null default now()
);
create index daily_report_attachments_report_idx on liveview.daily_report_attachments (report_id);

-- ---------------------------------------------------------------- inspections
create table liveview.inspections (
  id              uuid primary key default gen_random_uuid(),
  project_id      uuid not null references liveview.projects (id) on delete cascade,
  stage           liveview.inspection_stage not null,
  status          liveview.progress_status not null default 'UPCOMING',
  inspection_date date,
  inspected_by    text check (char_length(inspected_by) <= 120),
  remarks         text check (char_length(remarks) <= 2000),
  created_by      uuid references liveview.profiles (id),
  updated_by      uuid references liveview.profiles (id),
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  unique (project_id, stage),
  constraint inspections_completed_date_ck check (status <> 'COMPLETED' or inspection_date is not null)
);

create table liveview.inspection_checklist (
  id            uuid primary key default gen_random_uuid(),
  inspection_id uuid not null references liveview.inspections (id) on delete cascade,
  item          text not null check (char_length(item) between 1 and 200),
  is_completed  boolean not null default false,
  remarks       text check (char_length(remarks) <= 500),
  position      smallint not null default 1
);
create index inspection_checklist_insp_idx on liveview.inspection_checklist (inspection_id, position);

create table liveview.inspection_photos (
  id            uuid primary key default gen_random_uuid(),
  inspection_id uuid not null references liveview.inspections (id) on delete cascade,
  storage_path  text not null unique,
  caption       text check (char_length(caption) <= 200),
  content_type  text not null check (content_type in ('image/jpeg', 'image/png', 'image/webp')),
  size_bytes    integer not null check (size_bytes between 1 and 10485760),
  created_by    uuid references liveview.profiles (id),
  created_at    timestamptz not null default now()
);
create index inspection_photos_insp_idx on liveview.inspection_photos (inspection_id);

-- ---------------------------------------------------------------- cameras
create table liveview.cameras (
  id                uuid primary key default gen_random_uuid(),
  project_id        uuid not null references liveview.projects (id) on delete cascade,
  camera_name       text not null check (char_length(camera_name) between 1 and 60),
  camera_identifier text not null check (char_length(camera_identifier) between 1 and 20),
  position          smallint not null default 1,
  gateway_path      text not null unique check (gateway_path ~ '^[a-z0-9]{32}$'),
  is_test_source    boolean not null default false,
  is_active         boolean not null default true,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  unique (project_id, position),
  unique (project_id, camera_identifier)
);

-- Encrypted RTSP source (AES-256-GCM in the backend; key only in backend env). Never returned by any API.
create table liveview.camera_sources (
  camera_id       uuid primary key references liveview.cameras (id) on delete cascade,
  rtsp_ciphertext bytea not null,
  rtsp_nonce      bytea not null,
  key_version     smallint not null default 1,
  updated_by      uuid references liveview.profiles (id),
  updated_at      timestamptz not null default now()
);

-- ---------------------------------------------------------------- sessions, settings, audit
create table liveview.revoked_sessions (
  session_id uuid primary key,
  user_id    uuid not null references liveview.profiles (id) on delete cascade,
  revoked_at timestamptz not null default now(),
  expires_at timestamptz not null
);
create index revoked_sessions_expires_idx on liveview.revoked_sessions (expires_at);

create table liveview.app_settings (
  key        text primary key check (key ~ '^[a-z_]{2,50}$'),
  value      jsonb not null,
  updated_by uuid references liveview.profiles (id),
  updated_at timestamptz not null default now()
);

create table liveview.audit_logs (
  id          bigint generated always as identity primary key,
  actor_id    uuid,
  actor_role  liveview.app_role,
  action      text not null check (char_length(action) between 1 and 60),
  entity_type text not null check (char_length(entity_type) between 1 and 60),
  entity_id   text,
  project_id  uuid,
  details     jsonb not null default '{}',
  ip_address  inet,
  created_at  timestamptz not null default now()
);
create index audit_logs_project_idx on liveview.audit_logs (project_id, created_at desc);
create index audit_logs_actor_idx   on liveview.audit_logs (actor_id, created_at desc);
create index audit_logs_created_idx on liveview.audit_logs (created_at desc);

-- ---------------------------------------------------------------- triggers
create function liveview.forbid_change() returns trigger
  language plpgsql set search_path = '' as
$$ begin raise exception 'liveview.audit_logs is append-only'; end $$;

create trigger audit_logs_no_update before update or delete on liveview.audit_logs
  for each row execute function liveview.forbid_change();

-- R6-04: the table owner (not bound by the liveview_app grants) can still TRUNCATE this table,
-- because row-level triggers never fire for TRUNCATE, and can backdate created_at on insert.
-- These triggers close both for every role, including the owner, while they exist; an owner can
-- still DROP TRIGGER, so this is not a substitute for exporting the log to separate storage.
create function liveview.forbid_truncate() returns trigger
  language plpgsql set search_path = '' as
$$ begin raise exception 'liveview.audit_logs is append-only (truncate blocked)'; end $$;

create trigger audit_logs_no_truncate before truncate on liveview.audit_logs
  for each statement execute function liveview.forbid_truncate();

create function liveview.audit_logs_force_created_at() returns trigger
  language plpgsql set search_path = '' as
$$ begin new.created_at = now(); return new; end $$;

create trigger audit_logs_force_created_at before insert on liveview.audit_logs
  for each row execute function liveview.audit_logs_force_created_at();

create function liveview.touch_updated_at() returns trigger
  language plpgsql set search_path = '' as
$$ begin new.updated_at = now(); return new; end $$;

create trigger profiles_touch       before update on liveview.profiles       for each row execute function liveview.touch_updated_at();
create trigger projects_touch       before update on liveview.projects       for each row execute function liveview.touch_updated_at();
create trigger project_photos_touch before update on liveview.project_photos for each row execute function liveview.touch_updated_at();
create trigger daily_reports_touch  before update on liveview.daily_reports  for each row execute function liveview.touch_updated_at();
create trigger inspections_touch    before update on liveview.inspections    for each row execute function liveview.touch_updated_at();
create trigger cameras_touch        before update on liveview.cameras        for each row execute function liveview.touch_updated_at();
-- R6-05: app_settings has updated_at but was missing its touch trigger (the header above
-- claimed every such table had one; it now does).
create trigger app_settings_touch   before update on liveview.app_settings   for each row execute function liveview.touch_updated_at();

commit;
