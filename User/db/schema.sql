-- =============================================================================
-- Heads Up / ReminderApp API schema for Supabase Postgres
--
-- Run in the Supabase SQL editor (as the default "postgres" user), then set the
-- reminder_api password separately (see the bottom of this file). On the in-cluster
-- Postgres the db-init Job (deploy/k8s/db-init.yaml) runs this file and sets the
-- password automatically. Safe to re-run:
-- an existing v1 database is upgraded in place (new tables, added columns).
--
-- Security model:
--  * Everything lives in schema "app", which is NOT in Supabase's exposed API
--    schemas. The public anon/authenticated keys (and PostgREST/GraphQL) can't
--    reach it. Double-check: Dashboard > Project Settings > Data API > Exposed
--    schemas must NOT list "app".
--  * anon, authenticated and public get no privileges on the schema.
--  * Row Level Security is enabled on every table with a single policy that
--    allows only the reminder_api role, as defense in depth.
--  * The Spring API connects as reminder_api: a login role that can read and
--    write these tables and nothing else (no DDL, no other schemas).
--  * Deleting a user cascades to all of their data (App Store 5.1.1(v)).
-- =============================================================================

begin;

create schema if not exists app;

-- Least-privilege role for the API. NOLOGIN until you set a password below.
do $$
begin
  if not exists (select 1 from pg_roles where rolname = 'reminder_api') then
    create role reminder_api nologin noinherit nocreatedb nocreaterole;
  end if;
end
$$;

revoke all on schema app from public;
revoke all on schema app from anon, authenticated;
grant usage on schema app to reminder_api;

-- -----------------------------------------------------------------------------
create table if not exists app.users (
  id                 uuid primary key,
  email              varchar(254) not null unique,
  display_name       varchar(50)  not null,
  password_hash      varchar(100) not null,
  enabled            boolean      not null default false,
  token_version      integer      not null default 0,
  failed_login_count integer      not null default 0,
  locked_until       timestamptz,
  ai_consent_at      timestamptz,
  created_at         timestamptz  not null default now(),
  updated_at         timestamptz  not null default now(),
  constraint users_email_lower check (email = lower(email))
);

create table if not exists app.one_time_codes (
  id                uuid primary key,
  user_id           uuid not null references app.users(id) on delete cascade,
  purpose           varchar(20) not null check (purpose in ('VERIFY_EMAIL', 'RESET_PASSWORD')),
  code_hash         varchar(64),
  expires_at        timestamptz,
  attempts          integer not null default 0,
  last_sent_at      timestamptz,
  send_window_start timestamptz,
  send_count        integer not null default 0,
  unique (user_id, purpose)
);

create table if not exists app.refresh_tokens (
  id         uuid primary key,
  user_id    uuid not null references app.users(id) on delete cascade,
  token_hash varchar(64) not null unique,
  family_id  uuid not null,
  expires_at timestamptz not null,
  revoked_at timestamptz,
  created_at timestamptz not null default now()
);
create index if not exists refresh_tokens_family_idx on app.refresh_tokens (family_id);
create index if not exists refresh_tokens_user_idx on app.refresh_tokens (user_id);

-- List columns hold items separated by U+001F (see StringListConverter).
create table if not exists app.tutorials (
  id                 uuid primary key,
  user_id            uuid not null references app.users(id) on delete cascade,
  task_id            uuid not null,
  task_title         varchar(100) not null,
  category_id        varchar(60)  not null,
  scope              varchar(20)  not null check (scope in ('IN_SCOPE', 'HIGH_RISK', 'OUT_OF_SCOPE')),
  source             varchar(10)  not null check (source in ('AI', 'USER')),
  summary            varchar(300) not null,
  steps              text not null default '',
  tools_and_supplies text not null default '',
  safety_notes       text not null default '',
  videos             text not null default '',
  video_search_query varchar(100),
  created_at         timestamptz not null default now(),
  updated_at         timestamptz not null default now(),
  unique (user_id, task_id),
  constraint tutorials_size check (length(steps) < 8000 and length(tools_and_supplies) < 2000
                                   and length(safety_notes) < 3000 and length(videos) < 4000)
);
create index if not exists tutorials_user_updated_idx on app.tutorials (user_id, updated_at desc);

create table if not exists app.tutorial_reports (
  id          uuid primary key,
  user_id     uuid not null references app.users(id) on delete cascade,
  tutorial_id uuid not null references app.tutorials(id) on delete cascade,
  reason      varchar(500) not null,
  created_at  timestamptz not null default now()
);
create index if not exists tutorial_reports_user_idx on app.tutorial_reports (user_id, created_at);

-- Shared cache of validated model output. Contains no user IDs.
create table if not exists app.ai_guide_cache (
  cache_key          varchar(64) primary key,
  scope              varchar(20)  not null,
  summary            varchar(300) not null,
  steps              text not null default '',
  tools_and_supplies text not null default '',
  safety_notes       text not null default '',
  videos             text not null default '',
  video_search_query varchar(100),
  expires_at         timestamptz not null
);
create index if not exists ai_guide_cache_expires_idx on app.ai_guide_cache (expires_at);

create table if not exists app.ai_usage (
  user_id uuid    not null references app.users(id) on delete cascade,
  day     date    not null,
  count   integer not null default 0,
  primary key (user_id, day)
);

create table if not exists app.ai_global_usage (
  day   date primary key,
  count integer not null default 0
);

-- Device sync (v2). Tasks and custom categories mirror what each user has on their
-- phone, so they can be restored on another device. Keys are (user_id, client id):
-- a client-chosen UUID can never collide with or overwrite another user's row.
create table if not exists app.tasks (
  id                     uuid primary key,
  user_id                uuid not null references app.users(id) on delete cascade,
  task_id                uuid not null,
  title                  varchar(200) not null,
  category_id            varchar(60)  not null,
  due_date               timestamptz  not null,
  reminder_offsets       varchar(200) not null default '',
  prep_items             text not null default '',
  completion_mode        varchar(20)  not null default 'diy' check (completion_mode in ('diy', 'professional')),
  recurrence             varchar(10)  not null default 'never' check (recurrence in ('never', 'daily', 'weekly', 'monthly', 'yearly')),
  priority               varchar(10)  not null default 'medium' check (priority in ('high', 'medium', 'low')),
  prep_reminder_enabled  boolean not null default true,
  alarm_enabled          boolean not null default false,
  live_activity_enabled  boolean not null default false,
  completed              boolean not null default false,
  client_created_at      timestamptz,
  client_updated_at      timestamptz not null,
  server_updated_at      timestamptz not null default now(),
  deleted_at             timestamptz,
  unique (user_id, task_id),
  constraint tasks_size check (length(prep_items) < 4000)
);
create index if not exists tasks_user_sync_idx on app.tasks (user_id, server_updated_at);

create table if not exists app.user_categories (
  id                 uuid primary key,
  user_id            uuid not null references app.users(id) on delete cascade,
  category_id        varchar(60) not null,
  name               varchar(50) not null,
  client_updated_at  timestamptz not null,
  server_updated_at  timestamptz not null default now(),
  deleted_at         timestamptz,
  unique (user_id, category_id)
);
create index if not exists user_categories_sync_idx on app.user_categories (user_id, server_updated_at);

-- Tutorials (v2): generation runs in the background; the row shows its status.
alter table app.tutorials add column if not exists status varchar(10) not null default 'READY';
alter table app.tutorials add column if not exists failure_code varchar(30);
alter table app.tutorials drop constraint if exists tutorials_status_check;
alter table app.tutorials add constraint tutorials_status_check check (status in ('PENDING', 'READY', 'FAILED'));
alter table app.tutorials alter column category_id type varchar(60);
create index if not exists tutorials_user_status_idx on app.tutorials (user_id, status, updated_at);

-- Tutorial library (v2): ai_guide_cache is now permanent. Guide text is kept for every
-- task title ever generated; only the YouTube video list expires (expires_at) and is
-- refreshed on the next use, per the YouTube API's 30-day data-retention rule.
alter table app.ai_guide_cache add column if not exists created_at timestamptz not null default now();
alter table app.ai_guide_cache add column if not exists hit_count integer not null default 0;

-- -----------------------------------------------------------------------------
-- Privileges: data access only. No TRUNCATE, REFERENCES, TRIGGER or DDL.
grant select, insert, update, delete on all tables in schema app to reminder_api;
revoke all on all tables in schema app from public, anon, authenticated;

-- Row Level Security: on for every table; only reminder_api has a policy.
do $$
declare t text;
begin
  foreach t in array array['users','one_time_codes','refresh_tokens','tutorials','tutorial_reports',
                           'ai_guide_cache','ai_usage','ai_global_usage','tasks','user_categories']
  loop
    execute format('alter table app.%I enable row level security', t);
    execute format('alter table app.%I force row level security', t);
    execute format('drop policy if exists api_only on app.%I', t);
    execute format('create policy api_only on app.%I for all to reminder_api using (true) with check (true)', t);
  end loop;
end
$$;

commit;

-- =============================================================================
-- After running the above, enable login for the API role with a strong password.
-- Run this separately and DO NOT save it in git or in a saved SQL snippet:
--
--   alter role reminder_api with login password '<output of: openssl rand -base64 36>';
--
-- Connection (Supabase > Connect > Session pooler, port 5432):
--   DB_URL=jdbc:postgresql://aws-0-<region>.pooler.supabase.com:5432/postgres?sslmode=require
--   DB_USERNAME=reminder_api.<project-ref>
--   DB_PASSWORD=<the password above>
-- Use the session pooler (5432), not the transaction pooler (6543): the JDBC driver
-- uses server-side prepared statements.
-- =============================================================================
