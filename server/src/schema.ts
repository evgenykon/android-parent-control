import { pool } from './db.js';

const MIGRATIONS: { version: number; sql: string }[] = [
  {
    version: 1,
    sql: `
create table if not exists devices (
  id uuid primary key default gen_random_uuid(),
  name text not null,
  model text,
  android_version text,
  app_version text,
  token text not null unique,
  battery_pct int,
  is_device_owner boolean not null default false,
  created_at timestamptz not null default now(),
  last_seen_at timestamptz
);

create table if not exists policies (
  device_id uuid primary key references devices(id) on delete cascade,
  version int not null default 1,
  install_blocked boolean not null default true,
  approve_until timestamptz,
  reset_time text not null default '04:00',
  updated_at timestamptz not null default now()
);

create table if not exists app_rules (
  device_id uuid not null references devices(id) on delete cascade,
  package text not null,
  label text not null default '',
  mode text not null default 'FREE' check (mode in ('BLOCK','LIMIT','FREE')),
  daily_minutes int not null default 0,
  bonus_minutes int not null default 0,
  bonus_date date,
  primary key (device_id, package)
);

create table if not exists installed_apps (
  device_id uuid not null references devices(id) on delete cascade,
  package text not null,
  label text not null default '',
  is_system boolean not null default false,
  updated_at timestamptz not null default now(),
  primary key (device_id, package)
);

create table if not exists app_usage (
  device_id uuid not null references devices(id) on delete cascade,
  date date not null,
  package text not null,
  label text not null default '',
  used_seconds int not null default 0,
  updated_at timestamptz not null default now(),
  primary key (device_id, date, package)
);

create table if not exists requests (
  id uuid primary key,
  device_id uuid not null references devices(id) on delete cascade,
  kind text not null check (kind in ('INSTALL','TIME')),
  package text,
  label text,
  minutes int,
  message text,
  status text not null default 'PENDING' check (status in ('PENDING','APPROVED','REJECTED','AUTO')),
  created_at timestamptz not null default now(),
  decided_at timestamptz
);
create index if not exists requests_device on requests (device_id, created_at desc);

create table if not exists geo_points (
  id bigserial primary key,
  device_id uuid not null references devices(id) on delete cascade,
  ts timestamptz not null,
  lat double precision not null,
  lon double precision not null,
  accuracy double precision,
  provider text,
  battery_pct int,
  geom geography(Point,4326) generated always as (st_setsrid(st_makepoint(lon, lat), 4326)::geography) stored
);
create index if not exists geo_points_device_ts on geo_points (device_id, ts desc);
create index if not exists geo_points_geom on geo_points using gist (geom);

create table if not exists alerts (
  id uuid primary key,
  device_id uuid not null references devices(id) on delete cascade,
  kind text not null default 'SOS',
  message text,
  created_at timestamptz not null default now(),
  acked_at timestamptz
);

create table if not exists events (
  id bigserial primary key,
  device_id uuid not null references devices(id) on delete cascade,
  kind text not null,
  payload jsonb not null default '{}'::jsonb,
  created_at timestamptz not null default now()
);
create index if not exists events_device on events (device_id, id desc);
`,
  },
];

export async function migrate(): Promise<void> {
  await pool.query('create table if not exists schema_migrations (version int primary key, applied_at timestamptz not null default now())');
  const applied = await pool.query<{ version: number }>('select version from schema_migrations');
  const done = new Set(applied.rows.map((r) => r.version));
  for (const m of MIGRATIONS) {
    if (done.has(m.version)) continue;
    const client = await pool.connect();
    try {
      await client.query('begin');
      await client.query(m.sql);
      await client.query('insert into schema_migrations (version) values ($1)', [m.version]);
      await client.query('commit');
    } catch (err) {
      await client.query('rollback');
      throw err;
    } finally {
      client.release();
    }
  }
}
