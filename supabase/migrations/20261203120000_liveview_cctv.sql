-- =====================================================================================
-- Opalzora Live View — migration 3 of 3: multi-site CCTV (sites, gateways, camera health, stream sessions)
--
-- STATUS: FOR REVIEW. NOT APPLIED TO SUPABASE. Moved here from supabase/drafts/ in CCTV Phase B because the admin camera
-- APIs need these tables; the local test database (throwaway PostgreSQL) applies it, nothing else does.
--
-- Needs migrations 1 and 2 applied first (they are themselves still awaiting D1 / R6 / the Supabase decision).
-- Additive: creates new tables and types and extends cameras and camera_sources. Existing data is untouched.
-- A validation test (CctvMigrationTest) applies all three migrations to a separate throwaway PostgreSQL.
--
-- Reuses: projects, profiles, cameras, camera_sources, audit_logs. Viewing hours stay on projects. No new project or
-- customer structure. The camera access log is stream_sessions (no separate table).
-- =====================================================================================

begin;

do $$
begin
  if to_regclass('liveview.cameras') is null or to_regclass('liveview.camera_sources') is null then
    raise exception 'Apply migrations 1 and 2 first: liveview.cameras / liveview.camera_sources not found.';
  end if;
  if not exists (select 1 from pg_roles where rolname = 'liveview_app') then
    raise exception 'Role liveview_app does not exist (see supabase/README.md).';
  end if;
  -- R6-09: migration 2 exists (tables present, above) does not prove migration 2 actually RAN its
  -- grants/RLS loop — only that migration 1 ran. Without migration 2, these five new tables would
  -- still end up protected (this migration does its own grants and RLS below), but the 16 earlier
  -- tables would have no grants and no RLS policy at all: fail loudly instead of leaving the
  -- database in a state nobody approved.
  if not exists (
    select 1 from pg_policies where schemaname = 'liveview' and tablename = 'profiles' and policyname = 'profiles_backend_only'
  ) then
    raise exception 'Apply migration 2 first: liveview.profiles has no profiles_backend_only policy (R6-09).';
  end if;
end $$;

-- ---------------------------------------------------------------- types
create type liveview.camera_connection as enum ('BROADBAND', '4G', '5G', 'UNKNOWN');
create type liveview.camera_state      as enum ('READY', 'OFFLINE', 'ERROR', 'NOT_CONFIGURED');
create type liveview.camera_codec      as enum ('H264', 'H265', 'UNKNOWN');
create type liveview.stream_kind       as enum ('MAIN', 'SUB');
create type liveview.stream_protocol   as enum ('WEBRTC', 'HLS');
create type liveview.gateway_status    as enum ('PENDING', 'ONLINE', 'OFFLINE', 'REVOKED');

-- ---------------------------------------------------------------- sites and gateways
create table liveview.camera_sites (
  id              uuid primary key default gen_random_uuid(),
  name            text not null check (char_length(name) between 1 and 80),
  location        text check (char_length(location) <= 200),
  connection_type liveview.camera_connection not null default 'UNKNOWN',
  is_active       boolean not null default true,
  created_by      uuid references liveview.profiles (id),
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now()
);
create unique index camera_sites_name_uq on liveview.camera_sites (lower(name));

create table liveview.site_gateways (
  id                uuid primary key default gen_random_uuid(),
  site_id           uuid not null references liveview.camera_sites (id) on delete restrict,
  name              text not null check (char_length(name) between 1 and 60),
  -- WireGuard public key (32 bytes, base64 = 44 characters) and the gateway's address inside the tunnel
  wg_public_key     text check (wg_public_key ~ '^[A-Za-z0-9+/]{43}=$'),
  tunnel_ip         inet not null check (family(tunnel_ip) = 4 and masklen(tunnel_ip) = 32),
  agent_token_hash  bytea check (octet_length(agent_token_hash) = 32),      -- SHA-256 of the gateway token, never the token
  agent_version     text check (char_length(agent_version) <= 40),
  status            liveview.gateway_status not null default 'PENDING',
  last_seen_at      timestamptz,
  cpu_percent       smallint check (cpu_percent between 0 and 100),
  ram_percent       smallint check (ram_percent between 0 and 100),
  disk_percent      smallint check (disk_percent between 0 and 100),
  wg_handshake_age_seconds integer check (wg_handshake_age_seconds >= 0),
  uplink_latency_ms integer check (uplink_latency_ms >= 0),
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  unique (site_id, name),
  unique (tunnel_ip),
  unique (wg_public_key),
  unique (id, site_id)                                                       -- target of the camera/gateway/site consistency key
);

-- ---------------------------------------------------------------- cameras: link to site and gateway, compatibility facts
alter table liveview.cameras
  add column site_id      uuid references liveview.camera_sites (id) on delete restrict,
  add column gateway_id   uuid,
  add column brand        text check (char_length(brand) <= 60),
  add column model        text check (char_length(model) <= 80),
  add column codec        liveview.camera_codec not null default 'UNKNOWN',
  add column main_enabled boolean not null default false,                   -- the main stream is opt-in (bandwidth)
  add constraint cameras_gateway_needs_site_ck check (gateway_id is null or site_id is not null),
  -- a camera may only use a gateway that belongs to its own site
  add constraint cameras_gateway_site_fk foreign key (gateway_id, site_id)
    references liveview.site_gateways (id, site_id) on delete restrict;
create index cameras_site_idx    on liveview.cameras (site_id);
create index cameras_gateway_idx on liveview.cameras (gateway_id);

-- ---------------------------------------------------------------- camera_sources: one encrypted source per stream kind
-- Existing rows (none are expected before this migration) are treated as the SUB stream.
alter table liveview.camera_sources add column stream_kind liveview.stream_kind not null default 'SUB';
alter table liveview.camera_sources drop constraint camera_sources_pkey;
alter table liveview.camera_sources add primary key (camera_id, stream_kind);
-- migration 1 forgot the updated_at trigger on this table (review finding)
create trigger camera_sources_touch before update on liveview.camera_sources
  for each row execute function liveview.touch_updated_at();

-- ---------------------------------------------------------------- health, status history, stream sessions
create table liveview.camera_health (
  camera_id            uuid primary key references liveview.cameras (id) on delete cascade,
  state                liveview.camera_state not null default 'NOT_CONFIGURED',
  last_ok_at           timestamptz,
  last_error           text check (char_length(last_error) <= 300),
  consecutive_failures integer not null default 0 check (consecutive_failures >= 0),
  measured_codec       liveview.camera_codec,
  measured_width       smallint check (measured_width > 0),
  measured_height      smallint check (measured_height > 0),
  measured_fps         numeric(5, 2) check (measured_fps > 0),
  measured_bitrate_kbps integer check (measured_bitrate_kbps > 0),
  checked_at           timestamptz not null default now()
);

create table liveview.camera_status_events (
  id         bigint generated always as identity primary key,
  camera_id  uuid not null references liveview.cameras (id) on delete cascade,
  at         timestamptz not null default now(),
  from_state liveview.camera_state,
  to_state   liveview.camera_state not null,
  detail     text check (char_length(detail) <= 300)
);
create index camera_status_events_camera_idx on liveview.camera_status_events (camera_id, at desc);

-- One row per issued stream token: the viewer list, revocation, and the camera access log.
create table liveview.stream_sessions (
  id          uuid primary key default gen_random_uuid(),
  user_id     uuid not null references liveview.profiles (id) on delete cascade,
  camera_id   uuid not null references liveview.cameras (id) on delete cascade,
  project_id  uuid not null references liveview.projects (id) on delete cascade,
  quality     liveview.stream_kind not null,
  protocol    liveview.stream_protocol,                                      -- known once the viewer has connected
  token_hash  bytea not null unique check (octet_length(token_hash) = 32),   -- SHA-256 of the opaque token, never the token
  issued_at   timestamptz not null default now(),
  expires_at  timestamptz not null,
  last_seen_at timestamptz,
  ended_at    timestamptz,
  revoked_at  timestamptz,
  ip          inet,
  user_agent  text check (char_length(user_agent) <= 300),
  startup_ms  integer check (startup_ms >= 0),
  outcome     text check (char_length(outcome) <= 60),
  check (expires_at > issued_at)
);
create index stream_sessions_active_idx on liveview.stream_sessions (camera_id) where ended_at is null and revoked_at is null;
create index stream_sessions_user_idx   on liveview.stream_sessions (user_id, issued_at desc);
create index stream_sessions_project_idx on liveview.stream_sessions (project_id, issued_at desc);

-- ---------------------------------------------------------------- updated_at triggers (new tables that carry updated_at)
create trigger camera_sites_touch   before update on liveview.camera_sites   for each row execute function liveview.touch_updated_at();
create trigger site_gateways_touch  before update on liveview.site_gateways  for each row execute function liveview.touch_updated_at();

-- ---------------------------------------------------------------- access: same model as migration 2 (backend role only)
-- Migration 2's grant/RLS loop ran once at apply time, so it does NOT cover tables created later. Repeated here for the new ones.
do $$
declare t text;
begin
  foreach t in array array['camera_sites', 'site_gateways', 'camera_health', 'camera_status_events', 'stream_sessions'] loop
    execute format('revoke all on liveview.%I from public', t);
    if exists (select 1 from pg_roles where rolname = 'anon') then
      execute format('revoke all on liveview.%I from anon', t);
    end if;
    if exists (select 1 from pg_roles where rolname = 'authenticated') then
      execute format('revoke all on liveview.%I from authenticated', t);
    end if;
    execute format('grant select, insert, update, delete on liveview.%I to liveview_app', t);
    execute format('alter table liveview.%I enable row level security', t);
    execute format('create policy %I on liveview.%I for all to liveview_app using (true) with check (true)', t || '_backend_only', t);
  end loop;
end $$;
grant usage, select on sequence liveview.camera_status_events_id_seq to liveview_app;

commit;
